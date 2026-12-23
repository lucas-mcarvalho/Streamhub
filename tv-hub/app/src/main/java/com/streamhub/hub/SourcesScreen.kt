package com.streamhub.hub

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Button
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.FilterChip
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay

private enum class Filter(val label: String) {
    ALL("Todas"), DUB("Dublado"), SYNC("🎙 Dublado sincronizado"), PT("Português"), TB("⚡ TorBox"),
    K4("4K"), FHD("Full HD"), HD("HD 720p"), SD("SD"), HDR("HDR / Dolby Vision"), DIRECT("Assiste direto"), TORRENT("Baixa o arquivo"),
}

/** Link direto ou TorBox: toca na hora. Torrent comum: o aparelho baixa o arquivo enquanto toca. */
private fun direct(s: Source, instant: Boolean) = !s.torrent || instant

private fun Filter.matches(s: Source, instant: Boolean): Boolean = when (this) {
    Filter.ALL -> true; Filter.DUB -> s.dub; Filter.SYNC -> DubAnalyzer.syncable(s, instant); Filter.PT -> s.ptbr; Filter.TB -> instant
    Filter.K4 -> s.resolution >= 2160; Filter.FHD -> s.resolution in 1080..2159; Filter.HD -> s.resolution in 720..1079
    Filter.SD -> s.resolution in 1..719; Filter.HDR -> s.hdr != null
    Filter.DIRECT -> direct(s, instant); Filter.TORRENT -> !direct(s, instant)
}

internal fun hasSavedSource(ref: String, episode: Int) =
    Store.settings.reuseSource && Store.lastSource(ref, episode) != null

internal fun watch(ctx: WatchCtx) {
    Nav.push(Screen.Sources(ctx, resumeLast = hasSavedSource(ctx.item.ref, ctx.epKey)))
}

@Composable
internal fun ChangeSource(context: () -> WatchCtx?) {
    OutlinedButton(
        onClick = { context()?.let { Nav.push(Screen.Sources(it)) } },
        modifier = Modifier.padding(start = if (panelEnabled) 32.dp else 48.dp, bottom = 18.dp).focusMemory("changeSource")
    ) { Text("Escolher outra fonte") }
}

@Composable
fun SourcesScreen(ctx: WatchCtx, autoAddon: String?, resumeLast: Boolean = false) {
    val results = remember { mutableStateMapOf<String, Addons.Result>() }
    val addons = remember { Addons.active(ctx.kind).filter { it.has("stream") } }
    var tb by remember { mutableStateOf<Set<String>>(emptySet()) }
    var tbChecked by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(Filter.ALL) }
    var addon by remember { mutableStateOf<String?>(null) }   // aba escolhida no Painel (null = todas)
    var round by remember { mutableStateOf(0) }
    val starter = remember { Starter(ctx) }
    val settings = Store.settings
    val preferDub = settings.dub(ctx.kind)

    LaunchedEffect(round) {
        results.clear()
        // o que já foi buscado de antemão (ao abrir o título) chega na hora: as respostas ficam no cache por 10 min
        addons.map { a -> async { results[a.url] = Addons.streamsFor(a, ctx.lookup) } }.awaitAll()
    }
    val all = results.values.flatMap { it.sources }
    // com o TorBox, pergunta quais torrents já estão prontos lá conforme cada addon responde
    val hashes = if (TorBox.on) all.mapNotNull { if (it.torrent) it.hash else null }.toSortedSet().joinToString(",") else ""
    LaunchedEffect(hashes) {
        if (hashes.isEmpty()) { tb = emptySet(); tbChecked = ""; return@LaunchedEffect }
        delay(300)
        runCatching { TorBox.cached(hashes.split(",")) }.onSuccess { tb = it }
        tbChecked = hashes
    }
    fun instant(s: Source) = s.torrent && s.hash in tb
    // conferência do nome das fontes e as marcadas (erradas ou conferidas pelo áudio): a errada vai para o fim com o aviso
    var marks by remember { mutableStateOf(SourceMatch.marks(ctx.video)) }
    val expect = remember { ctx.expect }
    val checks = remember(all, marks) { all.associate { it.key to SourceMatch.verdict(it, expect, marks) } }
    fun bad(s: Source) = checks[s.key]?.verdict == SourceMatch.Verdict.BAD
    // anime: sem as fontes que são claramente de outro episódio (ou de um especial "1100.5")
    val wanted = remember { if (ctx.kind == Kind.ANIME && ctx.episode != null) setOfNotNull(ctx.lookup.episode, ctx.lookup.absolute, ctx.lookup.seasonEpisode) else emptySet() }
    val playable = all.filter { (it.kind == "HTTP" || instant(it) || (settings.torrents && it.torrent)) && !Streams.notThisEpisode(it, wanted, ctx.lookup.titles) }
    val shown = playable.filter {
        (addon == null || it.addonUrl == addon) && filter.matches(it, instant(it))
    }.sortedWith(compareByDescending<Source> { Streams.score(it, instant(it), preferDub, ctx.kind == Kind.ANIME) - if (bad(it)) 1000 else 0 }.thenByDescending { it.sizeBytes ?: 0L })
    // dublado sincronizado: a imagem de uma fonte boa sem dublagem com o áudio de uma dublada (link direto)
    val dubs = DubAnalyzer.candidates(playable.filter { !bad(it) })
    val pending = addons.filter { it.url !in results }
    val errors = results.values.filter { it.error != null }

    // Espera só pelos addons da última escolha. Cancelar esta tentativa não cancela a lista.
    val saved = remember { if (resumeLast) Store.lastSource(ctx.item.ref, ctx.epKey) else null }
    var restoring by remember { mutableStateOf(saved != null) }
    var unavailable by remember { mutableStateOf(false) }
    if (restoring && saved != null) {
        val waiting = pending.any { LastSource.needs(saved, it.url) } ||
            (saved.startsWith("box:") && hashes != tbChecked)
        LaunchedEffect(waiting) {
            if (waiting) return@LaunchedEffect
            val match = LastSource.resolve(saved, playable.filter { !bad(it) }, ::instant)
            restoring = false
            val audio = match?.audio
            if (match == null || (match.video.torrent && !match.torBox && !settings.torrents) ||
                (audio != null && (!DubAnalyzer.syncable(match.video, match.torBox) ||
                    DubAnalyzer.candidates(listOf(audio)).isEmpty()))) {
                unavailable = true
                return@LaunchedEffect
            }
            starter.start(match.video, instant = match.torBox, dubs = listOfNotNull(audio),
                refs = SourceMatch.references(match.video, playable, expect, marks))
        }
        if (waiting) {
            TvDialog("Procurando a última fonte…", onClose = { restoring = false }) {
                val focus = firstFocus()
                Text(ctx.item.title + " · " + ctx.label, color = C.muted, maxLines = 2)
                Button(onClick = { restoring = false }, modifier = Modifier.padding(top = 12.dp).focusRequester(focus)) {
                    Text("Escolher outra fonte")
                }
            }
        }
        return
    }

    // próximo episódio automático: assim que o addon da vez responder, toca a melhor fonte dele
    var autoDone by remember { mutableStateOf(autoAddon == null) }
    LaunchedEffect(results[autoAddon ?: ""], tb) {
        if (autoDone) return@LaunchedEffect
        val r = results[autoAddon] ?: return@LaunchedEffect
        if (TorBox.on && r.sources.any { it.torrent }) delay(1200)   // dá tempo de saber o que está no TorBox
        autoDone = true
        r.sources.filter { (it.kind == "HTTP" || instant(it) || (settings.torrents && it.torrent)) && !bad(it) }
            .maxByOrNull { Streams.score(it, instant(it), preferDub, ctx.kind == Kind.ANIME) }
            ?.let { starter.start(it, instant(it), refs = SourceMatch.references(it, playable, expect, marks)) }
    }

    BackHandler(starter.phase != null) { starter.cancel() }

    val markWrong: ((Source) -> Unit)? = if (expect == null) null else ({ s ->
        val id = SourceMatch.ident(s)
        SourceMatch.mark(ctx.video, id, if (marks[id] == "bad") null else "bad")
        marks = SourceMatch.marks(ctx.video)
    })
    fun play(s: Source) = starter.start(s, instant(s), dubs = if (filter == Filter.SYNC) dubs else emptyList(),
        refs = SourceMatch.references(s, playable, expect, marks))

    if (SourcesLayout.from(settings.sources) == SourcesLayout.PANEL) {
        val tabs = listOf<String?>(null) + addons.map { it.url }
        val addonTabs = listOf(SourceTab("all", "Todas", addon == null) { addon = null }) + addons.map { a ->
            val r = results[a.url]
            SourceTab(a.url, a.name, addon == a.url, when {
                r == null -> SourceTab.State.LOADING
                r.error != null -> SourceTab.State.FAILED
                else -> SourceTab.State.READY
            }) { addon = a.url }
        }
        // os filtros do StreamHub vêm depois dos addons e só quando há fonte assim; OK de novo desliga
        val filterTabs = listOf(Filter.DUB, Filter.SYNC, Filter.TB, Filter.K4, Filter.FHD, Filter.HDR).filter { f ->
            filter == f || (if (f == Filter.SYNC) dubs.isNotEmpty() else true) && playable.any { f.matches(it, instant(it)) }
        }.map { f -> SourceTab("filter:${f.name}", f.label, filter == f) { filter = if (filter == f) Filter.ALL else f } }
        val waiting = if (addon == null) pending.isNotEmpty() else addon !in results
        SourcesPanel(
            ctx, shown.map { SourceLine(it, instant(it), checks[it.key], filter == Filter.SYNC) }, addonTabs, filterTabs,
            logos = remember { addons.associate { it.url to it.manifest.str("logo") } },
            empty = when {
                addons.isEmpty() -> "Nenhum addon de fontes ativo: veja Ajustes → Addons"
                waiting -> "Procurando fontes…"
                results[addon ?: ""]?.error != null -> "Este addon está fora do ar agora."
                filter != Filter.ALL -> "Nenhuma fonte com esse filtro."
                addon != null -> "Este addon não encontrou fontes."
                else -> "Os addons não encontraram fontes para ${if (ctx.episode != null) "este episódio" else "este título"}."
            },
            notice = when {
                unavailable -> "A opção anterior não está disponível. Escolha outra fonte."
                filter == Filter.SYNC -> "A imagem da fonte escolhida com o áudio dublado de ${dubs.firstOrNull()?.addon ?: "uma fonte dublada"}."
                else -> null
            },
            busy = pending.isNotEmpty(), refresh = { round++ }, step = { addon = neighborTab(tabs, addon, it) },
            mark = markWrong, play = ::play,
        )
        starter.phase?.let { p -> StartDialog(p, starter, ctx) }
        return
    }

    Box(Modifier.fillMaxSize().background(C.base)) {
        if (cinemaEnabled) CinemaBackdrop(ctx.item.backdrop ?: ctx.thumb) else Backdrop(ctx.item.backdrop ?: ctx.thumb)
        Row(Modifier.fillMaxSize().padding(top = 36.dp)) {
            // informações e filtros
            Column(Modifier.width(300.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 48.dp, end = 16.dp)) {
                Text(ctx.item.title, style = MaterialTheme.typography.headlineSmall, color = C.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(ctx.label, style = MaterialTheme.typography.bodyMedium, color = C.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (unavailable) Text("A opção anterior não está disponível. Escolha outra fonte.",
                    Modifier.padding(top = 10.dp), color = C.warn, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(18.dp))
                for (f in Filter.entries) {
                    if (f == Filter.TB && tb.isEmpty()) continue
                    if (f == Filter.SYNC && dubs.isEmpty() && filter != f) continue
                    val n = playable.count { f.matches(it, instant(it)) }
                    // resolução, HDR e entrega só aparecem quando há fonte assim (o filtro escolhido fica sempre)
                    if (f.ordinal >= Filter.K4.ordinal && n == 0 && filter != f) continue
                    if (f == Filter.TORRENT && !settings.torrents) continue
                    FilterChip(selected = filter == f, onClick = { filter = f }, modifier = Modifier.padding(bottom = 8.dp).focusMemory("filter:${f.name}")) {
                        Text("${f.label} ($n)")
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (pending.isNotEmpty()) Text("Consultando: ${pending.joinToString(", ") { it.name }}", style = MaterialTheme.typography.bodySmall, color = C.muted, maxLines = 4)
                if (errors.isNotEmpty()) Text("Fora do ar agora: ${errors.joinToString(", ") { it.addon.name }}", style = MaterialTheme.typography.bodySmall, color = C.warn, maxLines = 3)
                if (filter == Filter.SYNC) Text("A imagem da fonte escolhida com o áudio dublado de ${dubs.firstOrNull()?.addon ?: "uma fonte dublada"}, com sincronização na TV.",
                    style = MaterialTheme.typography.bodySmall, color = C.muted, modifier = Modifier.padding(bottom = 8.dp))
                if (preferDub) Text(if (ctx.kind == Kind.ANIME) "Animes: dublado primeiro (Ajustes)" else "Dublado primeiro (Ajustes)", style = MaterialTheme.typography.bodySmall, color = C.muted)
                if (expect != null) Text("Fonte de outro filme ou episódio? Segure OK nela para marcar como errada.", style = MaterialTheme.typography.bodySmall,
                    color = C.muted, modifier = Modifier.padding(top = 6.dp))
                if (pending.isEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onClick = { round++ }, modifier = Modifier.focusMemory("again")) { Text("Consultar de novo") }
                }
            }
            // a lista
            Box(Modifier.weight(1f).fillMaxHeight()) {
                when {
                    addons.isEmpty() -> Message("Nenhum addon de fontes ativo: veja Ajustes → Addons")
                    shown.isEmpty() && pending.isNotEmpty() -> Message("Procurando fontes…")
                    shown.isEmpty() -> Message(if (playable.isEmpty()) "Os addons não encontraram fontes para ${if (ctx.episode != null) "este episódio" else "este título"}." else "Nenhuma fonte com esse filtro.")
                    else -> ProvidePivot(60.dp) {
                        LazyColumn(
                            state = LocalEntry.current.list("sources"),
                            contentPadding = PaddingValues(start = 8.dp, end = 48.dp, top = 8.dp, bottom = 48.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(shown, key = { it.key }, contentType = { "source" }) { s ->
                                val sync = filter == Filter.SYNC
                                SourceRow(s, instant(s), wantEpisode = ctx.episode != null, first = s.key == shown.first().key, sync = sync, check = checks[s.key],
                                    onLongClick = markWrong?.let { m -> { m(s) } }) { play(s) }
                            }
                        }
                    }
                }
            }
        }
        starter.phase?.let { p -> StartDialog(p, starter, ctx) }
    }
}

@Composable
private fun SourceRow(s: Source, instant: Boolean, wantEpisode: Boolean, first: Boolean, sync: Boolean = false, check: SourceMatch.Check? = null,
                      onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val bad = check?.verdict == SourceMatch.Verdict.BAD
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = Modifier.fillMaxWidth().focusMemory("src:" + s.key, first),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        colors = ClickableSurfaceDefaults.colors(containerColor = if (bad) C.bad.copy(alpha = 0.12f) else C.surface, focusedContainerColor = C.surface2,
            contentColor = if (bad) C.fg.copy(alpha = 0.75f) else C.fg, focusedContentColor = C.fg),
        border = ClickableSurfaceDefaults.border(focusedBorder = androidx.tv.material3.Border(androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary), shape = RoundedCornerShape(12.dp))),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(64.dp).clip(RoundedCornerShape(8.dp)).background(C.surface2).padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(s.resLabel, fontSize = 18.sp, color = C.fg, style = MaterialTheme.typography.titleMedium)
                s.hdr?.let { Text(if (it == "Dolby Vision") "DV" else "HDR", fontSize = 10.sp, color = if (C.light) Color(0xFF792086) else Color(0xFFE879F9)) }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                val lines = s.description.lines().filter { it.isNotBlank() }
                // pacote com vários episódios: em destaque o arquivo que vai tocar; o nome do pacote embaixo
                val file = Streams.packFile(s)
                if (file != null) {
                    Text(file, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Pacote: " + lines.first(), style = MaterialTheme.typography.bodySmall, color = C.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    Text(lines.take(2).joinToString(" · ").ifBlank { s.name }, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (bad) Text("⚠ Parece outro vídeo: ${check?.reason ?: ""}", style = MaterialTheme.typography.bodySmall, color = C.bad, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill(s.addon, bg = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
                    if (check?.verdict == SourceMatch.Verdict.OK) Pill("✓ Confere", bg = C.good.copy(alpha = 0.25f))
                    if (sync) Pill("🎙 + áudio dublado", bg = C.good.copy(alpha = 0.25f))
                    if (s.dub) Pill("Dublado", bg = C.good.copy(alpha = 0.25f)) else if (s.ptbr) Pill("Legenda PT", bg = C.good.copy(alpha = 0.25f))
                    if (s.noPtbr) Pill("Sem PT-BR", bg = C.warn.copy(alpha = 0.3f))
                    Pill(if (direct(s, instant)) "Assiste direto" else if (wantEpisode) "Baixa o episódio" else "Baixa o filme", bg = if (direct(s, instant)) C.good.copy(alpha = 0.25f) else C.surface2)
                    if (instant) Pill("⚡ TorBox", bg = C.good.copy(alpha = 0.25f))
                    else if (s.torrent) Pill("Torrent" + (s.seeders?.let { " · $it" } ?: ""), bg = if ((s.seeders ?: 99) < 5) C.warn.copy(alpha = 0.3f) else C.surface2)
                    Fmt.size(s.sizeBytes).takeIf { it.isNotEmpty() }?.let { Pill(it) }
                    s.codec?.let { Pill(it) }
                }
            }
        }
    }
}

/** Andamento ao começar: link do TorBox, torrent conectando/carregando, legenda; e os erros. */
@Composable
private fun StartDialog(p: Phase, starter: Starter, ctx: WatchCtx) {
    val focus = remember { FocusRequester() }
    Dialog(onDismissRequest = { starter.cancel() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.width(520.dp).clip(RoundedCornerShape(16.dp)).background(C.surface).padding(28.dp)) {
            val title = when (p.step) {
                "link" -> "Pedindo o link ao TorBox…"
                "connecting" -> "Procurando quem compartilha…"
                "buffering" -> "Carregando o começo do vídeo…"
                "subtitles" -> "Procurando legenda em português…"
                "dubsync" -> "Sincronizando a dublagem…"
                else -> "Não deu para abrir"
            }
            Text(title, style = MaterialTheme.typography.headlineSmall, color = if (p.step == "error") C.bad else C.fg)
            Spacer(Modifier.height(10.dp))
            when (p.step) {
                "error" -> Text(p.error ?: "", style = MaterialTheme.typography.bodyMedium, color = C.fg)
                "connecting", "buffering" -> {
                    Text("${p.peers} conexões · ${Fmt.rate(p.rate)}", style = MaterialTheme.typography.bodyMedium, color = C.muted)
                    if (p.step == "buffering") {
                        Spacer(Modifier.height(10.dp))
                        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(C.surface2)) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(p.buffer.coerceIn(0.04f, 1f)).background(MaterialTheme.colorScheme.primary))
                        }
                    }
                    p.name?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = C.muted, maxLines = 1, modifier = Modifier.padding(top = 8.dp)) }
                    Text(if (p.step == "connecting") "Com poucos participantes isso pode levar até um minuto." else "O vídeo baixa enquanto você assiste; ao fechar o player, o arquivo é apagado.",
                        style = MaterialTheme.typography.bodySmall, color = C.muted, modifier = Modifier.padding(top = 8.dp))
                }
                "dubsync" -> {
                    Text(p.name ?: "", style = MaterialTheme.typography.bodyMedium, color = C.fg, maxLines = 2)
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(C.surface2)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(p.buffer.coerceIn(0.03f, 1f)).background(MaterialTheme.colorScheme.primary))
                    }
                    Text("O vídeo abre dublado assim que o ponto da dublagem for achado; o resto do episódio é conferido enquanto você assiste.",
                        style = MaterialTheme.typography.bodySmall, color = C.muted, modifier = Modifier.padding(top = 8.dp))
                }
                else -> Text(ctx.label, style = MaterialTheme.typography.bodyMedium, color = C.muted)
            }
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (p.step == "buffering") Button(onClick = { starter.openNow() }, modifier = Modifier.focusRequester(focus)) { Text("Abrir já") }
                if (p.step == "error") {
                    // o TorBox falhou: o mesmo torrent ainda toca pela própria TV
                    if (starter.canRetryAsTorrent) Button(onClick = { starter.retryAsTorrent() }, modifier = Modifier.focusRequester(focus)) { Text("Tocar pela TV") }
                    // a sincronização falhou: a fonte ainda toca no áudio original
                    if (starter.canPlayOriginal) Button(onClick = { starter.playOriginal() }, modifier = Modifier.focusRequester(focus)) { Text("Assistir sem a dublagem") }
                    Button(onClick = { starter.clearError() }, modifier = if (starter.canRetryAsTorrent || starter.canPlayOriginal) Modifier else Modifier.focusRequester(focus)) { Text("Escolher outra fonte") }
                } else {
                    OutlinedButton(onClick = { starter.cancel() }, modifier = if (p.step == "buffering") Modifier else Modifier.focusRequester(focus)) { Text("Cancelar") }
                }
            }
        }
    }
    LaunchedEffect(p.step) { delay(50); runCatching { focus.requestFocus() } }
}
