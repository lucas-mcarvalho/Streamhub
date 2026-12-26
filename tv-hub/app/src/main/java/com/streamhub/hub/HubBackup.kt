package com.streamhub.hub

import android.content.Context
import android.content.Intent
import android.util.Base64
import com.streamhub.anime.Backup
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import kotlin.concurrent.thread

/**
 * O que a TV põe no backup: perfis (com as imagens), listas, histórico, progresso, ajustes e addons. O arquivo é o de
 * [Backup], em Documentos/StreamHub. As chaves do TorBox e do OMDb e os links de addon com chave ficam de fora, porque
 * outros apps podem ler essa pasta; os addons pessoais que vêm no APK são instalados de novo por ele.
 */
internal object HubBackup {
    /** Só valem neste aparelho, são cache ou são segredo. */
    private val SKIP = setOf("torbox", "omdb", "update.checked", Store.ASK_RESTORE)
    private fun belongs(key: String) = key !in SKIP && !key.startsWith("pt:")
    private val POSITION = Regex("(p:[^:]+:)?pos:.+")
    /** Dados de um perfil: o principal usa as chaves sem prefixo. */
    private val PROFILE_LISTS = listOf("mylist", "history", "log")

    private fun Map<String, *>.arr(key: String): List<JSONObject> = (this[key] as? String)?.let { runCatching { JSONArray(it).objects() }.getOrNull() }.orEmpty()
    private fun Map<String, *>.obj(key: String): JSONObject = (this[key] as? String)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
    private fun Map<String, *>.words(key: String): List<String> = (this[key] as? String)?.let { runCatching { JSONArray(it).strings() }.getOrNull() }.orEmpty()
    private fun prefix(profile: String) = if (profile == "main") "" else "p:$profile:"
    private fun ref(o: JSONObject): String? = o.obj("item")?.let { "${it.optString("kind").lowercase()}:${it.optString("id")}" }

    private fun hasData(prefs: Map<String, *>, profile: String) = PROFILE_LISTS.any { prefs.arr(prefix(profile) + it).isNotEmpty() }
    fun hasData(prefs: Map<String, *>) = prefs.arr("profiles").any { hasData(prefs, it.optString("id")) }

    // ------------------------------------------------------------------ chaves nos links

    /** Configurações conhecidas que não são segredo (as do Torrentio). */
    private val PLAIN_OPTION = Regex("(providers|sort|qualityfilter|language|limit|sizefilter)=[\\w.,+-]*", RegexOption.IGNORE_CASE)
    private val PLAIN = listOf(Regex("[a-zA-Z.-]{1,20}"), Regex("v?\\d{1,3}(\\.\\d{1,3})*"), Regex("\\{\"language\":\"[\\w-]{2,5}\"\\}"))
    private fun plainSegment(s: String) = PLAIN.any { it.matches(s) } || s.split('|').all { PLAIN_OPTION.matches(it) }
    private fun rawSegments(url: String) = url.replace(Regex("^\\w+://[^/]*/?"), "").split('/').filter { it.isNotEmpty() && it != "manifest.json" }
    private fun decode(s: String) = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    /** O link não leva chave nem conta: é de uma sugestão do app ou só tem partes conhecidas. Na dúvida, fica de fora. */
    fun plainUrl(url: String) = Addons.SUGGESTED.any { it.url == url } ||
        (!Regex("^\\w+://[^/]*@").containsMatchIn(url) && url.none { it == '?' || it == '#' } && rawSegments(url).all { plainSegment(decode(it)) })

    /** Os pedaços de um link com chave que não podem aparecer em nenhum outro dado do backup. */
    private fun secretsOf(url: String) = rawSegments(url).filter { !plainSegment(decode(it)) }.flatMap { raw ->
        val s = decode(raw)
        listOf(raw, s) + s.split('|').filter { !PLAIN_OPTION.matches(it) }.map { it.substringAfter('=') }
    }

    // ------------------------------------------------------------------ reunir

    fun pack(prefs: Map<String, *>, images: Map<String, String> = emptyMap()): JSONObject {
        val addons = prefs.arr(Addons.KEY)
        val (plain, secret) = addons.partition { plainUrl(it.optString("url")) }
        val hidden = (listOf(prefs["torbox"], prefs["omdb"]).filterIsInstance<String>() + secret.flatMap { secretsOf(it.optString("url")) })
            .filter { it.length >= 6 }.distinct().sortedByDescending { it.length }
        val out = JSONObject()
        for (key in prefs.keys.filter(::belongs).sorted()) when (val v = prefs[key]) {
            is Float -> out.put(key, v.toDouble())
            is String -> {
                if (key.startsWith("lastAddon:") && !plainUrl(v)) continue
                val text = if (key == Addons.KEY) JSONArray(plain).toString() else v
                out.put(key, hidden.fold(text) { t, s -> t.replace(s, "") })
            }
        }
        val missing = secret.map { JSONObject().put("sid", it.str("sid") ?: "").put("id", it.obj("manifest")?.optString("id") ?: "").put("name", it.obj("manifest")?.optString("name") ?: "") }
        return JSONObject().put("prefs", out).put("missing", JSONArray(missing)).put("images", JSONObject(images.toSortedMap() as Map<*, *>))
    }

    // ------------------------------------------------------------------ juntar

    /** {@code values}: o que gravar (null apaga). {@code addAgain}: addons de link pessoal que a pessoa precisa pôr de novo. */
    class Merged(val values: Map<String, Any?>, val addAgain: List<String>)

    /**
     * Junta o backup com o que já está na TV: nada da pessoa é apagado, e no mesmo título vale o mais recente.
     * {@code bundled}: marcas dos addons que este APK sabe instalar sozinho.
     */
    fun merge(current: Map<String, *>, data: JSONObject, bundled: Set<String> = emptySet()): Merged {
        val saved = data.getJSONObject("prefs").let { o ->
            o.keys().asSequence().filter(::belongs).associateWith { k -> if (POSITION.matches(k)) (o.opt(k) as? Number)?.toFloat() else o.opt(k) as? String }
        }
        val out = LinkedHashMap<String, Any?>()

        val profiles = saved.arr("profiles")
        val ids = profiles.map { it.optString("id") }
        // o perfil que a instalação nova cria sozinha sai, se ainda não foi usado
        val extra = current.arr("profiles").filter { it.optString("id") !in ids && (profiles.isEmpty() || hasData(current, it.optString("id"))) }
        out["profiles"] = JSONArray(profiles + extra).toString()

        for (id in ids) {
            val pre = prefix(id)
            fun newest(key: String, max: Int, same: (JSONObject) -> String?) {
                val all = (current.arr(pre + key) + saved.arr(pre + key)).sortedByDescending { it.optLong(if (key == "mylist") "added" else "updated") }
                if (all.isNotEmpty() || saved[pre + key] != null) out[pre + key] = JSONArray(all.distinctBy(same).take(max)).toString()
            }
            newest("mylist", Int.MAX_VALUE, ::ref)
            newest("history", 80, ::ref)
            newest("log", 300) { "${ref(it)}#${it.optInt("epKey")}" }
            val seen = current.obj(pre + "watched")
            val before = saved.obj(pre + "watched")
            for (k in before.keys()) {
                val eps = listOf(seen, before).flatMap { o -> o.arr(k).let { a -> (0 until (a?.length() ?: 0)).map { a!!.optInt(it) } } }
                seen.put(k, JSONArray(eps.distinct()))
            }
            if (seen.length() > 0) out[pre + "watched"] = seen.toString()
            saved[pre + "settings"]?.let { out[pre + "settings"] = it }
        }
        saved["profile.last"]?.let { out["profile.last"] = it }

        // addons: os do backup, na ordem dele; os que a pessoa tinha removido (já oferecidos e ausentes) não voltam
        val missing = data.arr("missing").objects()
        fun reinstalls(m: JSONObject) = m.optString("sid").let { sid -> sid in bundled || Addons.SUGGESTED.any { it.sid == sid && it.token != null } }
        if (saved[Addons.KEY] != null) {
            val addons = saved.arr(Addons.KEY)
            val back = missing.filter(::reinstalls).map { it.optString("sid") }
            val offered = saved.words(Addons.OFFERED) - back.toSet()
            val mine = current.arr(Addons.KEY).filter { a -> addons.none { it.optString("url") == a.optString("url") } && (a.str("sid") == null || a.str("sid") !in offered) }
            out[Addons.KEY] = JSONArray(addons + mine).toString()
            out[Addons.OFFERED] = JSONArray(offered).toString()
        }

        val marks = saved.obj("sourceMarks")
        current.obj("sourceMarks").let { now -> for (k in now.keys()) marks.put(k, now.get(k)) }
        if (marks.length() > 0) out["sourceMarks"] = marks.toString()

        // o resto (posições, último addon de cada título…): só o que a TV ainda não tem
        for ((k, v) in saved) if (v != null && k !in out && ((current[k] as? Float ?: 0f) == 0f && current[k] !is String)) out[k] = v
        out[Store.ASK_RESTORE] = null
        return Merged(out, missing.filterNot(::reinstalls).map { it.optString("name") })
    }

    /** Para a lista de escolha: quantos perfis e títulos há no backup. */
    fun summary(data: JSONObject): Pair<Int, Int> {
        val prefs = data.optJSONObject("prefs") ?: return 0 to 0
        val map = prefs.keys().asSequence().associateWith { prefs.opt(it) }
        val ids = map.arr("profiles").map { it.optString("id") }
        return ids.size to ids.sumOf { id -> PROFILE_LISTS.flatMap { map.arr(prefix(id) + it).mapNotNull(::ref) }.distinct().size }
    }

    // ------------------------------------------------------------------ no aparelho

    /** Grava a cópia automática em segundo plano. App vazio não grava nada. */
    fun autoSave(ctx: Context, done: () -> Unit = {}) {
        thread(name = "backup") {
            val prefs = Store.snapshot()
            if (hasData(prefs)) Backup.autoSave(ctx, pack(prefs, AvatarImages.all().mapValues { Base64.encodeToString(it.value, Base64.NO_WRAP) }))
            done()
        }
    }

    /** Recupera um backup já lido. Depois é preciso reabrir o app ([restart]). Devolve os addons a adicionar de novo. */
    fun restore(file: JSONObject): List<String> {
        val data = file.getJSONObject("data")
        val r = merge(Store.snapshot(), data, Addons.bundledSids())
        data.optJSONObject("images")?.let { o ->
            AvatarImages.restore(o.keys().asSequence().toList().mapNotNull { k -> runCatching { k to Base64.decode(o.getString(k), Base64.DEFAULT) }.getOrNull() }.toMap())
        }
        Store.restore(r.values)
        return r.addAgain
    }

    /** Reabre o app do zero: perfis, tema e addons são lidos na abertura. */
    fun restart(ctx: Context) {
        val launch = Intent(ctx, HubActivity::class.java)
        ctx.startActivity(Intent.makeRestartActivityTask(launch.component))
        Runtime.getRuntime().exit(0)
    }
}
