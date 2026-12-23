package com.streamhub.hub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*

/** Uma aba da faixa do topo: um addon (com o estado da consulta) ou um filtro do StreamHub. */
@Immutable
internal class SourceTab(val key: String, val label: String, val selected: Boolean, val state: State = State.READY, val choose: () -> Unit) {
    enum class State { LOADING, READY, FAILED }
}

/** O que a lista mostra em cada fonte. */
@Immutable
internal class SourceLine(val source: Source, val instant: Boolean, val check: SourceMatch.Check?, val sync: Boolean)

/**
 * Tela de fontes em painel: o título sobre a arte à esquerda e, à direita, um painel translúcido com os
 * addons em abas e um cartão por fonte. Na lista, ←/→ trocam de addon sem precisar subir até as abas.
 */
@Composable
internal fun SourcesPanel(
    ctx: WatchCtx, lines: List<SourceLine>, addonTabs: List<SourceTab>, filterTabs: List<SourceTab>, logos: Map<String, String?>,
    empty: String, notice: String?, busy: Boolean, refresh: () -> Unit, step: (Int) -> Unit,
    mark: ((Source) -> Unit)?, play: (Source) -> Unit,
) {
    Box(Modifier.fillMaxSize().background(C.base)) {
        Img(ctx.item.backdrop ?: ctx.thumb, 960.dp, 540.dp, Modifier.fillMaxSize().alpha(if (C.light) .38f else .55f), fade = true)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
            0f to C.base, .16f to C.base.copy(.84f), .34f to C.base.copy(if (C.light) .6f else .38f),
            .52f to C.base.copy(.18f), .72f to C.base.copy(.4f), 1f to C.base)))
        Row(Modifier.fillMaxSize()) {
            Heading(ctx, Modifier.weight(.4f).fillMaxHeight())
            Column(Modifier.weight(.6f).fillMaxHeight().padding(top = 32.dp, end = 32.dp, bottom = 32.dp)
                .arrive(ctx.video).clip(RoundedCornerShape(24.dp)).background(C.surface.copy(if (C.light) .84f else .66f)).padding(16.dp)) {
                Body(ctx, lines, addonTabs, filterTabs, logos, empty, notice, busy, refresh, step, mark, play)
            }
        }
    }
}

@Composable
private fun Heading(ctx: WatchCtx, modifier: Modifier) {
    val item = ctx.item
    val logo = if (C.light) null else rememberLogo(item)
    Box(modifier.padding(start = 40.dp, end = 28.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (logo != null) Img(logo, 290.dp, 120.dp, Modifier.size(290.dp, 120.dp), crop = false)
            else Text(item.title, style = MaterialTheme.typography.displaySmall, color = C.fg, textAlign = TextAlign.Center,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (ctx.episode != null) {
                // "T1 · E3 · Nome": o número em cima e o nome embaixo
                val parts = ctx.label.split(" · ")
                val numbers = parts.takeWhile { it.length <= 6 && it.any(Char::isDigit) }
                val name = parts.drop(numbers.size).joinToString(" · ")
                if (numbers.isNotEmpty()) Text(numbers.joinToString(" "), color = C.muted, fontSize = 20.sp, textAlign = TextAlign.Center)
                if (name.isNotBlank()) Text(name, style = MaterialTheme.typography.titleMedium, color = C.fg, textAlign = TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            } else {
                val info = (item.genres.take(3) + listOfNotNull(item.year)).joinToString(" • ")
                if (info.isNotEmpty()) Text(info, style = MaterialTheme.typography.titleSmall, color = C.muted, textAlign = TextAlign.Center)
            }
            ctx.runtimeMin?.takeIf { it > 0 }?.let {
                Text(if (it >= 60) "${it / 60}h ${it % 60}min" else "$it min", style = MaterialTheme.typography.bodyMedium, color = C.muted)
            }
        }
    }
}

@Composable
private fun ColumnScope.Body(
    ctx: WatchCtx, lines: List<SourceLine>, addonTabs: List<SourceTab>, filterTabs: List<SourceTab>, logos: Map<String, String?>,
    empty: String, notice: String?, busy: Boolean, refresh: () -> Unit, step: (Int) -> Unit,
    mark: ((Source) -> Unit)?, play: (Source) -> Unit,
) {
    val entry = LocalEntry.current
    val list = entry.list("sources")
    val strip = rememberLazyListState()
    val firstCard = remember { FocusRequester() }
    val tabFocus = remember { FocusRequester() }
    val current = addonTabs.indexOfFirst { it.selected }.coerceAtLeast(0)
    // O foco acompanha a melhor fonte enquanto os addons respondem, até a pessoa usar o controle.
    var follow by remember { mutableStateOf(!entry.restore && entry.focus == null) }
    val top = lines.firstOrNull()?.source?.key
    LaunchedEffect(top, current, follow) {
        if (!follow) return@LaunchedEffect
        if (top == null) {
            // ainda vazio: o foco espera na aba, sem se perder com a troca de addon
            withFrameNanos { }
            runCatching { tabFocus.requestFocus() }
            return@LaunchedEffect
        }
        list.scrollToItem(0)
        repeat(4) {
            withFrameNanos { }
            if (runCatching { firstCard.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }
    // a aba do addon atual sempre à vista (a primeira posição é o botão de consultar de novo)
    LaunchedEffect(current) { strip.animateScrollToItem(if (current == 0) 0 else current + 1) }

    ctx.resumeAt()?.let {
        Text("Continuar de $it", Modifier.padding(bottom = 8.dp).clip(CircleShape).background(C.surface2).padding(horizontal = 14.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium, color = C.fg)
    }
    LazyRow(state = strip, modifier = Modifier.fillMaxWidth().focusGroup().onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown) follow = false
        false
    }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        item(key = "refresh") {
            Tab(SourceTab("refresh", if (busy) "Consultando…" else "↻ Atualizar", false) { if (!busy) { follow = true; refresh() } }, Modifier)
        }
        itemsIndexed(addonTabs, key = { _, t -> t.key }) { i, t -> Tab(t, if (i == current) Modifier.focusRequester(tabFocus) else Modifier) }
        itemsIndexed(filterTabs, key = { _, t -> t.key }) { _, t -> Tab(t, Modifier) }
    }
    if (notice != null) Text(notice, Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp), style = MaterialTheme.typography.bodySmall,
        color = C.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Box(Modifier.weight(1f).fillMaxWidth()) {
        if (lines.isEmpty()) Message(empty)
        else ProvidePivot(56.dp) {
            LazyColumn(state = list, modifier = Modifier.fillMaxSize().onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown) follow = false
                false
            }.onKeyEvent {
                if (it.type != KeyEventType.KeyDown || (it.key != Key.DirectionLeft && it.key != Key.DirectionRight)) return@onKeyEvent false
                // segurar a seta não atravessa todos os addons de uma vez
                if (it.nativeKeyEvent.repeatCount == 0) {
                    val side = if (it.key == Key.DirectionLeft) -1 else 1
                    if (current + side in addonTabs.indices) { follow = true; step(side) }
                }
                true
            }, contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(lines, key = { _, l -> l.source.key }, contentType = { _, _ -> "source" }) { i, line ->
                    SourceCard(line, logos[line.source.addonUrl], ctx.episode != null, if (i == 0) Modifier.focusRequester(firstCard).onKeyEvent {
                        // da primeira fonte, ↑ vai para a aba escolhida, e não para a que estiver logo acima
                        it.type == KeyEventType.KeyDown && it.key == Key.DirectionUp && runCatching { tabFocus.requestFocus() }.isSuccess
                    } else Modifier, i == 0, mark?.let { m -> { m(line.source) } }) { play(line.source) }
                }
            }
        }
    }
}

private fun WatchCtx.resumeAt(): String? = Store.position(item.ref, epKey).takeIf { it > 5 }?.let { Fmt.time(it) }

@Composable
private fun Tab(tab: SourceTab, modifier: Modifier) {
    val failed = tab.state == SourceTab.State.FAILED
    Surface(onClick = tab.choose, modifier = modifier.height(34.dp).focusMemory("tab:" + tab.key), shape = ClickableSurfaceDefaults.shape(CircleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, C.fg), shape = CircleShape)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (tab.selected) MaterialTheme.colorScheme.primary else C.surface2.copy(.8f),
            contentColor = if (tab.selected) MaterialTheme.colorScheme.onPrimary else if (failed) C.warn else C.fg,
            focusedContainerColor = if (tab.selected) MaterialTheme.colorScheme.primary else C.surface2,
            focusedContentColor = if (tab.selected) MaterialTheme.colorScheme.onPrimary else if (failed) C.warn else C.fg)) {
        Box(Modifier.fillMaxHeight().padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            Text(tab.label + when (tab.state) { SourceTab.State.LOADING -> " …"; SourceTab.State.FAILED -> " ⚠"; else -> "" },
                style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

@Composable
private fun SourceCard(line: SourceLine, logo: String?, episode: Boolean, modifier: Modifier, first: Boolean, onLongClick: (() -> Unit)?, onClick: () -> Unit) {
    val s = line.source
    val bad = line.check?.verdict == SourceMatch.Verdict.BAD
    val shape = RoundedCornerShape(12.dp)
    Surface(onClick = onClick, onLongClick = onLongClick, modifier = modifier.fillMaxWidth().focusMemory("src:" + s.key, first),
        shape = ClickableSurfaceDefaults.shape(shape), scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, C.fg), shape = shape)),
        colors = ClickableSurfaceDefaults.colors(containerColor = C.surface2.copy(.62f), contentColor = C.fg,
            focusedContainerColor = C.surface2, focusedContentColor = C.fg)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(s.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                // pacote com vários episódios: primeiro o arquivo que vai tocar
                Streams.packFile(s)?.let { Text("▶ $it", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                val text = remember(s.key, s.description) { s.description.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n") }
                if (text.isNotEmpty() && text != s.name) Text(text, style = MaterialTheme.typography.bodySmall, color = C.muted, maxLines = 5, overflow = TextOverflow.Ellipsis)
                if (bad) Text("⚠ Parece outro vídeo: ${line.check?.reason ?: ""}", style = MaterialTheme.typography.bodySmall, color = C.bad,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Badges(line, episode)
            }
            Column(Modifier.widthIn(max = 104.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (logo != null) Img(logo, 32.dp, 32.dp, Modifier.size(32.dp).clip(RoundedCornerShape(6.dp)), crop = false)
                Text(s.addon, fontSize = 11.sp, color = C.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Badges(line: SourceLine, episode: Boolean) {
    val s = line.source
    val good = C.good.copy(.25f)
    val low = C.warn.copy(.3f)
    FlowRow(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Fmt.size(s.sizeBytes).takeIf { it.isNotEmpty() }?.let { Pill(it, bg = C.base.copy(.55f)) }
        if (s.resolution > 0) Pill(s.resLabel, bg = C.base.copy(.55f))
        s.hdr?.let { Pill(it, bg = C.base.copy(.55f)) }
        if (line.sync) Pill("🎙 + áudio dublado", bg = good)
        if (s.dub) Pill("Dublado", bg = good) else if (s.ptbr) Pill("Legenda PT", bg = good)
        if (s.noPtbr) Pill("Sem PT-BR", bg = low)
        if (line.instant) Pill("⚡ TorBox", bg = good)
        else if (s.torrent) Pill((if (episode) "Baixa o episódio" else "Baixa o filme") + (s.seeders?.let { " · $it seeds" } ?: ""),
            bg = if ((s.seeders ?: 99) < 5) low else C.base.copy(.55f))
        if (line.check?.verdict == SourceMatch.Verdict.OK) Pill("✓ Confere", bg = good)
    }
}
