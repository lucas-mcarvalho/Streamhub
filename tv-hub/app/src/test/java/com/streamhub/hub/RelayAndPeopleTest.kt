package com.streamhub.hub

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RelayAndPeopleTest {
    private val hash = "c1f61689123b32edd923fc86d143bc8100769e4e"
    private val addon = Addon("https://brasil/torbox=chave/manifest.json", JSONObject("""{"id":"org.brasilrd.addon","name":"BrasilRD","resources":["stream"]}"""), true, Scope.ALL, null)
    private val relay = "https://brasil/resolve/torbox/chave/$hash/s1e1/0/Serie.mkv?type=series&season=1&magnet=magnet%3A%3Fxt%3Durn%3Abtih%3A$hash%26dn%3DSerie%2B1&x=1"
    private fun stream(url: String) = JSONObject().put("name", "BrasilRD\n1080p").put("title", "Série - 1ª Temporada Completa [1080p]\n💾 6.80 GB ⚙️ BLUDV\n🌐 PT-BR")
        .put("fileIdx", 0).put("url", url).put("behaviorHints", JSONObject().put("filename", "Série - 1ª Temporada Completa [1080p]"))

    @Test fun relayedLinkBecomesTheTorrentOfTheTorBox() {
        val s = Streams.parse(stream(relay), addon, Kind.SERIES, torBox = true)!!
        assertTrue(s.torrent)
        assertEquals(hash, s.hash)
        assertNull(s.url)
        // o índice e o nome são do pacote, não do episódio: quem escolhe o arquivo é o TorBox, pelo número
        assertNull(s.fileIdx)
        assertNull(s.filename)
        assertTrue(s.dub)
        assertEquals(1080, s.resolution)
    }

    @Test fun withoutTorBoxTheLinkStays() {
        assertEquals("HTTP", Streams.parse(stream(relay), addon, Kind.SERIES)!!.kind)
        assertNull(Streams.relayedMagnet("https://outro/video.mp4?magnet=magnet%3A%3Fxt%3Durn%3Abtih%3A$hash"))
        assertNull(Streams.relayedMagnet("https://brasil/resolve/torbox/chave/x?type=movie"))
    }

    private fun meta(name: String, year: String, cast: List<String>, vararg genres: String) = JSONObject().put("id", name).put("name", name).put("poster", "p").put("releaseInfo", year)
        .put("genres", JSONArray(genres.toList())).put("app_extras", JSONObject().put("cast", JSONArray(cast.map { JSONObject().put("name", it) })))

    @Test fun filmographyKeepsOnlyTitlesWithThePerson() {
        val list = listOf(meta("Antigo", "1994", listOf("Zoë Kravitz"), "Drama"), meta("Homônimo", "2020", listOf("Outra Pessoa"), "Terror"),
            meta("Bastidores", "2025", listOf("Zoe Kravitz"), "Documentário"), meta("Novo", "2022", listOf("Zoe Kravitz"), "Ação"), meta("Sem data", "", listOf("Zoe Kravitz")))
        assertEquals(listOf("Novo", "Antigo", "Bastidores"), People.credits(list, "Zoë Kravitz", true).map { it.getString("name") })
        assertEquals(listOf("Novo", "Antigo", "Homônimo", "Bastidores"), People.credits(list, "Zoe Kravitz", false).map { it.getString("name") })
    }
}
