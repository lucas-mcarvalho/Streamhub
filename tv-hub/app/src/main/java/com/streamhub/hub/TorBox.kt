package com.streamhub.hub

import com.streamhub.anime.Torrents
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * TorBox: baixa torrents nos servidores dele e entrega o arquivo por link direto. Com a chave da pessoa (guardada só
 * na TV), os torrents que já estão no cache do TorBox tocam na hora, sem baixar nada pela TV.
 */
object TorBox {
    private const val API = "https://api.torbox.app/v1/api"

    val on get() = Store.torboxKey.isNotBlank()

    private suspend fun call(path: String, key: String = Store.torboxKey, form: Map<String, String>? = null, timeoutMs: Long = 20_000): Any? {
        if (key.isBlank()) throw Http.Failure("Coloque a chave do TorBox em Ajustes → TorBox")
        val headers = mutableMapOf("Authorization" to "Bearer $key", "Accept" to "application/json")
        val body = form?.entries?.joinToString("&") { Addons.enc(it.key) + "=" + Addons.enc(it.value) }
        if (body != null) headers["Content-Type"] = "application/x-www-form-urlencoded"
        val (status, text) = Http.raw(API + path, if (body != null) "POST" else "GET", body, headers, timeoutMs)
        val j = try { JSONObject(text) } catch (_: Exception) {
            throw Http.Failure(if (status == 401 || status == 403) "Chave do TorBox recusada" else "TorBox fora do ar ($status)")
        }
        val err = j.str("error")
        if (status == 401 || status == 403 || err == "AUTH_ERROR" || err == "BAD_TOKEN") throw Http.Failure("Chave do TorBox recusada: confira em Ajustes → TorBox")
        if (!j.optBoolean("success")) throw Http.Failure(j.str("detail") ?: err ?: "TorBox respondeu $status")
        return j.opt("data")
    }

    data class Account(val plan: String, val expires: String?)

    suspend fun account(key: String): Account {
        val d = call("/user/me", key) as? JSONObject ?: JSONObject()
        val plan = when (d.optInt("plan")) { 0 -> "Grátis"; 1 -> "Essential"; 2 -> "Pro"; 3 -> "Standard"; else -> "Plano ${d.optInt("plan")}" }
        return Account(plan, d.str("premium_expires_at")?.take(10))
    }

    private val cache = ConcurrentHashMap<String, Pair<Long, Boolean>>()

    /** Quais destes torrents já estão prontos no TorBox. Pergunta só pelos não consultados há pouco, em lotes de 50. */
    suspend fun cached(hashes: Collection<String>): Set<String> {
        val now = System.currentTimeMillis()
        val want = hashes.map { it.lowercase() }.filter { Regex("^[0-9a-f]{40}$").matches(it) }.toSet()
        val ask = want.filter { h -> cache[h]?.let { now - it.first > 600_000 } ?: true }
        for (part in ask.chunked(50)) {
            val found = call("/torrents/checkcached?hash=${part.joinToString(",")}&format=list") as? JSONArray
            val on = found.objects().map { it.optString("hash").lowercase() }.toSet()
            for (h in part) cache[h] = now to (h in on)
        }
        return want.filter { cache[it]?.second == true }.toSet()
    }

    private val VIDEO = Regex("\\.(mkv|mp4|m4v|avi|mov|webm|ts|m2ts|wmv|flv)$", RegexOption.IGNORE_CASE)
    private fun fileName(n: String) = n.substringAfterLast('/')

    data class Link(val url: String, val filename: String, val size: Long, val videoHash: String?)

    /** Arquivo do torrent: pelo nome do addon; pelo número do arquivo se bater com o episódio; pelo episódio; o maior. */
    private fun choose(files: List<JSONObject>, s: Source, episodes: List<Int>, season: Int): JSONObject? {
        val videos = files.filter { VIDEO.containsMatchIn(it.optString("name")) || it.optString("mimetype").startsWith("video/") }
        fun name(f: JSONObject) = fileName(f.str("short_name") ?: f.optString("name"))
        s.filename?.let { fn ->
            val want = fileName(fn).lowercase()
            (videos.firstOrNull { name(it).lowercase() == want }
                ?: videos.firstOrNull { val b = fileName(it.optString("name")).lowercase(); b.contains(want) || want.contains(b) })?.let { return it }
        }
        val byIdx = s.fileIdx?.takeIf { it >= 0 }?.let { i -> videos.firstOrNull { it.optInt("id") == i } }
        val eps = episodes.filter { it > 0 }.distinct()
        if (eps.isNotEmpty() && videos.size > 1) {
            fun isEp(f: JSONObject) = eps.any { Torrents.isEpisode(name(f), it, season) }
            if (byIdx != null && isEp(byIdx)) return byIdx
            videos.filter { isEp(it) }.maxByOrNull { it.optLong("size") }?.let { return it }
        }
        return byIdx ?: videos.maxByOrNull { it.optLong("size") }
    }

    /** Link direto do arquivo desta fonte (só para torrents já no cache do TorBox). */
    suspend fun link(s: Source, episodes: List<Int>, season: Int): Link {
        val hash = s.hash ?: throw Http.Failure("Fonte sem o hash do torrent")
        val magnet = s.magnet ?: ("magnet:?xt=urn:btih:$hash" + s.trackers.joinToString("") { "&tr=" + Addons.enc(it) })
        val added = call("/torrents/createtorrent", form = mapOf("magnet" to magnet), timeoutMs = 30_000) as? JSONObject
        val id = added?.int("torrent_id") ?: throw Http.Failure("O TorBox pôs o torrent na fila (limite de downloads da conta): tente de novo em instantes")
        var t: JSONObject? = null
        for (i in 0 until 6) {
            t = call("/torrents/mylist?id=$id&bypass_cache=true") as? JSONObject
            if (t?.optBoolean("download_present") == true && (t?.optJSONArray("files")?.length() ?: 0) > 0) break
            delay(1000)
        }
        val tt = t
        if (tt == null || !tt.optBoolean("download_present") || (tt.optJSONArray("files")?.length() ?: 0) == 0)
            throw Http.Failure("Este torrent ainda não está pronto no TorBox: escolha outra fonte ⚡")
        val f = choose(tt.arr("files").objects(), s, episodes, season) ?: throw Http.Failure("Nenhum vídeo neste torrent")
        val url = call("/torrents/requestdl?token=${Addons.enc(Store.torboxKey)}&torrent_id=${tt.optInt("id")}&file_id=${f.optInt("id")}&redirect=false", timeoutMs = 30_000) as? String
        if (url == null || !url.startsWith("http")) throw Http.Failure("O TorBox não devolveu o link do arquivo")
        return Link(url, fileName(f.str("short_name") ?: f.optString("name")), f.optLong("size"), f.str("opensubtitles_hash"))
    }
}
