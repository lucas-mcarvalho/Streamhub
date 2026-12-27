package com.streamhub.hub

import com.streamhub.anime.Backup
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HubBackupTest {
    private val keyed = "https://addon.example/usr_abc123XYZ/manifest.json"
    private val plain = "https://animesfhd.net/stremio/manifest.json"
    private fun arr(vararg o: JSONObject) = JSONArray(o.toList()).toString()
    private fun profile(id: String, name: String) = JSONObject().put("id", id).put("name", name).put("avatar", 0)
    private fun title(id: String) = JSONObject().put("kind", "MOVIE").put("id", id).put("title", id)
    private fun progress(id: String, updated: Long, ep: Int = 0) = JSONObject().put("item", title(id)).put("epKey", ep).put("updated", updated).put("position", updated)
    private fun addon(url: String, sid: String?, name: String = "x") = JSONObject().put("url", url).put("enabled", true).put("scope", "ALL")
        .put("sid", sid ?: JSONObject.NULL).put("manifest", JSONObject().put("id", name).put("name", name))
    /** Como no aparelho: passa pelo arquivo antes de voltar. */
    private fun file(prefs: Map<String, Any?>) =
        Backup.decode("com.streamhub.hub", Backup.encode("com.streamhub.hub", "1", HubBackup.pack(prefs), 5).inputStream()).getJSONObject("data")
    private fun Map<String, Any?>.list(key: String) = JSONArray(this[key] as String).objects()

    private val old = mapOf(
        "profiles" to arr(profile("main", "Lucas"), profile("u1", "Ana")), "profile.last" to "u1", "torbox" to "tb-segredo-1", "omdb" to "omdb-segredo",
        "history" to arr(progress("a", 10)), "log" to arr(progress("a", 10)), "mylist" to arr(JSONObject().put("item", title("m")).put("added", 3)),
        "pos:movie:a:0" to 42.5f, "p:u1:history" to arr(progress("z", 7, 1002)), "p:u1:watched" to """{"series:z":[1001]}""", "p:u1:pos:series:z:1002" to 9f,
        "p:u1:settings" to """{"accent":"ouro"}""", "pt:x" to "cache", "update.checked" to 99L, "lastAddon:movie:a" to keyed, "lastAddon:movie:b" to plain,
        "addons" to arr(addon(plain, "animesfhd"), addon(keyed, "web:pessoal", "Pessoal"), addon("https://t.example/torbox=tb-segredo-1/manifest.json", null, "Meu")),
        "addons.offered" to """["animesfhd","nika","web:pessoal"]""",
    )
    private val fresh = mapOf("profiles" to arr(profile("main", "Você")), "settings" to "{}", "restore.ask" to "1", "addons.offered" to """["animesfhd","nika"]""",
        "addons" to arr(addon(plain, "animesfhd"), addon("https://nika.example/manifest.json", "nika"), addon("https://novo.example/manifest.json", "novo")))

    @Test fun everythingComesBackOnANewInstall() {
        val r = HubBackup.merge(fresh, file(old), setOf("web:pessoal"))
        val v = r.values
        assertEquals(listOf("Lucas", "Ana"), v.list("profiles").map { it.getString("name") })
        assertEquals("u1", v["profile.last"])
        assertEquals(1, v.list("history").size)
        assertEquals(1, v.list("mylist").size)
        assertEquals(42.5f, v["pos:movie:a:0"])
        assertEquals(9f, v["p:u1:pos:series:z:1002"])
        assertEquals("""{"accent":"ouro"}""", v["p:u1:settings"])
        assertEquals(1001, JSONObject(v["p:u1:watched"] as String).getJSONArray("series:z").getInt(0))
        assertEquals(plain, v["lastAddon:movie:b"])
        assertTrue("restore.ask" in v && v["restore.ask"] == null)
        // o removido (nika) não volta, o novo da versão fica, o embutido no APK é reinstalado e o pessoal é avisado
        assertEquals(listOf("animesfhd", "novo"), v.list("addons").map { it.getString("sid") })
        assertEquals(listOf("animesfhd", "nika"), JSONArray(v["addons.offered"] as String).strings())
        assertEquals(listOf("Meu"), r.addAgain)
    }

    @Test fun noKeyGoesToTheFile() {
        val leak = old + ("history" to arr(progress("a", 10).put("thumb", "https://img.example/usr_abc123XYZ/a.jpg")))
        val text = HubBackup.pack(leak).toString()
        for (s in listOf("tb-segredo", "omdb-segredo", "usr_abc", "cache", "update.checked")) assertFalse(s, s in text)
    }

    @Test fun mergingKeepsWhatTheTvAlreadyHas() {
        val now = mapOf("profiles" to arr(profile("main", "Você"), profile("u9", "Novo")), "history" to arr(progress("a", 20), progress("n", 1)),
            "p:u9:mylist" to arr(JSONObject().put("item", title("q")).put("added", 1)), "pos:movie:a:0" to 77f)
        val v = HubBackup.merge(now, file(old)).values
        assertEquals(listOf("main", "u1", "u9"), v.list("profiles").map { it.getString("id") })
        assertEquals(listOf(20L, 1L), v.list("history").map { it.getLong("updated") })
        assertFalse("pos:movie:a:0" in v)
        assertFalse("p:u9:mylist" in v)
    }

    @Test fun unusedDefaultProfileDoesNotStay() {
        val v = HubBackup.merge(fresh, file(old + ("profiles" to arr(profile("u1", "Ana"))))).values
        assertEquals(listOf("u1"), v.list("profiles").map { it.getString("id") })
    }

    @Test fun emptyAppHasNothingToSave() {
        assertFalse(HubBackup.hasData(fresh))
        assertTrue(HubBackup.hasData(old))
        assertEquals(2 to 3, HubBackup.summary(HubBackup.pack(old)))
    }

    @Test fun linksWithAndWithoutKeys() {
        for (s in Addons.SUGGESTED) assertTrue(s.url, HubBackup.plainUrl(s.url))
        assertTrue(HubBackup.plainUrl("https://torrentio.strem.fun/providers=yts,eztv%7Csort=seeders/manifest.json"))
        for (u in listOf(keyed, "https://comet.example/eyJkZWJyaWQiOiJ4In0/manifest.json", "https://t.example/realdebrid=ABCDEFGH/manifest.json", "https://u:senha@x.example/manifest.json"))
            assertFalse(u, HubBackup.plainUrl(u))
    }

    @Test fun wrongFilesAreRefused() {
        val data = HubBackup.pack(old)
        fun fails(bytes: ByteArray) = assertThrows(Backup.Failure::class.java) { Backup.decode("com.streamhub.hub", bytes.inputStream()) }
        fails("oi".toByteArray())
        assertTrue(fails(Backup.encode("com.streamhub.filmes", "1", data, 1)).message!!.contains("StreamHub-TV-backup"))
    }
}
