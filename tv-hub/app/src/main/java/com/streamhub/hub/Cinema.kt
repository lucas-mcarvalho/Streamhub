package com.streamhub.hub

import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Search
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.layout.layout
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
    @Composable get() = if (C.light) Color(0xFFC20F2C) else Color(0xFFFF795B)
private val corner = RoundedCornerShape(6.dp)

@Composable
internal fun CinemaBar(selected: Int, focus: Map<Int, FocusRequester>, select: (Int) -> Unit) {
    val round = ClickableSurfaceDefaults.shape(CircleShape)
    val normal = ClickableSurfaceDefaults.colors(containerColor = C.base.copy(.72f), contentColor = C.fg,
        focusedContainerColor = C.fg, focusedContentColor = C.base)
    Row(Modifier.fillMaxWidth().height(56.dp)
        .background(Brush.verticalGradient(listOf(C.base.copy(.77f), C.base.copy(if (C.light) .42f else 0f))))
        .padding(horizontal = 32.dp).focusGroup(),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (index in 0..3) {
            val entry = NAV.first { it.tab == index }
            val active = selected == index
            Surface(onClick = { select(index) }, shape = round,
                modifier = Modifier.height(32.dp).focusRequester(focus.getValue(index))
                    .focusMemory("nav:$index", first = index == 0),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
                colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, contentColor = C.fg,
                    focusedContainerColor = C.fg, focusedContentColor = C.base)) {
                Row(Modifier.fillMaxHeight().padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (active) Box(Modifier.padding(end = 6.dp).size(6.dp).clip(CircleShape).background(CinemaRed))
                    Text(entry.label, fontSize = 13.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Surface(onClick = { select(4) }, shape = round, colors = normal,
            modifier = Modifier.size(208.dp, 32.dp).focusRequester(focus.getValue(4)).focusMemory("nav:4"),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.035f)) {
            Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Icon(Icons.Default.Search, null, Modifier.size(16.dp))
                Text("Buscar filmes, séries e animes", fontSize = 12.sp, maxLines = 1)
            }
        }
        Spacer(Modifier.weight(1f))
        TvClock()
        for (index in 5..7) {
            val entry = NAV.first { it.tab == index }
            Surface(onClick = { select(index) }, shape = round, colors = normal,
                modifier = Modifier.size(32.dp).focusRequester(focus.getValue(index)).focusMemory("nav:$index"),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.1f)) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(entry.icon, entry.label, Modifier.size(16.dp), tint = if (selected == index) CinemaRed else LocalContentColor.current)
                }
            }
        }
        Surface(onClick = { Nav.push(Screen.Profiles) }, modifier = Modifier.padding(start = 6.dp).size(32.dp).focusMemory("nav:profile"),
            shape = round, border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, C.fg), shape = CircleShape))) {
            Box(Modifier.profileCorner()) { AvatarView(Store.profile, 32.dp) }
        }
    }
}

@Composable
internal fun CinemaBackdrop(url: String?, immersive: Boolean = false) {
    Box(Modifier.fillMaxSize().background(C.base)) {
        FadingArt(url)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
            0f to C.base.copy(if (immersive) .84f else .98f), .33f to C.base.copy(if (immersive && !C.light) .64f else .91f),
            .6f to C.base.copy(if (C.light) .69f else .13f), .86f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to C.base.copy(.35f), .24f to Color.Transparent,
            .57f to C.base.copy(if (immersive) .47f else .68f), (if (immersive) .96f else .78f) to C.base)))
    }
}

@Composable
internal fun CinemaCatalog(tab: Int) {
    val e = LocalEntry.current
    val defs = when (tab) { 1 -> Rows.movies; 2 -> Rows.series; 3 -> Rows.animes; else -> Rows.home }
    // Uma sugestão de cada fileira evita repetir os primeiros cartazes do Top 10.
    val highlights = remember(tab) { defs.take(4).map { RowCache.of(it) } }
    val lead = highlights.first()
    LaunchedEffect(tab) { highlights.forEach { it.ensure() } }
    val features by remember(tab) { derivedStateOf { highlights.mapNotNull { it.items.firstOrNull() }.distinctBy { it.ref } } }
    val watching = if (tab == 0) Store.history.filterNot { it.finished && it.epKey == 0 }.take(20) else emptyList()
    val library = if (tab == 0) Store.myList.map { it.item } else emptyList()
    val keys = if (tab == 0) Recs.sources().map { it.ref } else emptyList()
    val recs = remember(tab, keys) { if (tab == 0) Recs.rows() else emptyList() }
    var picked by remember(tab) { mutableStateOf(e.hero.takeIf { e.restore }) }
    val featured = picked ?: features.firstOrNull() ?: watching.firstOrNull()?.item ?: library.firstOrNull()
    var art by remember(tab) { mutableStateOf(featured) }
    LaunchedEffect(featured) {
        if (art != null && art?.ref != featured?.ref) delay(Motion.REST)
        art = featured
        e.hero = featured
    }
    val pick: (Item) -> Unit = { picked = it }
    // A grade cresce quando recebe o foco. As ações continuam na mesma composição para
    // não perder o foco do controle ao subir de volta da primeira fileira.
    var browsing by remember(tab) { mutableStateOf(false) }
    val height = animateFloatAsState(if (browsing) .42f else .585f, tween(245), label = "Altura do destaque")
    val compact by remember(height) { derivedStateOf { height.value < .54f } }
    CinemaBackdrop(art?.let { it.backdrop ?: it.poster }, immersive = !browsing)
    Column(Modifier.fillMaxSize().arrive(tab)) {
        // A altura animada é lida na medição, sem recompor todo o catálogo a cada quadro.
        Box(Modifier.fillMaxWidth().layout { measurable, constraints ->
            val h = (constraints.maxHeight * height.value).toInt()
            val child = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
            layout(child.width, h) { child.placeRelative(0, 0) }
        }.padding(start = 36.dp, top = 56.dp, end = 36.dp, bottom = 14.dp),
            contentAlignment = Alignment.BottomStart) {
            if (featured != null) {
                val rank = lead.items.take(10).indexOfFirst { it.ref == featured.ref } + 1
                CinemaHero(featured, compact, rank, defs.first().title)
                if (!browsing && features.size > 1) {
                    Filmstrip(features, featured, Modifier.align(Alignment.BottomEnd).arrive(tab, 6.dp), pick)
                }
            } else Text(lead.error ?: "Carregando destaques…", color = C.muted)
        }
        ProvidePivot(34.dp) {
            LazyColumn(state = e.list("cinema:$tab"), modifier = Modifier.fillMaxSize()
                .onFocusChanged { browsing = it.hasFocus }.focusGroup(),
                contentPadding = PaddingValues(bottom = 290.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
private fun Filmstrip(items: List<Item>, selected: Item, modifier: Modifier, pick: (Item) -> Unit) {
    Column(modifier, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(9.dp)) {
        val index = items.indexOfFirst { it.ref == selected.ref }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("DESTAQUES", fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 1.5.sp, color = C.fg)
            items.forEachIndexed { i, _ ->
                val width by animateDpAsState(if (index == i) 20.dp else 5.dp, tween(155), label = "Destaque")
                Box(Modifier.size(width, 4.dp).clip(CircleShape)
                    .background(if (index == i) CinemaRed else C.fg.copy(.55f)))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            items.forEach { movie ->
                key(movie.ref) {
                    val active = movie.ref == selected.ref
                    Card(onClick = { open(movie) },
                        modifier = Modifier.size(86.dp, 49.dp).glide(6.dp, 1.08f, 2.5.dp, C.fg).focusMemory("film:${movie.ref}")
                            .onFocusChanged { if (it.isFocused) pick(movie) },
                        shape = CardDefaults.shape(corner), scale = CardDefaults.scale(focusedScale = 1.08f),
                        border = CardDefaults.border(
                            border = Border(BorderStroke(1.5.dp, if (active) C.fg else Color.Transparent), shape = corner),
                            focusedBorder = glideBorder(Border(BorderStroke(2.5.dp, C.fg), shape = corner))),
                        colors = CardDefaults.colors(containerColor = C.surface2)) {
                        Box(Modifier.fillMaxSize()) {
                            Text(movie.title, Modifier.align(Alignment.Center).padding(4.dp),
                                color = C.fg, maxLines = 2, fontSize = 10.sp, lineHeight = 12.sp)
                            Img(movie.backdrop ?: movie.poster, 86.dp, 49.dp, Modifier.fillMaxSize())
                            if (!active) Box(Modifier.fillMaxSize().background(C.base.copy(.32f)))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CinemaHero(item: Item, compact: Boolean, rank: Int, section: String) {
    val progress = Store.progressOf(item.ref)
    val label = when {
        progress == null -> "Assistir"
        progress.epKey == 0 && progress.finished -> "Assistir novamente"
        progress.finished -> "Continuar"
        item.kind == Kind.ANIME && progress.epKey > 0 -> "Continuar EP ${progress.epKey}"
        item.kind == Kind.SERIES -> "Continuar T${progress.season} E${progress.episode}"
        else -> "Continuar"
    }
    val kind = when (item.kind) { Kind.MOVIE -> "Filme"; Kind.SERIES -> "Série"; Kind.ANIME -> "Anime" }
    val meta = listOfNotNull(item.rating?.let { "★ $it" }, item.year, kind, item.extra) + item.genres.take(2)
    Column(Modifier.fillMaxWidth(.54f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.arrive(item.ref, 5.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(item.title, fontSize = if (compact) 26.sp else 34.sp, lineHeight = if (compact) 28.sp else 35.sp,
                fontWeight = FontWeight.Black, letterSpacing = (-1).sp, color = C.fg,
                maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
            if (!compact && rank > 0) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("TOP 10", Modifier.background(CinemaRed, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                        color = if (C.light) Color.White else Color.Black, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Black)
                    Text("${rank}º · $section", fontSize = 12.sp, color = C.fg, fontWeight = FontWeight.SemiBold)
                }
            }
            Text(meta.joinToString("  ·  "), color = C.fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val summary = rememberSynopsis(item) ?: progress?.label
            if (!compact && !summary.isNullOrBlank()) Text(summary, Modifier.fillMaxWidth(.92f), color = C.fg.copy(.9f),
                fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CinemaAction("play", label, Icons.Default.PlayArrow, primary = true) { open(item, resume = true) }
            CinemaAction("details", "Detalhes", Icons.Default.Info) { open(item) }
            val saved = Store.inList(item.ref)
            CinemaAction("list", if (saved) "Remover da lista" else "Minha lista", Icons.Default.Favorite,
                compact = true, saved = saved) { Store.toggleList(item) }
        }
    }
}

@Composable
private fun CinemaAction(key: String, label: String, icon: ImageVector, primary: Boolean = false,
                         compact: Boolean = false, saved: Boolean = false, click: () -> Unit) {
    val shape = CircleShape
    Surface(onClick = click, modifier = Modifier.height(39.dp).focusMemory("cinema:$key"),
        shape = ClickableSurfaceDefaults.shape(shape),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, C.fg), inset = 3.dp, shape = shape)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        colors = ClickableSurfaceDefaults.colors(containerColor = if (primary) C.fg else C.surface2.copy(.92f),
            contentColor = if (saved) CinemaRed else if (primary) C.base else C.fg,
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
    Box(Modifier.width(if (wide) 198.dp else 137.dp).height(148.dp)) {
        val number = rank.toString()
        // O cartaz sobrepõe a borda do algarismo sem cortar o foco do controle remoto.
        val style = MaterialTheme.typography.displaySmall.copy(fontSize = 108.sp, lineHeight = 124.sp,
            letterSpacing = (-9).sp, fontWeight = FontWeight.Black)
        Text(number, color = if (C.light) C.muted else Color(0xFF91939D), style = style.copy(drawStyle = Stroke(4f)), maxLines = 1)
        Text(number, color = C.surface, style = style, maxLines = 1)
        Text(item.title, Modifier.align(Alignment.BottomEnd).width(84.dp), color = C.fg, fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Card(onClick = { open(item) }, modifier = Modifier.align(Alignment.TopEnd).size(84.dp, 126.dp)
            .glide(6.dp, 1.06f, 2.dp, C.fg).focusMemory(focusKey).onFocusChanged { if (it.isFocused) onFocus() },
            shape = CardDefaults.shape(corner), scale = CardDefaults.scale(focusedScale = 1.06f),
            border = CardDefaults.border(focusedBorder = glideBorder(Border(BorderStroke(2.dp, C.fg), shape = corner))),
            colors = CardDefaults.colors(containerColor = C.surface2)) {
            Box(Modifier.fillMaxSize()) {
                Text(item.title, Modifier.align(Alignment.Center).padding(6.dp), color = C.fg, fontSize = 12.sp, maxLines = 4)
                Img(item.poster ?: item.backdrop, 84.dp, 126.dp, Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
internal fun CinemaTile(item: Item, focusKey: String, first: Boolean = false, progress: Progress? = null,
                        onFocus: () -> Unit, onClick: () -> Unit) {
    Card(onClick = onClick, onLongClick = if (progress != null) ({ Store.removeProgress(item.ref) }) else null,
        modifier = Modifier.size(202.dp, 114.dp).glide(6.dp, 1.055f, 2.dp, C.fg).focusMemory(focusKey, first).onFocusChanged { if (it.isFocused) onFocus() },
        shape = CardDefaults.shape(corner), scale = CardDefaults.scale(focusedScale = 1.055f),
        border = CardDefaults.border(focusedBorder = glideBorder(Border(BorderStroke(2.dp, C.fg), shape = corner))),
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
