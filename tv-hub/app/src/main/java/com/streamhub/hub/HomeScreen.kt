package com.streamhub.hub

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Largura do menu lateral fechado (só os ícones); aberto, ele passa por cima do conteúdo. */
val RAIL = 76.dp

private class MenuItem(val tab: Int, val icon: ImageVector, val label: String)

// índices das abas: 0 Início, 1 Filmes, 2 Séries, 3 Animes, 4 Buscar, 5 Minha lista, 6 Histórico, 7 Ajustes
private val NAV = listOf(
    MenuItem(4, Icons.Default.Search, "Buscar"),
    MenuItem(0, Icons.Default.Home, "Início"),
    MenuItem(1, Icons.Default.PlayArrow, "Filmes"),
    MenuItem(2, Icons.Default.List, "Séries"),
    MenuItem(3, Icons.Default.Star, "Animes"),
    MenuItem(5, Icons.Default.Favorite, "Minha lista"),
    MenuItem(6, Icons.Default.DateRange, "Histórico"),
    MenuItem(7, Icons.Default.Settings, "Ajustes"),
)

fun open(item: Item, resume: Boolean = false) =
    Nav.push(if (item.kind == Kind.ANIME) Screen.Anime(item, resume) else Screen.Title(item, resume))

@Composable
fun HomeScreen() {
    val e = LocalEntry.current
    val navFocus = remember { NAV.associate { it.tab to FocusRequester() } }
    var inContent by remember { mutableStateOf(false) }
    val activity = LocalContext.current as Activity

    // Voltar: do conteúdo para o menu (na aba atual); do menu para o Início; do Início, sai
    BackHandler {
        when {
            inContent -> runCatching { navFocus[e.tab]?.requestFocus() }
            e.tab != 0 -> { e.tab = 0; runCatching { navFocus[0]?.requestFocus() } }
            else -> activity.finish()
        }
    }

    Box(Modifier.fillMaxSize().background(C.base)) {
        val catalogTab = e.tab <= 3
        if (catalogTab) {
            var shown by remember { mutableStateOf(e.hero) }
            // a arte só troca quando o foco para um instante (andar rápido pelos cartazes não carrega cada imagem)
            LaunchedEffect(e.hero) { delay(220); shown = e.hero }
            Backdrop(shown?.backdrop)
        }
        Box(Modifier.fillMaxSize().padding(start = RAIL).onFocusChanged { inContent = it.hasFocus }) {
            when (e.tab) {
                0, 1, 2, 3 -> CatalogTab(e.tab)
                4 -> Column { TabHeader("Buscar"); SearchTab() }
                5 -> Column { TabHeader("Minha lista"); MyListTab() }
                6 -> HistoryTab()
                else -> Column { TabHeader("Ajustes"); SettingsTab() }
            }
        }
        Sidebar(e.tab, navFocus) { e.tab = it }
    }
}

@Composable
private fun TabHeader(title: String) {
    Text(title, Modifier.padding(start = 48.dp, top = 32.dp, bottom = 4.dp), style = MaterialTheme.typography.headlineSmall, color = C.fg)
}

/**
 * Menu lateral: fechado, só os ícones; com o foco, abre por cima do conteúdo com os nomes. OK troca de aba (andar
 * pelo menu não troca, para não carregar cada aba no caminho).
 */
@Composable
private fun Sidebar(selected: Int, focus: Map<Int, FocusRequester>, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val width by animateDpAsState(if (open) 236.dp else RAIL, tween(160), label = "menu")
    Column(
        Modifier.fillMaxHeight().width(width)
            .background(
                if (open) Brush.horizontalGradient(0f to C.base, 0.75f to C.base.copy(alpha = 0.96f), 1f to C.base.copy(alpha = 0.8f))
                else Brush.horizontalGradient(0f to C.base.copy(alpha = 0.85f), 1f to Color.Transparent),
            )
            .onFocusChanged { open = it.hasFocus }
            .focusGroup()
            .padding(horizontal = 14.dp, vertical = 26.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.height(48.dp).padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                Text("S", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Black, fontSize = 18.sp)
            }
            if (open) {
                Spacer(Modifier.width(12.dp))
                Text("StreamHub", color = C.fg, fontWeight = FontWeight.Black, fontSize = 19.sp, maxLines = 1)
            }
        }
        Spacer(Modifier.weight(1f))
        for (n in NAV) {
            val on = n.tab == selected
            Surface(
                onClick = { onSelect(n.tab) },
                modifier = Modifier.fillMaxWidth().height(46.dp).focusRequester(focus.getValue(n.tab)).focusMemory("nav:${n.tab}"),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(23.dp)),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Color.Transparent, focusedContainerColor = C.fg,
                    contentColor = if (on) C.fg else C.muted, focusedContentColor = C.base,
                ),
            ) {
                Row(Modifier.fillMaxSize().padding(horizontal = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(n.icon, n.label, Modifier.size(22.dp))
                    if (open) {
                        Spacer(Modifier.width(14.dp))
                        Text(n.label, fontSize = 16.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                    }
                }
                // a aba atual: um traço na cor do app ao lado do ícone
                if (on && !open) Box(Modifier.align(Alignment.CenterStart).width(3.dp).height(18.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.primary))
            }
        }
        Spacer(Modifier.weight(1f))
        if (Updates.state is Updates.State.Available && open) Pill("Atualização disponível", bg = MaterialTheme.colorScheme.primary, fg = MaterialTheme.colorScheme.onPrimary)
    }
}

@Composable
private fun CatalogTab(tab: Int) {
    val e = LocalEntry.current
    val rows = when (tab) { 1 -> Rows.movies; 2 -> Rows.series; 3 -> Rows.animes; else -> Rows.home }
    // destaque inicial da aba: o primeiro título da primeira fileira (depois, o cartaz em foco)
    val firstItem = remember(tab) { RowCache.of(rows[0]) }.items.firstOrNull()
    LaunchedEffect(tab, firstItem) { if (firstItem != null) e.hero = firstItem }
    val cont = tab == 0 && Store.history.any { !(it.finished && it.epKey == 0) }
    Column(Modifier.fillMaxSize()) {
        HeroInfo(e.hero, Modifier.padding(top = 40.dp).height(232.dp))
        ProvidePivot(52.dp) {
            LazyColumn(state = e.list("tab:$tab"), contentPadding = PaddingValues(top = 4.dp, bottom = 200.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (tab == 0) {
                    item("continue") { ContinueRow() }
                    if (Store.myList.isNotEmpty()) item("mylist") {
                        ItemsRow("Minha lista", Store.myList.map { it.item }, "mylist")
                    }
                }
                items(rows.size, key = { rows[it].key }) { i ->
                    CatalogRow(rows[i], first = i == 0 && !cont, onFocus = { e.hero = it }) { open(it) }
                }
            }
        }
    }
}

/** Continuar assistindo: o episódio onde parou (ou o seguinte), direto para as fontes. Segurar OK tira da lista. */
@Composable
private fun ContinueRow() {
    val list = Store.history.filter { !(it.finished && it.epKey == 0) }.take(20)
    if (list.isEmpty()) return
    val e = LocalEntry.current
    Column {
        RowTitle("Continuar assistindo")
        ProvidePivot(48.dp) {
            LazyRow(state = e.list("continue"), contentPadding = PaddingValues(horizontal = 48.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(list, key = { it.item.ref }) { p ->
                    WideCard(
                        p.thumb ?: p.item.backdrop, p.item.title,
                        if (p.finished) "Próximo: depois de ${p.label}" else p.label + if (p.duration > 0) " · faltam ${Fmt.time(p.duration - p.position)}" else "",
                        "cont:${p.item.ref}", progress = if (p.finished) 0f else p.fraction, first = p === list.first(),
                        onFocus = { e.hero = p.item.copy(description = p.label) },
                        onLongClick = { Store.removeProgress(p.item.ref) },
                    ) { open(p.item, resume = true) }
                }
            }
        }
    }
}

@Composable
fun ItemsRow(title: String, items: List<Item>, key: String, onFocusItem: ((Item) -> Unit)? = null) {
    val e = LocalEntry.current
    Column {
        RowTitle(title)
        ProvidePivot(48.dp) {
            LazyRow(state = e.list("row:$key"), contentPadding = PaddingValues(horizontal = 48.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(items, key = { it.ref }, contentType = { "poster" }) { it ->
                    PosterCard(it, "$key/${it.ref}", onFocus = { (onFocusItem ?: { x -> e.hero = x })(it) }) { open(it) }
                }
            }
        }
    }
}

@Composable
private fun MyListTab() {
    val list = Store.myList
    if (list.isEmpty()) { Message("Sua lista está vazia. Abra um título e escolha \"Minha lista\"."); return }
    LazyVerticalGrid(
        GridCells.Adaptive(POSTER_W + 14.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 20.dp, bottom = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        items(list, key = { it.item.ref }) { s -> PosterCard(s.item, "grid/${s.item.ref}") { open(s.item) } }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Histórico: tudo o que foi assistido, por dia. OK abre o título; segurar OK tira do histórico.

private fun dayLabel(t: Long): String {
    val c = Calendar.getInstance()
    fun key(x: Calendar) = x.get(Calendar.YEAR) * 1000 + x.get(Calendar.DAY_OF_YEAR)
    val today = key(c)
    c.add(Calendar.DAY_OF_YEAR, -1)
    val yesterday = key(c)
    val d = Calendar.getInstance().apply { timeInMillis = t }
    return when (key(d)) {
        today -> "Hoje"
        yesterday -> "Ontem"
        else -> SimpleDateFormat("EEEE, d 'de' MMMM", Locale.forLanguageTag("pt-BR")).format(d.time).replaceFirstChar { it.uppercase() }
    }
}

@Composable
private fun HistoryTab() {
    val log = Store.log
    var confirm by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, top = 32.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Histórico", style = MaterialTheme.typography.headlineSmall, color = C.fg)
            Spacer(Modifier.width(16.dp))
            Text(if (log.isEmpty()) "" else "${log.size} ${if (log.size == 1) "item" else "itens"} · segure OK num item para tirar", style = MaterialTheme.typography.bodySmall, color = C.muted)
            Spacer(Modifier.weight(1f))
            if (log.isNotEmpty()) OutlinedButton(onClick = { if (confirm) { Store.clearLog(); confirm = false } else confirm = true }, modifier = Modifier.focusMemory("clear")) {
                Text(if (confirm) "Apertar de novo para apagar tudo" else "Limpar histórico")
            }
        }
        if (log.isEmpty()) { Message("Nada assistido ainda. O que você assistir aparece aqui, com o dia e a hora."); return@Column }
        val groups = remember(log) { log.groupBy { dayLabel(it.updated) }.toList() }
        val e = LocalEntry.current
        ProvidePivot(140.dp) {
            LazyColumn(state = e.list("history"), contentPadding = PaddingValues(start = 48.dp, end = 120.dp, top = 8.dp, bottom = 120.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((day, entries) in groups) {
                    item("d:$day") { Text(day, Modifier.padding(top = 14.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary) }
                    items(entries, key = { "${it.item.ref}:${it.epKey}" }) { p ->
                        HistoryRow(p, first = p === log.first())
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(p: Progress, first: Boolean) {
    Surface(
        onClick = { open(p.item) }, onLongClick = { Store.removeFromLog(p) },
        modifier = Modifier.fillMaxWidth().focusMemory("log:${p.item.ref}:${p.epKey}", first),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.01f),
        colors = ClickableSurfaceDefaults.colors(containerColor = C.surface.copy(alpha = 0.6f), focusedContainerColor = C.surface2, contentColor = C.fg, focusedContentColor = C.fg),
        border = ClickableSurfaceDefaults.border(focusedBorder = androidx.tv.material3.Border(androidx.compose.foundation.BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(12.dp))),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(160.dp, 90.dp).clip(RoundedCornerShape(8.dp)).background(C.surface2)) {
                Img(p.thumb ?: p.item.backdrop, 160.dp, 90.dp, Modifier.fillMaxSize())
                if (!p.finished && p.duration > 0) {
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.3f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(p.fraction.coerceIn(0.03f, 1f)).background(MaterialTheme.colorScheme.primary))
                    }
                }
            }
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(p.item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(p.label, style = MaterialTheme.typography.bodyMedium, color = C.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(SimpleDateFormat("HH:mm", Locale.US).format(p.updated), style = MaterialTheme.typography.titleSmall, color = C.fg)
                Text(
                    if (p.finished) "✓ Assistido" else if (p.duration > 0) "Parou em ${Fmt.clock(p.position)} de ${Fmt.clock(p.duration)}" else "",
                    style = MaterialTheme.typography.bodySmall, color = if (p.finished) C.good else C.muted,
                )
            }
        }
    }
}
