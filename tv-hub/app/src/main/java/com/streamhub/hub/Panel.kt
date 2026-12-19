package com.streamhub.hub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

internal val panelEnabled get() = Store.settings.ui == HomeLayout.PANEL.id
internal val PanelSurface = Color(0xF019191D)
internal val PanelSelected = Color(0xFF303036)
private val Ink = Color(0xFF0B0B0E)

// Padrão estático calculado uma vez por tamanho de tela, sem animação contínua na TV.
internal fun Modifier.nightSky(mist: Boolean): Modifier = background(Ink).drawWithCache {
    val random = Random(81)
    val stars = List(116) { Offset(random.nextFloat() * size.width, random.nextFloat() * size.height) }
    val clouds = List(32) {
        val x = random.nextFloat()
        val y = .53f - x * .52f + (random.nextFloat() - .5f) * .48f
        val center = Offset(x * size.width, y * size.height)
        val radius = (.06f + random.nextFloat() * .23f) * size.height
        Triple(center, radius, Brush.radialGradient(listOf(Color(0x136F7386), Color.Transparent), center, radius))
    }
    onDrawBehind {
        if (mist) {
            clouds.forEach { (center, r, brush) -> drawCircle(brush, r, center) }
            stars.forEachIndexed { i, p -> drawCircle(Color.White.copy(.14f), if (i % 8 == 0) 1.dp.toPx() else .48.dp.toPx(), p) }
        }
    }
}

@Composable
private fun PanelButton(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit,
                        leading: @Composable (() -> Unit)? = null) {
    val shape = RoundedCornerShape(7.dp)
    Surface(onClick = onClick, modifier = modifier.fillMaxWidth().height(33.dp),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(1.5.dp, Color.White), shape = shape)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) PanelSelected else Color.Transparent, focusedContainerColor = PanelSelected,
            contentColor = if (selected) Color.White else Color(0xFFBEBEC6), focusedContentColor = Color.White,
        )) {
        Row(Modifier.fillMaxSize().padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            leading?.invoke()
            Text(label, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
        }
    }
}

@Composable
internal fun PanelHome(focus: Map<Int, FocusRequester>, onContent: (Boolean) -> Unit) {
    val e = LocalEntry.current
    val selected = e.tab
    val menu = remember { NAV.sortedBy { when (it.tab) { 4 -> 7; 7 -> 8; else -> it.tab } } }
    Row(Modifier.fillMaxSize().nightSky(Store.settings.panelMist)) {
        Column(Modifier.width(138.dp).fillMaxHeight().background(Color(0xEE121214)).focusGroup()
            .padding(horizontal = 9.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PanelButton("StreamHub", false, Modifier.focusMemory("nav:profile"), { Nav.push(Screen.Profiles) }) {
                AvatarView(Store.profile.avatar, 21.dp)
            }
            Spacer(Modifier.height(7.dp))
            menu.forEach { n ->
                if (n.tab == 7) Spacer(Modifier.weight(1f))
                PanelButton(n.label, n.tab == selected, Modifier.focusRequester(focus.getValue(n.tab))
                    .focusMemory("nav:${n.tab}", first = n.tab == selected), { e.tab = n.tab }) {
                    Icon(n.icon, null, Modifier.size(15.dp))
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight().onFocusChanged { onContent(it.hasFocus) }.focusGroup()) {
            Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(menu.first { it.tab == selected }.label, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = C.fg)
                Spacer(Modifier.weight(1f))
                TopIcon(Icons.Default.Search, "Buscar", selected == 4, remember { FocusRequester() }, "panel:search") { e.tab = 4 }
                if (Store.settings.panelClock) PanelClock()
                TopIcon(Icons.Default.Settings, "Ajustes", selected == 7, remember { FocusRequester() }, "panel:settings") { e.tab = 7 }
            }
            key(selected) {
                Box(Modifier.fillMaxSize().arrive(selected, 5.dp)) {
                    when (selected) {
                        4 -> SearchTab()
                        6 -> HistoryTab()
                        7 -> PanelSettings()
                        else -> PanelCatalog(selected)
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelClock() {
    val label by produceState("") {
        val format = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            val now = System.currentTimeMillis()
            value = format.format(Date(now))
            delay(60_000L - now % 60_000L)
        }
    }
    Text(label, Modifier.padding(horizontal = 8.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = C.fg)
}

private data class Group(val id: String, val label: String, val source: RowDef? = null)

@Composable
private fun Groups(tab: Int, groups: List<Group>, current: Group) {
    val e = LocalEntry.current
    LazyColumn(Modifier.width(144.dp).fillMaxHeight().focusGroup().padding(horizontal = 10.dp),
        state = e.list("panel:groups:$tab"), contentPadding = PaddingValues(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items(groups, key = { it.id }) { group ->
            fun select() { e.panelSelections[tab] = group.id }
            PanelButton(group.label, current.id == group.id, Modifier.focusMemory("group:$tab:${group.id}")
                .onFocusChanged { if (it.isFocused) select() }, { select() })
        }
    }
    Box(Modifier.width(1.dp).fillMaxHeight().background(Color.White.copy(.12f)))
}

@Composable
private fun PanelSettings() {
    val e = LocalEntry.current
    val groups = remember { listOf("Aparência", "Reprodução", "TorBox", "Addons", "Ajuda", "Sobre").map { Group(it, it) } }
    val current = groups.find { it.id == e.panelSelections[7] } ?: groups.first()
    Row {
        Groups(7, groups, current)
        SettingsTab(current.id)
    }
}

@Composable
private fun PanelCatalog(tab: Int) {
    val e = LocalEntry.current
    val kind = when (tab) { 1 -> Kind.MOVIE; 2 -> Kind.SERIES; 3 -> Kind.ANIME; else -> null }
    val rows = when (tab) { 1 -> Rows.movies; 2 -> Rows.series; 3 -> Rows.animes; 5 -> emptyList(); else -> Rows.home }
    val history = Store.history.filter { (kind == null || it.item.kind == kind) && !(it.finished && it.epKey == 0) }.distinctBy { it.item.ref }
    val saved = Store.myList.map { it.item }.filter { kind == null || it.kind == kind }
    val genres = kind?.let { Rows.genreOptions(it) }.orEmpty()
    val recKeys = if (tab == 0) Recs.sources().map { it.ref } else emptyList()
    val groups = remember(tab, genres, recKeys, history.isEmpty()) {
        buildList {
            if (tab == 5) {
                add(Group("saved", "Todos"))
                add(Group("MOVIE", "Filmes"))
                add(Group("SERIES", "Séries"))
                add(Group("ANIME", "Animes"))
            } else {
                if (tab == 0 && history.isNotEmpty()) add(Group("resume", "Continuar assistindo"))
                add(Group(rows.first().key, rows.first().title, rows.first()))
                add(Group("saved", "Minha lista"))
                if (tab != 0 || history.isEmpty()) add(Group("resume", "Continuar assistindo"))
                if (tab == 0) Recs.rows().forEach { add(Group(it.key, it.title, it)) }
                rows.drop(1).forEach { add(Group(it.key, it.title, it)) }
                if (kind != null) genres.forEach { (label, value) ->
                    if (rows.none { it.title.equals(label, true) }) {
                        val row = Rows.category(kind, value, 0)
                        add(Group(row.key, label, row))
                    }
                }
            }
        }.distinctBy { it.id }
    }
    val current = groups.find { it.id == e.panelSelections[tab] } ?: groups.first()
    Row {
        Groups(tab, groups, current)
        key(current.id) {
            val data = current.source?.let { RowCache.of(it) }
            var pending by remember(data) { mutableStateOf(data != null) }
            LaunchedEffect(data) {
                delay(160)
                data?.ensure()
                pending = false
            }
            val resume = current.id == "resume"
            val titles = data?.items ?: when {
                resume -> history.map { it.item }
                current.id == "saved" -> saved
                else -> saved.filter { it.kind.name == current.id }
            }
            Box(Modifier.weight(1f).fillMaxHeight().arrive(current.id), contentAlignment = Alignment.Center) {
                when {
                    titles.isNotEmpty() -> PanelGrid("$tab:${current.id}", titles, data, resume)
                    data?.error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(data.error.orEmpty(), color = C.muted, modifier = Modifier.padding(18.dp))
                        Button(onClick = { data.retry() }) { Text("Tentar novamente") }
                    }
                    pending || data?.loading == true -> Message("Carregando…")
                    else -> Message(if (resume) "Nenhum título em andamento." else "Nenhum título nesta categoria.")
                }
            }
        }
    }
}

@Composable
private fun PanelGrid(id: String, titles: List<Item>, data: RowData?, resume: Boolean) {
    val shape = RoundedCornerShape(7.dp)
    val columns = Store.settings.panelColumns
    LazyVerticalGrid(GridCells.Fixed(columns), state = LocalEntry.current.grid("panel:$id"),
        modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 14.dp, end = 20.dp, top = 6.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        itemsIndexed(titles, key = { _, item -> item.ref }) { index, item ->
            val progress = Store.progressOf(item.ref)
            Card(onClick = { open(item, resume) },
                onLongClick = if (resume) ({ Store.removeProgress(item.ref) }) else null,
                modifier = Modifier.fillMaxWidth().aspectRatio(.68f).focusMemory("poster:$id:${item.ref}")
                    .onFocusChanged { if (it.isFocused && index >= titles.size - columns * 2) data?.more() },
                colors = CardDefaults.colors(containerColor = PanelSelected), shape = CardDefaults.shape(shape),
                scale = CardDefaults.scale(focusedScale = 1.045f),
                border = CardDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = shape))) {
                Box(Modifier.fillMaxSize()) {
                    Img(item.poster ?: item.backdrop, 124.dp, 186.dp, Modifier.fillMaxSize())
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.42f to Color.Transparent, 1f to Color.Black.copy(.96f))))
                    Text(item.title, Modifier.align(Alignment.BottomStart).padding(6.dp), color = Color.White,
                        fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (progress != null && !progress.finished && progress.fraction > 0f) {
                        Box(Modifier.align(Alignment.BottomStart).height(3.dp).fillMaxWidth(progress.fraction.coerceIn(0f, 1f))
                            .background(MaterialTheme.colorScheme.primary))
                    }
                }
            }
        }
    }
}

@Composable
internal fun PanelEpisode(key: String, image: String?, title: String, overview: String?, meta: String,
                          watched: Boolean, enabled: Boolean = true, onFocus: () -> Unit, play: () -> Unit) {
    val shape = RoundedCornerShape(9.dp)
    Surface(onClick = play, enabled = enabled, modifier = Modifier.fillMaxWidth()
        .padding(horizontal = 32.dp, vertical = 4.dp).focusMemory(key)
        .onFocusChanged { if (it.isFocused) onFocus() },
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.01f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(1.5.dp, Color.White), shape = shape)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF222226), focusedContainerColor = PanelSelected,
            contentColor = Color.White, focusedContentColor = Color.White)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(94.dp, 53.dp).background(Ink)) {
                Img(image, 94.dp, 53.dp, Modifier.fillMaxSize())
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!overview.isNullOrBlank()) Text(overview, style = MaterialTheme.typography.bodySmall,
                    color = Color.LightGray, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (meta.isNotBlank() || watched) Text(if (watched) "✓ Visto" else meta, style = MaterialTheme.typography.labelMedium)
        }
    }
}
