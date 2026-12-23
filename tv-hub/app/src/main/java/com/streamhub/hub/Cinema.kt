package com.streamhub.hub

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import kotlinx.coroutines.delay

internal val cinemaEnabled get() = Store.settings.ui == HomeLayout.CINEMA.id
private val CinemaRed: Color
    @Composable get() = if (C.light) Color(0xFFC20F2C) else Color(0xFFFF374C)
private val corner = RoundedCornerShape(6.dp)

@Composable
internal fun CinemaBar(selected: Int, focus: Map<Int, FocusRequester>, select: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().height(62.dp)
        .background(Brush.verticalGradient(listOf(C.base.copy(.95f), C.base.copy(if (C.light) .82f else 0f))))
        .padding(horizontal = 46.dp).focusGroup(),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.padding(end = 17.dp)) {
            Text("STREAM", fontSize = 19.sp, letterSpacing = (-1).sp, fontWeight = FontWeight.Black, color = C.fg)
            Text("HUB", fontSize = 19.sp, letterSpacing = (-1).sp, fontWeight = FontWeight.Black, color = CinemaRed)
        }
        for (index in listOf(4, 0, 1, 2, 3, 5, 6, 7)) {
            val entry = NAV.first { it.tab == index }
            val active = selected == index
            val icon = index == 4 || index == 7
            if (index == 7) Spacer(Modifier.weight(1f))
            Surface(onClick = { select(index) },
                modifier = Modifier.height(36.dp).focusRequester(focus.getValue(index)).focusMemory("nav:$index", first = index == 0),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(20.dp)),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
                colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent,
                    contentColor = if (active) C.fg else C.muted, focusedContainerColor = C.fg, focusedContentColor = C.base)) {
                Box(Modifier.fillMaxHeight().padding(horizontal = 11.dp), contentAlignment = Alignment.Center) {
                    if (icon) Icon(entry.icon, entry.label, Modifier.size(19.dp))
                    else Text(entry.label, fontSize = 14.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                    val width by animateDpAsState(if (active) 20.dp else 0.dp, tween(180), label = "Seção")
                    Box(Modifier.align(Alignment.BottomCenter).width(width).height(2.dp).background(CinemaRed))
                }
            }
        }
        Surface(onClick = { Nav.push(Screen.Profiles) }, modifier = Modifier.size(34.dp).focusMemory("nav:profile"),
            shape = ClickableSurfaceDefaults.shape(CircleShape),
            border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, C.fg), shape = CircleShape))) {
            AvatarView(Store.profile.avatar, 34.dp)
        }
    }
}

@Composable
internal fun CinemaBackdrop(url: String?) {
    Box(Modifier.fillMaxSize().background(C.base)) {
        Img(url, 800.dp, 450.dp, Modifier.align(Alignment.TopEnd).fillMaxWidth(.84f).fillMaxHeight(.83f), fade = true)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
            .16f to C.base, .33f to C.base.copy(.89f), .61f to C.base.copy(if (C.light) .77f else .19f), .88f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to C.base.copy(.26f), .28f to Color.Transparent, .51f to C.base.copy(if (C.light) .57f else .3f), .81f to C.base)))
    }
}

@Composable
internal fun CinemaCatalog(tab: Int) {
    val e = LocalEntry.current
    val defs = when (tab) { 1 -> Rows.movies; 2 -> Rows.series; 3 -> Rows.animes; else -> Rows.home }
    val lead = remember(tab) { RowCache.of(defs.first()) }
    LaunchedEffect(tab) { lead.ensure() }
    val watching = if (tab == 0) Store.history.filterNot { it.finished && it.epKey == 0 }.take(20) else emptyList()
    val library = if (tab == 0) Store.myList.map { it.item } else emptyList()
    val keys = if (tab == 0) Recs.sources().map { it.ref } else emptyList()
    val recs = remember(tab, keys) { if (tab == 0) Recs.rows() else emptyList() }
    var picked by remember(tab) { mutableStateOf(e.hero.takeIf { e.restore }) }
    val featured = picked ?: lead.items.firstOrNull() ?: watching.firstOrNull()?.item ?: library.firstOrNull()
    var art by remember(tab) { mutableStateOf(featured) }
    LaunchedEffect(featured) {
        if (art != null && art?.ref != featured?.ref) delay(170)
        art = featured
        e.hero = featured
    }
    val pick: (Item) -> Unit = { picked = it }
    CinemaBackdrop(art?.let { it.backdrop ?: it.poster })
    Column(Modifier.fillMaxSize().arrive(tab)) {
        Box(Modifier.fillMaxWidth().fillMaxHeight(.54f).padding(start = 48.dp, top = 62.dp, bottom = 14.dp),
            contentAlignment = Alignment.BottomStart) {
            if (featured != null) CinemaHero(featured)
            else Text(lead.error ?: "Carregando destaques…", color = C.muted)
        }
        ProvidePivot(34.dp) {
            LazyColumn(state = e.list("cinema:$tab"), modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 210.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (watching.isNotEmpty()) item("resume") {
                    CinemaShelf("Continuar assistindo", "resume", watching.map { it.item }, pick, progress = watching)
                }
                item("top") {
                    val top = lead.items.take(10)
                    if (top.isNotEmpty()) CinemaShelf("Top ${top.size} · ${defs.first().title}", "top:$tab", top, pick, ranked = true)
                }
                if (tab != 0) item("categories") {
                    CategoryChips(when (tab) { 1 -> Kind.MOVIE; 2 -> Kind.SERIES; else -> Kind.ANIME })
                }
                if (library.isNotEmpty()) item("library") { CinemaShelf("Minha lista", "library", library, pick) }
                items(recs.size, key = { recs[it].key }) { i ->
                    CatalogRow(recs[i], false, pick) { open(it) }
                }
                // A fileira completa mantém a paginação do catálogo, inclusive depois do décimo título.
                val catalog = defs.drop(1) + defs.first()
                items(catalog.size, key = { catalog[it].key }) { i ->
                    CatalogRow(catalog[i], false, pick) { open(it) }
                }
            }
        }
    }
}

@Composable
private fun CinemaHero(item: Item) {
    val logo = if (C.light) null else rememberLogo(item)
    val progress = Store.progressOf(item.ref)
    val label = when {
        progress == null -> "Assistir"
        progress.epKey == 0 && progress.finished -> "Assistir novamente"
        progress.finished -> "Continuar"
        item.kind == Kind.ANIME && progress.epKey > 0 -> "Continuar EP ${progress.epKey}"
        item.kind == Kind.SERIES -> "Continuar T${progress.season} E${progress.episode}"
        else -> "Continuar"
    }
    val kind = when (item.kind) { Kind.MOVIE -> "FILME"; Kind.SERIES -> "SÉRIE"; Kind.ANIME -> "ANIME" }
    val meta = listOfNotNull(item.year, item.rating?.let { "★ $it" }, item.extra) + item.genres.take(2)
    Column(Modifier.fillMaxWidth(.55f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(3.dp, 12.dp).background(CinemaRed))
            Text(kind, Modifier.padding(start = 7.dp), color = C.fg, fontSize = 11.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
            Text(meta.joinToString("   ·   "), Modifier.padding(start = 14.dp), color = C.muted, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (logo != null) Img(logo, 320.dp, 72.dp, Modifier.size(320.dp, 72.dp).arrive(item.ref), crop = false, alignStart = true)
        else Text(item.title, Modifier.arrive(item.ref), fontSize = 34.sp, lineHeight = 35.sp, fontWeight = FontWeight.Black,
            letterSpacing = (-1).sp, color = C.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val synopsis = rememberSynopsis(item)
        val summary = synopsis ?: progress?.label
        if (!summary.isNullOrBlank()) Text(summary, Modifier.fillMaxWidth(.92f), color = C.fg.copy(.88f),
            fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CinemaAction("play", label, Icons.Default.PlayArrow, primary = true) { open(item, resume = true) }
            CinemaAction("details", "Detalhes", Icons.Default.Info) { open(item) }
            val saved = Store.inList(item.ref)
            CinemaAction("list", if (saved) "Remover da lista" else "Minha lista", if (saved) Icons.Default.Check else Icons.Default.Add,
                compact = true) { Store.toggleList(item) }
        }
    }
}

@Composable
private fun CinemaAction(key: String, label: String, icon: ImageVector, primary: Boolean = false,
                         compact: Boolean = false, click: () -> Unit) {
    val shape = if (compact) CircleShape else corner
    Surface(onClick = click, modifier = Modifier.height(39.dp).focusMemory("cinema:$key"),
        shape = ClickableSurfaceDefaults.shape(shape),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, C.fg), inset = 3.dp, shape = shape)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        colors = ClickableSurfaceDefaults.colors(containerColor = if (primary) C.fg else C.surface2.copy(.92f),
            contentColor = if (primary) C.base else C.fg,
            focusedContainerColor = C.fg, focusedContentColor = C.base)) {
        Row(Modifier.fillMaxHeight().padding(horizontal = if (compact) 9.dp else 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, if (compact) label else null, Modifier.size(21.dp))
            if (!compact) Text(label, Modifier.padding(start = 7.dp), fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun CinemaShelf(title: String, key: String, movies: List<Item>, pick: (Item) -> Unit,
                        ranked: Boolean = false, progress: List<Progress> = emptyList()) {
    val entry = LocalEntry.current
    Column {
        Text(title, Modifier.padding(start = 48.dp), color = C.fg, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        ProvidePivot(48.dp) {
            LazyRow(state = entry.list("cinema:$key"), contentPadding = PaddingValues(horizontal = 48.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(if (ranked) 8.dp else 14.dp)) {
                itemsIndexed(movies, key = { _, item -> item.ref }) { i, item ->
                    val p = progress.getOrNull(i)
                    val focusKey = "cinema:$key/${item.ref}"
                    if (ranked) RankedPoster(i + 1, item, focusKey) { pick(item) }
                    else CinemaTile(item, focusKey, progress = p, onFocus = { pick(item) }) {
                        open(item, resume = p != null)
                    }
                }
            }
        }
    }
}

@Composable
private fun RankedPoster(rank: Int, item: Item, focusKey: String, onFocus: () -> Unit) {
    val wide = rank == 10
    Box(Modifier.width(if (wide) 224.dp else 158.dp).height(130.dp)) {
        val number = rank.toString()
        // O cartaz sobrepõe a borda do algarismo sem cortar o foco do controle remoto.
        val style = MaterialTheme.typography.displaySmall.copy(fontSize = 127.sp, lineHeight = 130.sp,
            letterSpacing = (-9).sp, fontWeight = FontWeight.Black)
        Text(number, color = if (C.light) C.muted else Color(0xFF91939D), style = style.copy(drawStyle = Stroke(4f)), maxLines = 1)
        Text(number, color = C.surface, style = style, maxLines = 1)
        Card(onClick = { open(item) }, modifier = Modifier.align(Alignment.CenterEnd).size(87.dp, 130.dp)
            .focusMemory(focusKey).onFocusChanged { if (it.isFocused) onFocus() },
            shape = CardDefaults.shape(corner), scale = CardDefaults.scale(focusedScale = 1.06f),
            border = CardDefaults.border(focusedBorder = Border(BorderStroke(2.dp, C.fg), shape = corner)),
            colors = CardDefaults.colors(containerColor = C.surface2)) {
            Box(Modifier.fillMaxSize()) {
                Text(item.title, Modifier.align(Alignment.Center).padding(6.dp), color = C.fg, fontSize = 12.sp, maxLines = 4)
                Img(item.poster ?: item.backdrop, 87.dp, 130.dp, Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
internal fun CinemaTile(item: Item, focusKey: String, first: Boolean = false, progress: Progress? = null,
                        onFocus: () -> Unit, onClick: () -> Unit) {
    Card(onClick = onClick, onLongClick = if (progress != null) ({ Store.removeProgress(item.ref) }) else null,
        modifier = Modifier.size(202.dp, 114.dp).focusMemory(focusKey, first).onFocusChanged { if (it.isFocused) onFocus() },
        shape = CardDefaults.shape(corner), scale = CardDefaults.scale(focusedScale = 1.055f),
        border = CardDefaults.border(focusedBorder = Border(BorderStroke(2.dp, C.fg), shape = corner)),
        colors = CardDefaults.colors(containerColor = C.surface2)) {
        Box(Modifier.fillMaxSize()) {
            Img(progress?.thumb ?: item.backdrop ?: item.poster, 202.dp, 114.dp, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.25f to Color.Transparent, 1f to Color.Black.copy(.93f))))
            Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                Text(item.title, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White)
                if (progress != null) {
                    val remaining = if (!progress.finished && progress.duration > progress.position)
                        " · faltam " + Fmt.time(progress.duration - progress.position) else ""
                    Text(if (progress.finished) "Próximo episódio" else progress.label + remaining,
                        fontSize = 11.sp, color = Color(0xFFEEEEF2), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!progress.finished) Box(Modifier.padding(top = 5.dp).fillMaxWidth().height(3.dp).clip(CircleShape).background(Color.White.copy(.35f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(progress.fraction).background(CinemaRed))
                    }
                }
            }
        }
    }
}
