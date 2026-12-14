package com.streamhub.hub

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.streamhub.anime.Torrents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * O que a tela de fontes precisa saber do vídeo: o título, os ids para os addons, o rótulo do episódio, como achar o
 * arquivo nos pacotes de temporada e qual é o próximo episódio.
 */
@Immutable
class WatchCtx(
    val item: Item,
    val lookup: Lookup,
    val label: String,
    /** temporada × 1000 + episódio (série), o número (anime), 0 (filme) */
    val epKey: Int,
    val season: Int?,
    val episode: Int?,
    /** números que podem aparecer no nome do arquivo do episódio, e a temporada */
    val fileEpisodes: List<Int>,
    val fileSeason: Int,
    val thumb: String?,
    val mal: Int? = null,
    val hasNext: Boolean = false,
    /** o próximo episódio (calculado só quando for usado) */
    val next: () -> WatchCtx? = { null },
) {
    val kind get() = item.kind
}

@Stable
class Phase(val step: String, val error: String? = null, val peers: Int = 0, val rate: Long = 0, val buffer: Float = 0f, val name: String? = null)

/**
 * Começa uma fonte: link direto (procura a legenda e abre o player), TorBox (pede o link do arquivo) ou torrent na
 * própria TV (espera o começo do vídeo). O andamento sai em {@code phase}.
 */
@Stable
class Starter(private val ctx: WatchCtx) {
    var phase by mutableStateOf<Phase?>(null)
        private set
    private var job: Job? = null
    private var torrentHash: String? = null
    @Volatile private var openNow = false

    /** Legendas pelos ids do episódio, buscadas assim que a tela abre (ficam prontas quando a pessoa escolhe). */
    private val subsByIds = RowCache.scope.async(Dispatchers.IO) {
        runCatching { Addons.subtitles(ctx.kind, ctx.lookup.types, ctx.lookup.ids) }.getOrDefault(emptyList())
    }
    private val skips = RowCache.scope.async(Dispatchers.IO) {
        if (ctx.kind == Kind.ANIME && ctx.episode != null) AniList.skips(ctx.mal, ctx.episode) else JSONArray()
    }

    val busy get() = phase != null && phase?.step != "error"

    private var last: Pair<Source, Boolean>? = null

    /** A fonte que falhou era do TorBox: dá para tocar o mesmo torrent pela TV. */
    val canRetryAsTorrent get() = phase?.step == "error" && last?.second == true && Store.settings.torrents

    fun retryAsTorrent() {
        val (s, _) = last ?: return
        phase = null
        start(s, instant = true, forceTorrent = true)
    }

    fun start(s: Source, instant: Boolean, forceTorrent: Boolean = false) {
        if (busy) return
        last = s to (instant && !forceTorrent)
        job = RowCache.scope.launch {
            try {
                when {
                    instant && !forceTorrent -> startTorBox(s)
                    s.torrent -> startTorrent(s)
                    else -> {
                        phase = Phase("subtitles")
                        val subs = findSubs(s)
                        play(s, s.url!!, s.headers, subs, null)
                    }
                }
            } catch (e: Exception) {
                if (isActive) {
                    phase = Phase("error", Http.friendly(e))
                    torrentHash?.let { h -> withContext(Dispatchers.IO) { Torrents.stopHash(h) } }
                    torrentHash = null
                }
            }
        }
    }

    fun openNow() { openNow = true }

    fun cancel() {
        job?.cancel()
        job = null
        phase = null
        val h = torrentHash
        torrentHash = null
        if (h != null) RowCache.scope.launch(Dispatchers.IO) { Torrents.stopHash(h) }
    }

    fun clearError() { if (phase?.step == "error") phase = null }

    private suspend fun findSubs(s: Source, filename: String? = null, hash: String? = null, size: Long? = null): List<Addons.Subtitle> = coroutineScope {
        val none = emptyList<Addons.Subtitle>()
        val byFile: kotlinx.coroutines.Deferred<List<Addons.Subtitle>>? = if (filename != null || hash != null || s.filename != null || s.subtitles.isNotEmpty())
            async(Dispatchers.IO) { runCatching { Addons.subtitles(ctx.kind, ctx.lookup.types, ctx.lookup.ids, s, filename, hash, size) }.getOrDefault(none) } else null
        val a: List<Addons.Subtitle> = if (byFile != null) within(6000, none) { byFile.await() } else none
        var b: List<Addons.Subtitle> = within(4000, none) { subsByIds.await() }
        if ((a + b).none { it.lang.startsWith("pt") }) b = within(6000, b) { subsByIds.await() }
        a + b.filter { x -> a.none { it.url == x.url } }
    }

    private suspend fun startTorBox(s: Source) {
        phase = Phase("link")
        val l = TorBox.link(s, ctx.fileEpisodes, ctx.fileSeason)
        phase = Phase("subtitles")
        val subs = findSubs(s, l.filename, l.videoHash, l.size)
        play(s.copy(kind = "HTTP", filename = l.filename, sizeBytes = l.size), l.url, emptyMap(), subs, null)
    }

    private suspend fun startTorrent(s: Source) {
        phase = Phase("connecting")
        torrentHash = s.hash
        openNow = false
        val args = JSONObject().put("infoHash", s.infoHash ?: JSONObject.NULL).put("magnet", s.magnet ?: JSONObject.NULL)
            .put("fileIdx", s.fileIdx ?: -1).put("filename", s.filename ?: "").put("episodes", JSONArray(ctx.fileEpisodes.filter { it > 0 }.distinct()))
            .put("season", ctx.fileSeason).put("trackers", JSONArray(s.trackers)).put("name", s.filename ?: s.description.lineSequence().firstOrNull() ?: "")
            .put("timeoutMs", 90_000)
        val poll = RowCache.scope.launch {
            while (isActive) {
                val st = withContext(Dispatchers.IO) { Torrents.status() }
                if (phase?.step == "connecting") phase = Phase("connecting", peers = st.optInt("peers"), rate = st.optLong("rate"))
                delay(1000)
            }
        }
        val t = try { withContext(Dispatchers.IO) { Torrents.start(args) } } finally { poll.cancel() }
        torrentHash = t.optString("hash")
        val t0 = System.currentTimeMillis()
        var st = JSONObject()
        while (!openNow) {
            st = withContext(Dispatchers.IO) { Torrents.status() }
            phase = Phase("buffering", peers = st.optInt("peers"), rate = st.optLong("rate"), buffer = st.optDouble("buffer", 0.0).toFloat(), name = st.str("name"))
            if (st.optString("state") == "ready" || st.optString("state") == "idle") break
            if (System.currentTimeMillis() - t0 > 120_000) break
            delay(700)
        }
        phase = Phase("subtitles", peers = st.optInt("peers"), rate = st.optLong("rate"), name = st.str("name"))
        val subs = findSubs(s, t.optString("name"), st.str("videoHash"), st.long("videoSize"))
        val hash = torrentHash
        torrentHash = null   // a partir daqui o player cuida do torrent (e o para ao fechar)
        play(s.copy(filename = t.optString("name")), t.optString("url"), emptyMap(), subs, hash)
    }

    private suspend fun play(s: Source, url: String, headers: Map<String, String>, subs: List<Addons.Subtitle>, torrent: String?) {
        val skips = within(1500, JSONArray()) { skips.await() }
        val st = Store.settings
        val dub = st.dub(ctx.kind)
        val audio = if (dub) listOf("pt-BR", "pt") else if (ctx.kind == Kind.ANIME) listOf("ja", "pt-BR", "pt") else emptyList()
        val args = JSONObject()
            .put("url", url).put("headers", JSONObject(headers as Map<*, *>)).put("torrent", torrent != null).put("torrentHash", torrent ?: "")
            .put("title", ctx.item.title).put("subtitle", ctx.label).put("advertised", s.resolution).put("ptbr", Streams.hardsub(s))
            .put("hls", torrent == null && Regex("\\.m3u8($|[?&#])|[?&][^=]*=\\.m3u8", RegexOption.IGNORE_CASE).containsMatchIn(url))
            .put("subtitles", JSONArray(subs.map { JSONObject().put("url", it.url).put("lang", it.lang).put("label", it.label) }))
            .put("skips", skips).put("startMs", (Store.position(ctx.item.ref, ctx.epKey) * 1000).toLong())
            .put("hasNext", ctx.hasNext).put("autoSkip", ctx.kind == Kind.ANIME && st.autoSkip)
            .put("audioLangs", JSONArray(audio)).put("dubFirst", dub).put("subtitleSize", st.subtitleSize).put("addon", s.addon)
        Store.putString("lastAddon:${ctx.item.ref}", s.addonUrl)
        phase = null
        Playback.launch(ctx, args)
    }
}

/**
 * Busca de antemão: as fontes (e o que está pronto no TorBox) de um episódio começam a ser buscadas antes de a pessoa
 * apertar Assistir. As respostas ficam no cache, e a tela de fontes abre com a lista já pronta.
 */
object Prefetch {
    private var last: String? = null
    private var job: Job? = null

    fun sources(ctx: WatchCtx?) {
        if (ctx == null) return
        val key = ctx.item.ref + ":" + ctx.epKey
        if (key == last) return
        last = key
        job?.cancel()
        job = RowCache.scope.launch(Dispatchers.IO) {
            val results = coroutineScope {
                Addons.active(ctx.kind).filter { it.has("stream") }.map { a -> async { runCatching { Addons.streamsFor(a, ctx.lookup) }.getOrNull() } }.awaitAll()
            }
            if (TorBox.on) runCatching { TorBox.cached(results.filterNotNull().flatMap { r -> r.sources.mapNotNull { if (it.torrent) it.hash else null } }) }
        }
    }
}

/** Abre o player e trata a volta: guarda o progresso e, se for o caso, abre as fontes do próximo episódio. */
object Playback {
    var launcher: ((String) -> Unit)? = null
    private var current: WatchCtx? = null

    fun launch(ctx: WatchCtx, args: JSONObject) {
        current = ctx
        // a tela de fontes sai da pilha: ao fechar o player, volta para o título
        if (Nav.top.screen is Screen.Sources) Nav.pop()
        launcher?.invoke(args.toString())
    }

    fun closed(json: String?) {
        val ctx = current ?: return
        current = null
        val r = runCatching { JSONObject(json ?: return) }.getOrNull() ?: return
        val pos = r.optDouble("position")
        val dur = r.optDouble("duration")
        val ended = r.optBoolean("ended")
        val finished = ended || (dur > 0 && pos / dur > 0.9)
        if (dur > 0 || finished) {
            Store.saveProgress(Progress(ctx.item, ctx.epKey, ctx.season, ctx.episode, ctx.label, ctx.thumb, if (finished) 0.0 else pos, dur, System.currentTimeMillis(), finished))
        }
        if (ctx.hasNext && (r.optBoolean("next") || (ended && Store.settings.autoNext))) {
            ctx.next()?.let { Nav.push(Screen.Sources(it, Store.string("lastAddon:${ctx.item.ref}"))) }
        }
    }
}
