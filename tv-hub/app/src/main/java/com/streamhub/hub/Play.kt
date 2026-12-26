package com.streamhub.hub

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.streamhub.anime.Torrents
import com.streamhub.anime.DubSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
    /** episódios em volta deste, para a lista do player (Voltar abre a lista) */
    val episodes: List<EpBrief> = emptyList(),
    /** o contexto de outro episódio do mesmo título, pelo epKey */
    val forEpisode: (Int) -> WatchCtx? = { null },
    /** duração do catálogo (min), para conferir a da fonte */
    val runtimeMin: Int? = null,
) {
    val kind get() = item.kind
    /** o vídeo (título e episódio): as fontes marcadas como erradas ou conferidas ficam guardadas por ele */
    val video get() = item.ref + ":" + epKey
    /** o que conferir no nome das fontes (animes ficam de fora: nomes e numerações demais) */
    val expect: SourceMatch.Expect? get() = if (kind == Kind.ANIME) null
        else SourceMatch.Expect(lookup.titles, lookup.year, season, episode, kind == Kind.MOVIE)
}

/** Episódio na lista do player: imagem, nome e sinopse. */
@Immutable
class EpBrief(val key: Int, val label: String, val title: String?, val overview: String?, val thumb: String?, val date: String?) {
    fun toJson(watched: Boolean, pos: Double): JSONObject = JSONObject().put("key", key).put("label", label).put("title", title ?: JSONObject.NULL)
        .put("overview", overview ?: JSONObject.NULL).put("thumb", thumb ?: JSONObject.NULL).put("date", date ?: JSONObject.NULL)
        .put("watched", watched).put("position", pos)

    companion object {
        /** Só os episódios em volta do atual (séries enormes teriam mil itens: o player abre com a lista leve). */
        fun around(list: List<EpBrief>, key: Int): List<EpBrief> {
            val i = list.indexOfFirst { it.key == key }.coerceAtLeast(0)
            return list.subList((i - 40).coerceAtLeast(0), (i + 80).coerceAtMost(list.size))
        }
    }
}

@Stable
class Phase(val step: String, val error: String? = null, val peers: Int = 0, val rate: Long = 0, val buffer: Float = 0f, val name: String? = null)

/**
 * Começa uma fonte: link direto (procura a legenda e abre o player), TorBox (pede o link do arquivo) ou torrent na
 * própria TV (espera o começo do vídeo). O andamento sai em {@code phase}.
 */
@Stable
class Starter(private val ctx: WatchCtx, private val sink: (WatchCtx, JSONObject) -> Unit = Playback::launch) {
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

    /** Fontes dubladas para sincronizar com a escolhida (vazio: tocar a fonte como ela é). */
    private var dubs = emptyList<Source>()
    /** A sincronização falhou: dá para assistir a fonte no áudio original. */
    private var original: JSONObject? = null
    val canPlayOriginal get() = phase?.step == "error" && original != null

    /** o player já abriu com o plano do trecho inicial; a análise continua e manda os planos novos por aqui */
    private var session: DubSession? = null

    fun playOriginal() {
        val a = original ?: return
        original = null
        phase = null
        sink(ctx, a)
    }

    /** fontes de nome conferido para o player comparar o áudio (é mesmo o título?) e a identidade da fonte escolhida */
    private var refs = emptyList<com.streamhub.anime.SourceVerify.Ref>()
    private var markId: String? = null

    fun start(s: Source, instant: Boolean, forceTorrent: Boolean = false, dubs: List<Source> = emptyList(),
              refs: List<com.streamhub.anime.SourceVerify.Ref> = this.refs.takeIf { last?.first?.key == s.key } ?: emptyList()) {
        if (busy) return
        session = null
        this.dubs = dubs
        this.refs = refs
        markId = SourceMatch.ident(s)
        original = null
        last = s to (instant && !forceTorrent)
        job = RowCache.scope.launch(start = CoroutineStart.LAZY) {
            try {
                when {
                    instant && !forceTorrent -> startTorBox(s)
                    s.torrent -> startTorrent(s)
                    else -> {
                        playDirect(s, s.url!!, s.headers)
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
        job?.start()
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
        playDirect(s.copy(kind = "HTTP", filename = l.filename, sizeBytes = l.size), l.url, emptyMap(), l.videoHash, l.size)
    }

    private suspend fun playDirect(s: Source, url: String, headers: Map<String, String>, hash: String? = null, size: Long? = null) = coroutineScope {
        phase = Phase("subtitles")
        if (dubs.isEmpty()) {
            play(s, url, headers, findSubs(s, s.filename, hash, size), null)
        } else {
            // Não bloquear as primeiras amostras esperando por addons de legendas.
            val subtitles = async { findSubs(s, s.filename, hash, size) }
            play(s, url, headers, emptyList(), null, subtitles)
        }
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

    private suspend fun play(s: Source, url: String, headers: Map<String, String>, subs: List<Addons.Subtitle>, torrent: String?, pendingSubs: kotlinx.coroutines.Deferred<List<Addons.Subtitle>>? = null) {
        val skips = within(1500, JSONArray()) { skips.await() }
        val st = Store.settings
        val dub = st.dub(ctx.kind)
        val audio = if (dub) listOf("pt-BR", "pt") else if (ctx.kind == Kind.ANIME) listOf("ja", "pt-BR", "pt") else emptyList()
        // Para TorBox e torrent local, guardar a opção do addon antes de resolver o link.
        val (chosen, box) = last ?: return
        val args = JSONObject()
            .put("selection", LastSource.remember(chosen, box))
            .put("url", url).put("headers", JSONObject(headers as Map<*, *>)).put("torrent", torrent != null).put("torrentHash", torrent ?: "")
            .put("title", ctx.item.title).put("subtitle", ctx.label).put("advertised", s.resolution).put("ptbr", Streams.hardsub(s))
            .put("hls", torrent == null && Regex("\\.m3u8($|[?&#])|[?&][^=]*=\\.m3u8", RegexOption.IGNORE_CASE).containsMatchIn(url))
            .put("subtitles", JSONArray(subs.map { JSONObject().put("url", it.url).put("lang", it.lang).put("label", it.label) }))
            .put("skips", skips).put("startMs", (Store.position(ctx.item.ref, ctx.epKey) * 1000).toLong())
            .put("hasNext", ctx.hasNext).put("autoSkip", ctx.kind == Kind.ANIME && st.autoSkip)
            .put("audioLangs", JSONArray(audio)).put("dubFirst", dub).put("subtitleSize", st.subtitleSize).put("addon", s.addon)
            .put("autoNext", st.autoNext).put("current", ctx.epKey)
            .put("markId", markId ?: SourceMatch.ident(s))
        // conferência da fonte no player: a duração contra a do catálogo e o áudio contra fontes de nome conferido
        if (ctx.kind != Kind.ANIME) args.put("verify", JSONObject().put("expectedMin", ctx.runtimeMin ?: 0).put("movie", ctx.kind == Kind.MOVIE)
            .put("refs", JSONArray(refs.map { JSONObject().put("url", it.url).put("headers", JSONObject(it.headers as Map<*, *>)).put("name", it.name) })))
        // lista de episódios do player (Voltar abre): os em volta deste, com o que já foi visto e onde parou
        val watched = Store.watched[ctx.item.ref] ?: emptySet()
        if (ctx.episodes.isNotEmpty()) args.put("episodes", JSONArray(EpBrief.around(ctx.episodes, ctx.epKey).map {
            it.toJson(it.key in watched, Store.position(ctx.item.ref, it.key))
        }))
        Store.putString("lastAddon:${ctx.item.ref}", s.addonUrl)
        if (dubs.isNotEmpty() && torrent == null) {
            // dublado sincronizado: a imagem desta fonte com o áudio em português de uma fonte dublada
            phase = Phase("dubsync", name = "Preparando…")
            val owner = job
            val analysis = currentCoroutineContext()[Job]
            val lastUi = java.util.concurrent.atomic.AtomicLong(0)
            fun selectDub(result: DubAnalyzer.Result) {
                val source = dubs.firstOrNull { it.url == result.dub.url && it.headers == result.dub.headers }
                args.put("selection", source?.let { LastSource.remember(chosen, box, it) })
            }
            suspend fun attachSubs() {
                if (pendingSubs != null) args.put("subtitles", JSONArray(pendingSubs.await().map {
                    JSONObject().put("url", it.url).put("lang", it.lang).put("label", it.label)
                }))
            }
            try {
                val live = DubAnalyzer.Live(start = { first ->
                    // achou o ponto: o player abre dublado e a conferência do resto segue enquanto a pessoa assiste
                    if (pendingSubs != null && !pendingSubs.isCompleted) within(1500, Unit) { pendingSubs.await(); Unit }
                    withContext(Dispatchers.Main.immediate) {
                        if (job !== owner || analysis?.isActive != true) false else {
                            if (pendingSubs?.isCompleted == true) attachSubs()
                            val bridge = DubSession(first.r, first.plan) { analysis?.cancel() }
                            session = bridge
                            DubSession.publish(bridge)
                            selectDub(first)
                            args.put("dub", first.toJson().put("session", bridge.token)).put("dubFirst", true)
                            phase = null
                            sink(ctx, args)
                            true
                        }
                    }
                }, plan = { r, plan -> session?.update(r, plan) })
                val res = DubAnalyzer.run(DubAnalyzer.Input(url, headers, s.addon),
                    dubs.map { DubAnalyzer.Input(it.url!!, it.headers, it.addon) },
                    "${ctx.item.ref}:${ctx.epKey}", args.optLong("startMs") / 1000.0, live) { text, progress ->
                    val now = android.os.SystemClock.elapsedRealtime()
                    val previous = lastUi.get()
                    if (now - previous > 350 && lastUi.compareAndSet(previous, now)) RowCache.scope.launch {
                        if (job === owner && analysis?.isActive == true && phase?.step == "dubsync")
                            phase = Phase("dubsync", buffer = progress, name = text)
                    }
                }
                currentCoroutineContext().ensureActive()
                session?.let { it.finish(res.r, res.plan); return }
                attachSubs()
                selectDub(res)
                args.put("dub", res.toJson()).put("dubFirst", true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                val message = if (e is DubAnalyzer.Failed) e.message ?: "falha" else Http.friendly(e)
                session?.let { it.fail(message.replaceFirstChar { c -> c.lowercase() }); return }
                attachSubs()
                original = args
                phase = Phase("error", message)
                return
            } finally {
                if (job === owner) session?.fail("a conferência foi interrompida")
            }
        }
        currentCoroutineContext().ensureActive()
        phase = null
        sink(ctx, args)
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

/**
 * Abre o player e trata a volta: guarda o progresso e, se for o caso, abre as fontes do próximo episódio. Com o player
 * aberto, troca de episódio sem sair dele ({@link #switchTo}): a fonte do outro episódio é escolhida sozinha.
 */
object Playback {
    var launcher: ((String) -> Unit)? = null
    /** o que está tocando (na tela cheia ou na janela da tela do título) */
    var current by mutableStateOf<WatchCtx?>(null)
        private set
    /** a fonte aberta (para marcar como errada ou conferida quando o player disser) */
    private var currentMark: String? = null
    private var selection: String? = null
    private var switching: Job? = null
    /** o episódio aberto está com o dublado sincronizado: o próximo também tenta */
    private var synced = false

    fun launch(ctx: WatchCtx, args: JSONObject) {
        Mini.close()   // outro vídeo: o da janela fecha antes (guarda o progresso e libera o decodificador)
        current = ctx
        selection = args.str("selection")
        currentMark = args.optString("markId").ifBlank { null }
        synced = args.has("dub")
        // a tela de fontes sai da pilha: ao fechar o player, volta para o título
        if (Nav.top.screen is Screen.Sources) Nav.pop()
        launcher?.invoke(args.toString())
    }

    private fun save(ctx: WatchCtx, r: JSONObject) {
        if (r.optString("verify") == "different") return
        val pos = r.optDouble("position", 0.0)
        val dur = r.optDouble("duration")
        val finished = r.optBoolean("ended") || (dur > 0 && pos / dur > 0.9)
        if (dur > 0 || finished) {
            Store.saveProgress(Progress(ctx.item, ctx.epKey, ctx.season, ctx.episode, ctx.label, ctx.thumb, if (finished) 0.0 else pos, dur, System.currentTimeMillis(), finished, selection))
        }
    }

    /** Guarda onde o vídeo da janela está, sem fechá-lo. */
    fun checkpoint(state: JSONObject) { current?.let { save(it, state) } }

    /** {@code quiet}: a pessoa saiu do título com o vídeo na janela, então nada abre sozinho. */
    fun closed(json: String?, quiet: Boolean = false) {
        // sem dados: é só o aviso atrasado de um player que já tinha fechado na janela
        if (json == null) return
        switching?.cancel()
        val ctx = current ?: return
        current = null
        val r = runCatching { JSONObject(json) }.getOrNull() ?: return
        save(ctx, r)
        // o player conferiu a fonte: a errada vai para o fim da lista com o aviso, e as fontes abrem de novo para trocar
        val mark = currentMark
        currentMark = null
        when (r.optString("verify")) {
            "different" -> {
                mark?.let { SourceMatch.mark(ctx.video, it, "bad") }
                if (!r.optBoolean("ended") && !quiet) { Nav.push(Screen.Sources(ctx)); return }
            }
            "same" -> mark?.let { SourceMatch.mark(ctx.video, it, "ok") }
        }
        if (!quiet && ctx.hasNext && (r.optBoolean("next") || (r.optBoolean("ended") && Store.settings.autoNext))) {
            ctx.next()?.let { Nav.push(Screen.Sources(it, Store.string("lastAddon:${ctx.item.ref}"))) }
        }
    }

    /**
     * Pedido do player: tocar outro episódio ({@code key}, ou -1 para o próximo) sem sair dele. Guarda onde parou neste,
     * escolhe a fonte do outro (o mesmo addon primeiro) e devolve os dados para o player trocar o vídeo.
     */
    fun switchTo(key: Int, state: JSONObject, report: (String) -> Unit, done: (String?, String?) -> Unit) {
        val ctx = current ?: return done(null, "O episódio atual não está mais aberto.")
        val target = (if (key < 0) ctx.next() else ctx.forEpisode(key)) ?: return done(null, "Esse episódio ainda não está disponível.")
        save(ctx, state)
        swap(target, done) { AutoPlay.resolve(target, Store.string("lastAddon:${ctx.item.ref}"), report, synced) }
    }

    private fun swap(target: WatchCtx, done: (String?, String?) -> Unit, find: suspend () -> JSONObject) {
        switching?.cancel()
        switching = RowCache.scope.launch {
            runCatching { find() }
                .onSuccess { args -> current = target; selection = args.str("selection"); currentMark = args.optString("markId").ifBlank { null }; synced = args.has("dub"); done(args.toString(), null) }
                .onFailure { e -> if (e !is kotlinx.coroutines.CancellationException) done(null, Http.friendly(e)) }
        }
    }

    /** "Trocar fonte" no player: as fontes do vídeo aberto, na ordem recomendada, e a troca por uma delas. */
    val sources = object : com.streamhub.anime.PlayerActivity.SourceSwitcher {
        private var offered: AutoPlay.Options? = null
        private var video: String? = null

        override fun list(done: (String?, String?) -> Unit) {
            val ctx = current ?: return done(null, "O vídeo atual não está mais aberto.")
            RowCache.scope.launch {
                runCatching { AutoPlay.options(ctx) }.onSuccess { o ->
                    offered = o
                    video = ctx.video
                    done(JSONArray(o.sources.mapIndexed { i, s ->
                        JSONObject().put("key", i).put("title", (Streams.packFile(s) ?: s.description.lineSequence().firstOrNull { it.isNotBlank() } ?: s.name).trim())
                            .put("detail", s.description.lineSequence().filter { it.isNotBlank() }.drop(1).joinToString(" · ") { it.trim() })
                            .put("tags", listOfNotNull(s.addon, s.resLabel.takeIf { it != "?" }, Fmt.size(s.sizeBytes).ifEmpty { null },
                                if (s.dub) "Dublado" else if (s.ptbr) "Legenda PT" else null, if (o.instant(s)) "⚡ TorBox" else if (s.torrent) "Baixa o arquivo" else null).joinToString(" · "))
                            .put("current", SourceMatch.ident(s) == currentMark)
                    }).toString(), null)
                }.onFailure { done(null, Http.friendly(it)) }
            }
        }

        override fun pick(key: Int, state: JSONObject, report: (String) -> Unit, done: (String?, String?) -> Unit) {
            val ctx = current ?: return done(null, "O vídeo atual não está mais aberto.")
            val o = offered.takeIf { video == ctx.video }
            val s = o?.sources?.getOrNull(key) ?: return done(null, "A lista mudou: abra de novo.")
            // a nova começa no mesmo ponto; a que era outro vídeo fica marcada e não conta como progresso
            if (state.optString("verify") == "different") currentMark?.let { SourceMatch.mark(ctx.video, it, "bad") }
            save(ctx, state)
            swap(ctx, done) { AutoPlay.open(ctx, s, o.instant(s), SourceMatch.references(s, o.sources, ctx.expect, SourceMatch.marks(ctx.video)), report) }
        }
    }

    fun cancelSwitch() { switching?.cancel(); switching = null }
}

/**
 * Escolhe e abre sozinho a melhor fonte de um episódio, sem a tela de fontes: o addon usado no episódio anterior
 * primeiro (o mesmo grupo e a mesma qualidade costumam continuar), depois os outros. Tenta até 3 fontes.
 */
object AutoPlay {
    suspend fun resolve(ctx: WatchCtx, preferAddon: String?, report: (String) -> Unit, sync: Boolean = false): JSONObject {
        val settings = Store.settings
        // sem conseguir sincronizar, o dublado vem de uma fonte dublada
        val preferDub = settings.dub(ctx.kind) || sync
        if (sync) runCatching { synced(ctx, preferAddon, report) }.onSuccess { return it }
            .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e; report("Sem sincronizar (${e.message}); procurando fonte dublada…") }
        val addons = Addons.active(ctx.kind).filter { it.has("stream") }
        if (addons.isEmpty()) throw IllegalStateException("Nenhum addon de fontes ativo.")
        val wanted = if (ctx.kind == Kind.ANIME && ctx.episode != null) setOfNotNull(ctx.lookup.episode, ctx.lookup.absolute, ctx.lookup.seasonEpisode) else emptySet()
        report("Procurando fontes de ${ctx.label}…")
        val ordered = addons.sortedBy { if (it.url == preferAddon) 0 else 1 }
        var lastError: String? = null
        // primeiro só o addon de antes (responde rápido, ainda mais com a busca de antemão); se não servir, todos
        for (group in listOf(ordered.take(1), ordered.drop(1))) {
            if (group.isEmpty()) continue
            val sources = coroutineScope { group.map { a -> async(Dispatchers.IO) { runCatching { Addons.streamsFor(a, ctx.lookup) }.getOrNull() } }.awaitAll() }
                .filterNotNull().flatMap { it.sources }
            val tb = if (TorBox.on) runCatching { TorBox.cached(sources.mapNotNull { if (it.torrent) it.hash else null }) }.getOrDefault(emptySet()) else emptySet()
            fun instant(s: Source) = s.torrent && s.hash in tb
            val marks = SourceMatch.marks(ctx.video)
            val expect = ctx.expect
            // fora da thread da tela: são centenas de nomes para conferir, com o vídeo tocando
            val best = withContext(Dispatchers.Default) {
                sources.filter { (it.kind == "HTTP" || instant(it) || (settings.torrents && it.torrent)) && !Streams.notThisEpisode(it, wanted, ctx.lookup.titles)
                        && SourceMatch.verdict(it, expect, marks).verdict != SourceMatch.Verdict.BAD }
                    .sortedWith(compareByDescending<Source> { Streams.score(it, instant(it), preferDub, ctx.kind == Kind.ANIME) }.thenByDescending { it.sizeBytes ?: 0L })
                    .take(3)
            }
            for (s in best) {
                try { return open(ctx, s, instant(s), SourceMatch.references(s, sources, expect, marks), report) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { lastError = e.message }
            }
        }
        throw IllegalStateException(lastError ?: "Nenhuma fonte de ${ctx.label} abriu.")
    }

    /** Abre uma fonte e devolve os dados para o player. */
    suspend fun open(ctx: WatchCtx, s: Source, instant: Boolean, refs: List<com.streamhub.anime.SourceVerify.Ref>, report: (String) -> Unit): JSONObject {
        val args = kotlinx.coroutines.CompletableDeferred<JSONObject>()
        val starter = Starter(ctx) { _, a -> args.complete(a) }
        report("Abrindo ${ctx.label} · ${s.addon}…")
        starter.start(s, instant, refs = refs)
        try {
            while (!args.isCompleted) {
                val p = starter.phase
                if (p?.step == "error") throw IllegalStateException(p.error ?: "a fonte não abriu")
                p?.let { report(stepText(it, ctx)) }
                delay(300)
            }
            return args.await()
        } finally {
            if (!args.isCompleted) starter.cancel()
        }
    }

    class Options(val sources: List<Source>, private val ready: Set<String>) {
        fun instant(s: Source) = s.torrent && s.hash in ready
    }

    /** Todas as fontes que servem para o vídeo, a melhor primeiro. Um addon lento (mais de 10 s) fica de fora. */
    suspend fun options(ctx: WatchCtx): Options {
        val settings = Store.settings
        val wanted = if (ctx.kind == Kind.ANIME && ctx.episode != null) setOfNotNull(ctx.lookup.episode, ctx.lookup.absolute, ctx.lookup.seasonEpisode) else emptySet()
        val all = coroutineScope {
            Addons.active(ctx.kind).filter { it.has("stream") }.map { a -> async(Dispatchers.IO) { within(10_000, null) { Addons.streamsFor(a, ctx.lookup) } } }.awaitAll()
        }.filterNotNull().flatMap { it.sources }
        val ready = if (TorBox.on) runCatching { TorBox.cached(all.mapNotNull { if (it.torrent) it.hash else null }) }.getOrDefault(emptySet()) else emptySet()
        fun instant(s: Source) = s.torrent && s.hash in ready
        val marks = SourceMatch.marks(ctx.video)
        val expect = ctx.expect
        return withContext(Dispatchers.Default) {   // fora da thread da tela: o vídeo continua tocando
            Options(all.filter { (it.kind == "HTTP" || instant(it) || (settings.torrents && it.torrent)) && !Streams.notThisEpisode(it, wanted, ctx.lookup.titles)
                    && SourceMatch.verdict(it, expect, marks).verdict != SourceMatch.Verdict.BAD }
                .distinctBy { it.key }
                .sortedWith(compareByDescending<Source> { Streams.score(it, instant(it), settings.dub(ctx.kind), ctx.kind == Kind.ANIME) }.thenByDescending { it.sizeBytes ?: 0L })
                .take(60), ready)
        }
    }

    /** Próximo episódio com o dublado sincronizado: a melhor fonte sem dublagem (o mesmo addon antes) com uma dublada. */
    private suspend fun synced(ctx: WatchCtx, preferAddon: String?, report: (String) -> Unit): JSONObject {
        report("Procurando fontes de ${ctx.label}…")
        val addons = Addons.active(ctx.kind).filter { it.has("stream") }
        val all = coroutineScope { addons.map { a -> async(Dispatchers.IO) { runCatching { Addons.streamsFor(a, ctx.lookup) }.getOrNull() } }.awaitAll() }
            .filterNotNull().flatMap { it.sources }
        val wanted = if (ctx.kind == Kind.ANIME && ctx.episode != null) setOfNotNull(ctx.lookup.episode, ctx.lookup.absolute, ctx.lookup.seasonEpisode) else emptySet()
        val mine = all.filter { !Streams.notThisEpisode(it, wanted, ctx.lookup.titles) }
        val dubs = DubAnalyzer.candidates(mine)
        if (dubs.isEmpty()) throw IllegalStateException("nenhuma fonte dublada com link direto")
        val tb = if (TorBox.on) runCatching { TorBox.cached(mine.mapNotNull { if (it.torrent) it.hash else null }) }.getOrDefault(emptySet()) else emptySet()
        val s = mine.filter { DubAnalyzer.syncable(it, it.torrent && it.hash in tb) }
            .sortedWith(compareBy<Source> { if (it.addonUrl == preferAddon) 0 else 1 }
                .thenByDescending { Streams.score(it, it.torrent && it.hash in tb, false, ctx.kind == Kind.ANIME) })
            .firstOrNull() ?: throw IllegalStateException("nenhuma fonte boa sem dublagem")
        val args = kotlinx.coroutines.CompletableDeferred<JSONObject>()
        val starter = Starter(ctx) { _, a -> args.complete(a) }
        starter.start(s, s.torrent && s.hash in tb, dubs = dubs)
        try {
            while (!args.isCompleted) {
                val p = starter.phase
                if (p?.step == "error") throw IllegalStateException(p.error)
                p?.let { report(stepText(it, ctx)) }
                delay(300)
            }
            return args.await()
        } finally {
            if (!args.isCompleted) starter.cancel()
        }
    }

    private fun stepText(p: Phase, ctx: WatchCtx) = when (p.step) {
        "dubsync" -> "Sincronizando a dublagem de ${ctx.label} · ${p.name ?: ""}"
        "link" -> "Pedindo o link ao TorBox · ${ctx.label}…"
        "connecting" -> "Procurando quem compartilha · ${p.peers} conexões…"
        "buffering" -> "Carregando o começo · ${(p.buffer * 100).toInt()}%…"
        "subtitles" -> "Procurando legenda em português…"
        else -> "Abrindo ${ctx.label}…"
    }
}
