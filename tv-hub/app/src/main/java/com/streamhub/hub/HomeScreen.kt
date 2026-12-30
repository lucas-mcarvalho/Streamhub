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
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Info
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

internal class MenuItem(val tab: Int, val icon: ImageVector, val label: String)

// índices das abas: 0 Início, 1 Filmes, 2 Séries, 3 Animes, 4 Buscar, 5 Minha lista, 6 Histórico, 7 Ajustes
internal val NAV = listOf(
    MenuItem(4, Icons.Default.Search, "Buscar"),
    MenuItem(0, Icons.Default.Home, "Início"),
    MenuItem(1, Icons.Default.PlayArrow, "Filmes"),
    MenuItem(2, Icons.Default.List, "Séries"),
    MenuItem(3, Icons.Default.Star, "Animes"),
    MenuItem(5, Icons.Default.Favorite, "Minha lista"),
    MenuItem(6, Icons.Default.DateRange, "Histórico"),
    MenuItem(7, Icons.Default.Settings, "Ajustes"),
)

fun open(item: Item, resume: Boolean = false) {
    Glide.current?.open(item)
    Nav.push(if (item.kind == Kind.ANIME) Screen.Anime(item, resume) else Screen.Title(item, resume))
}

@Composable
fun HomeScreen() {
    val e = LocalEntry.current
    val navFocus = remember { NAV.associate { it.tab to FocusRequester() } }
    var inContent by remember { mutableStateOf(false) }
    val activity = LocalContext.current as Activity
    val layout = HomeLayout.from(Store.settings.ui)
    val c = layout == HomeLayout.TOP

    // Voltar: do conteúdo para o menu (na aba atual); do menu para o Início; do Início, sai
    BackHandler(enabled = Nav.top === e) {
        when {
            inContent -> runCatching { navFocus[e.tab]?.requestFocus() }
            e.tab != 0 -> { e.tab = 0; runCatching { navFocus[0]?.requestFocus() } }
            else -> activity.finish()
        }
    }

    if (layout == HomeLayout.PANEL) {
        PanelHome(navFocus) { inContent = it }
        return
    }

    if (layout == HomeLayout.CINEMA) {
        Box(Modifier.fillMaxSize().background(C.base)) {
            Box(Modifier.fillMaxSize().onFocusChanged { inContent = it.hasFocus }) {
                if (e.tab <= 3) CinemaCatalog(e.tab)
                else Column(Modifier.fillMaxSize().padding(top = 58.dp).arrive(e.tab)) {
                    when (e.tab) {
                        4 -> { TabHeader("Buscar"); SearchTab() }
                        5 -> { TabHeader("Minha lista"); MyListTab() }
                        6 -> HistoryTab()
                        else -> { TabHeader("Ajustes"); SettingsTab() }
                    }
                }
            }
            CinemaBar(e.tab, navFocus) { e.tab = it }
        }
        return
    }

    Box(Modifier.fillMaxSize().background(C.base)) {
        val catalogTab = e.tab <= 3
        if (catalogTab) {
            var shown by remember { mutableStateOf(e.hero) }
            // a arte só troca quando o foco para um instante (andar rápido pelos cartazes não carrega cada imagem)
            LaunchedEffect(e.hero) { delay(Motion.REST); shown = e.hero }
            Backdrop(shown?.backdrop)
        }
        Box(Modifier.fillMaxSize().arrive(e.tab).padding(start = if (c) 0.dp else RAIL, top = if (c) TOP else 0.dp).onFocusChanged { inContent = it.hasFocus }) {
            when (e.tab) {
                0, 1, 2, 3 -> CatalogTab(e.tab, c)
                4 -> Column { TabHeader("Buscar"); SearchTab() }
                5 -> Column { TabHeader("Minha lista"); MyListTab() }
                6 -> HistoryTab()
                else -> Column { TabHeader("Ajustes"); SettingsTab() }
            }
        }
        if (c) TopBar(e.tab, navFocus) { e.tab = it } else Sidebar(e.tab, navFocus) { e.tab = it }
    }
}

/** Altura da barra de abas da interface C. */
private val TOP = 60.dp

/** Interface C (estilo Netflix): marca, abas de texto, busca, ajustes e perfil, em cima. OK troca de aba. */
@Composable
private fun TopBar(selected: Int, focus: Map<Int, FocusRequester>, onSelect: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(TOP).background(Brush.verticalGradient(0f to C.base.copy(alpha = 0.96f), 1f to C.base.copy(if (C.light) .8f else 0f)))
            .padding(horizontal = 48.dp).focusGroup(),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text("STREAMHUB", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Black, fontSize = 18.sp, maxLines = 1)
        Spacer(Modifier.width(14.dp))
        for ((tab, label) in listOf(0 to "Início", 1 to "Filmes", 2 to "Séries", 3 to "Animes", 5 to "Minha lista", 6 to "Histórico")) {
            TopTab(tab == selected, label, focus.getValue(tab), "nav:$tab") { onSelect(tab) }
        }
        Spacer(Modifier.weight(1f))
        TopIcon(Icons.Default.Search, "Buscar", selected == 4, focus.getValue(4), "nav:4") { onSelect(4) }
        TopIcon(Icons.Default.Settings, "Ajustes", selected == 7, focus.getValue(7), "nav:7") { onSelect(7) }
        Surface(
            onClick = { Nav.push(Screen.Profiles) },
            modifier = Modifier.requiredSize(42.dp).focusMemory("nav:profile"),
            shape = ClickableSurfaceDefaults.shape(CircleShape),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.1f),
            border = ClickableSurfaceDefaults.border(focusedBorder = androidx.tv.material3.Border(androidx.compose.foundation.BorderStroke(2.dp, C.fg), shape = CircleShape)),
            colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
        ) { Box(Modifier.profileCorner()) { AvatarView(Store.profile, 42.dp) } }
    }
}

@Composable
private fun TopTab(on: Boolean, label: String, fr: FocusRequester, key: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.height(42.dp).focusRequester(fr).focusMemory(key),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(21.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = MaterialTheme.colorScheme.primary, contentColor = if (on) C.fg else C.muted, focusedContentColor = MaterialTheme.colorScheme.onPrimary),
    ) {
        Column(Modifier.padding(horizontal = 12.dp).fillMaxHeight(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, fontSize = 15.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
            val marker by animateDpAsState(if (on) 24.dp else 0.dp, tween(180), label = "Aba")
            Box(Modifier.padding(top = 3.dp).width(marker).height(3.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.primary))
        }
    }
}

@Composable
internal fun TopIcon(icon: ImageVector, label: String, on: Boolean, fr: FocusRequester, key: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.requiredSize(42.dp).focusRequester(fr).focusMemory(key),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = MaterialTheme.colorScheme.primary, contentColor = if (on) C.fg else C.muted, focusedContentColor = MaterialTheme.colorScheme.onPrimary),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Icon(icon, label, Modifier.size(22.dp)) }
    }
}

/**
 * Ações do destaque (interface B e C): continuar/assistir, Minha lista e Detalhes. Com progresso, "Continuar" abre direto
 * nas fontes e "Detalhes" abre a página do título; sem progresso, "Assistir" abre a página do título.
 */
@Composable
fun HeroActions(item: Item) {
    val p = Store.progressOf(item.ref)?.takeIf { !(it.finished && it.epKey == 0) }
    // sem limite de largura: o destaque é estreito (52% da tela) e espremeria o último botão
    Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (p != null) {
            // só a posição ("T1 · E2", "EP 12"): o nome do episódio é longo e empurraria os outros botões para fora
            val where = when {
                p.epKey == 0 -> ""
                p.item.kind == Kind.ANIME -> " EP ${p.episode ?: p.epKey}"
                else -> " T${p.season ?: p.epKey / 1000} · E${p.episode ?: p.epKey % 1000}"
            }
            IconButtonText(Icons.Default.PlayArrow, "Continuar$where", "hero:play", primary = true) { open(item, resume = true) }
        }
        else IconButtonText(Icons.Default.PlayArrow, "Assistir", "hero:play", primary = true) { open(item) }
        IconButtonText(if (Store.inList(item.ref)) Icons.Default.Check else Icons.Default.Add, if (Store.inList(item.ref)) "Na minha lista" else "Minha lista", "hero:list") { Store.toggleList(item) }
        if (p != null) IconButtonText(Icons.Default.Info, "Detalhes", "hero:info") { open(item) }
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
        // o perfil atual: OK volta para "Quem está assistindo?"
        Surface(
            onClick = { Nav.push(Screen.Profiles) },
            modifier = Modifier.fillMaxWidth().height(52.dp).focusMemory("nav:profile"),
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(26.dp)),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = C.fg, contentColor = C.fg, focusedContentColor = C.base),
        ) {
            Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.profileCorner()) { AvatarView(Store.profile, 36.dp) }
                if (open) {
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(Store.profile.name, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Trocar perfil", fontSize = 12.sp, maxLines = 1)
                    }
                }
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
                    containerColor = Color.Transparent, focusedContainerColor = MaterialTheme.colorScheme.primary,
                    contentColor = if (on) C.fg else C.muted, focusedContentColor = MaterialTheme.colorScheme.onPrimary,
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
private fun CatalogTab(tab: Int, c: Boolean) {
    val e = LocalEntry.current
    val rows = when (tab) { 1 -> Rows.movies; 2 -> Rows.series; 3 -> Rows.animes; else -> Rows.home }
    // destaque inicial da aba: o primeiro título da primeira fileira (depois, o cartaz em foco)
    val firstItem = remember(tab) { RowCache.of(rows[0]) }.items.firstOrNull()
    LaunchedEffect(tab, firstItem) { if (firstItem != null) e.hero = firstItem }
    val cont = tab == 0 && Store.history.any { !(it.finished && it.epKey == 0) }
    // recomendações pelo que o perfil assistiu: refeitas quando muda o último título assistido (só na aba Início)
    val recKeys = if (tab == 0) Recs.sources().map { it.ref } else emptyList()
    val recs = remember(recKeys) { if (tab == 0) Recs.rows() else emptyList() }
    Column(Modifier.fillMaxSize()) {
        if (c) HeroInfo(e.hero, Modifier.padding(top = 14.dp).height(276.dp), actions = true, lines = 2)
        else HeroInfo(e.hero, Modifier.padding(top = 12.dp).height(262.dp), actions = true, lines = 2)
        ProvidePivot(if (c) 52.dp else 44.dp) {
            LazyColumn(state = e.list("tab:$tab"), contentPadding = PaddingValues(top = if (c) 18.dp else 4.dp, bottom = 200.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (tab == 0) {
                    item("continue") { ContinueRow() }
                    if (Store.myList.isNotEmpty()) item("mylist") {
                        ItemsRow("Minha lista", Store.myList.map { it.item }, "mylist")
                    }
                }
                if (tab in 1..3) item("cats") { CategoryChips(when (tab) { 1 -> Kind.MOVIE; 2 -> Kind.SERIES; else -> Kind.ANIME }) }
                items(recs.size, key = { recs[it].key }) { i ->
                    CatalogRow(recs[i], first = i == 0 && !cont, onFocus = { e.hero = it }) { open(it) }
                }
                items(rows.size, key = { rows[it].key }) { i ->
                    CatalogRow(rows[i], first = i == 0 && !cont && recs.isEmpty(), onFocus = { e.hero = it }) { open(it) }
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
                        w = 180.dp, h = 101.dp,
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
                    val focus = { (onFocusItem ?: { x -> e.hero = x })(it) }
                    if (Store.settings.ui == "c") TileCard(it, "$key/${it.ref}", onFocus = focus) { open(it) }
                    else PosterCard(it, "$key/${it.ref}", onFocus = focus) { open(it) }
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
// Histórico (como no UniTV): um cartaz por título, com o progresso e até onde assistiu. Filtros por tipo, Editar
// (marcar e apagar) e Limpar tudo. OK continua de onde parou; segurar OK já entra em Editar com o título marcado.

private enum class HistFilter(val label: String) { ALL("Tudo"), MOVIE("Filmes"), SERIES("Séries"), ANIME("Animes") }

/** "Assistido até EP 12", "Assistido até T2 E5", "Assistido 45%". */
private fun watchedText(p: Progress): String = when {
    p.epKey == 0 -> if (p.finished) "Assistido" else if (p.duration > 0) "Assistido ${(p.fraction * 100).toInt()}%" else "Começou a assistir"
    p.item.kind == Kind.ANIME -> "Assistido até EP ${p.episode ?: p.epKey}"
    else -> "Assistido até T${p.season ?: p.epKey / 1000} E${p.episode ?: p.epKey % 1000}"
}

@Composable
internal fun HistoryTab() {
    var filter by remember { mutableStateOf(HistFilter.ALL) }
    var editing by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var confirm by remember { mutableStateOf(false) }
    // o mais recente de cada título
    val all = remember(Store.log) { Store.log.distinctBy { it.item.ref } }
    val list = all.filter {
        when (filter) { HistFilter.ALL -> true; HistFilter.MOVIE -> it.item.kind == Kind.MOVIE; HistFilter.SERIES -> it.item.kind == Kind.SERIES; HistFilter.ANIME -> it.item.kind == Kind.ANIME }
    }
    fun remove(refs: Collection<String>) { Store.removeTitles(refs.toSet()); selected = emptySet(); editing = false }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, top = if (panelEnabled) 6.dp else 30.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!panelEnabled) Text("Histórico", style = MaterialTheme.typography.headlineSmall, color = C.fg)
            Spacer(Modifier.width(24.dp))
            for (f in HistFilter.entries) {
                androidx.tv.material3.FilterChip(selected = filter == f, onClick = { filter = f }, modifier = Modifier.padding(end = 8.dp).focusMemory("hf:${f.name}")) {
                    Text(f.label)
                }
            }
            Spacer(Modifier.weight(1f))
            if (all.isNotEmpty()) {
                if (editing) {
                    androidx.tv.material3.Button(onClick = { if (selected.isNotEmpty()) remove(selected) }, modifier = Modifier.focusMemory("h:del")) {
                        Text(if (selected.isEmpty()) "Marque os títulos" else "Apagar (${selected.size})")
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { selected = if (selected.size == list.size) emptySet() else list.map { it.item.ref }.toSet() }, modifier = Modifier.focusMemory("h:all")) {
                        Text(if (selected.size == list.size && list.isNotEmpty()) "Desmarcar tudo" else "Marcar tudo")
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { editing = false; selected = emptySet() }, modifier = Modifier.focusMemory("h:cancel")) { Text("Cancelar") }
                } else {
                    OutlinedButton(onClick = { editing = true; confirm = false }, modifier = Modifier.focusMemory("h:edit")) { Text("Editar") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { if (confirm) { Store.removeTitles(all.map { it.item.ref }.toSet()); confirm = false } else confirm = true }, modifier = Modifier.focusMemory("h:clear")) {
                        Text(if (confirm) "Apertar de novo para limpar" else "Limpar tudo")
                    }
                }
            }
        }
        if (editing) Text("Aperte OK nos títulos para marcar; depois, Apagar.", Modifier.padding(start = 48.dp), style = MaterialTheme.typography.bodySmall, color = C.muted)
        if (list.isEmpty()) {
            Message(if (all.isEmpty()) "Nada assistido ainda. O que você assistir aparece aqui." else "Nada assistido neste filtro.")
            return@Column
        }
        LazyVerticalGrid(
            GridCells.Adaptive(POSTER_W + 18.dp), Modifier.fillMaxSize(), state = LocalEntry.current.grid("history"),
            contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 18.dp, bottom = 60.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            items(list, key = { it.item.ref }) { p ->
                val ref = p.item.ref
                HistoryCard(p, editing, ref in selected, first = p === list.first(),
                    onClick = { if (editing) selected = if (ref in selected) selected - ref else selected + ref else open(p.item, resume = true) },
                    onLongClick = { editing = true; selected = selected + ref })
            }
        }
    }
}

@Composable
private fun HistoryCard(p: Progress, editing: Boolean, marked: Boolean, first: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    Column(Modifier.width(POSTER_W)) {
        androidx.tv.material3.Card(
            onClick = onClick, onLongClick = onLongClick,
            modifier = Modifier.size(POSTER_W, POSTER_H).glide(12.dp, 1.08f, 3.dp, C.fg).focusMemory("hist:${p.item.ref}", first),
            shape = androidx.tv.material3.CardDefaults.shape(RoundedCornerShape(12.dp)),
            scale = androidx.tv.material3.CardDefaults.scale(focusedScale = 1.08f),
            border = androidx.tv.material3.CardDefaults.border(
                focusedBorder = glideBorder(androidx.tv.material3.Border(androidx.compose.foundation.BorderStroke(3.dp, C.fg), shape = RoundedCornerShape(12.dp))),
            ),
            colors = androidx.tv.material3.CardDefaults.colors(containerColor = C.surface2),
        ) {
            Box(Modifier.fillMaxSize()) {
                if (p.item.poster == null) Text(p.item.title, Modifier.align(Alignment.Center).padding(10.dp), style = MaterialTheme.typography.titleSmall, color = C.fg, maxLines = 4)
                Img(p.item.poster, POSTER_W, POSTER_H, Modifier.fillMaxSize())
                // progresso do que estava assistindo
                val frac = if (p.finished) 1f else p.fraction
                if (frac > 0f) {
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(5.dp).background(Color.Black.copy(alpha = 0.55f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(frac.coerceIn(0.04f, 1f)).background(MaterialTheme.colorScheme.primary))
                    }
                }
                if (editing) {
                    if (marked) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
                    Box(
                        Modifier.align(Alignment.TopEnd).padding(8.dp).size(26.dp).clip(CircleShape)
                            .background(if (marked) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center,
                    ) { if (marked) Text("✓", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Black, fontSize = 15.sp) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(p.item.title, style = MaterialTheme.typography.titleSmall, color = C.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(watchedText(p), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(SimpleDateFormat("dd/MM HH:mm", Locale.US).format(p.updated), style = MaterialTheme.typography.bodySmall, color = C.muted, maxLines = 1)
    }
}
