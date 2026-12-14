package com.streamhub.hub

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Tab
import androidx.tv.material3.TabRow
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

private val TABS = listOf("Início", "Filmes", "Séries", "Animes", "Buscar", "Minha lista", "Ajustes")

fun open(item: Item, resume: Boolean = false) =
    Nav.push(if (item.kind == Kind.ANIME) Screen.Anime(item, resume) else Screen.Title(item, resume))

@Composable
fun HomeScreen() {
    val e = LocalEntry.current
    val tabFocus = remember { FocusRequester() }
    var inContent by remember { mutableStateOf(false) }
    val activity = LocalContext.current as Activity

    // Voltar: do conteúdo para as abas; das abas para o Início; do Início, sai
    BackHandler {
        when {
            inContent -> runCatching { tabFocus.requestFocus() }
            e.tab != 0 -> e.tab = 0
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
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("StreamHub", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Black, fontSize = 22.sp)
                Spacer(Modifier.width(28.dp))
                // focusRestorer: ao voltar para as abas, o foco cai na aba atual (e não na primeira)
                TabRow(selectedTabIndex = e.tab, modifier = Modifier.focusRequester(tabFocus).focusRestorer().focusMemory("tabs", first = true)) {
                    TABS.forEachIndexed { i, t ->
                        Tab(selected = e.tab == i, onFocus = { e.tab = i }) {
                            Text(t, Modifier.padding(horizontal = 14.dp, vertical = 6.dp), fontSize = 15.sp)
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (Updates.state is Updates.State.Available) Pill("Atualização disponível", bg = MaterialTheme.colorScheme.primary, fg = MaterialTheme.colorScheme.onPrimary)
            }
            Box(Modifier.weight(1f).fillMaxWidth().onFocusChanged { inContent = it.hasFocus }) {
                when (e.tab) {
                    0, 1, 2, 3 -> CatalogTab(e.tab)
                    4 -> SearchTab()
                    5 -> MyListTab()
                    else -> SettingsTab()
                }
            }
        }
    }
}

@Composable
private fun CatalogTab(tab: Int) {
    val e = LocalEntry.current
    val rows = when (tab) { 1 -> Rows.movies; 2 -> Rows.series; 3 -> Rows.animes; else -> Rows.home }
    // destaque inicial da aba: o primeiro título da primeira fileira (depois, o cartaz em foco)
    val firstItem = remember(tab) { RowCache.of(rows[0]) }.items.firstOrNull()
    LaunchedEffect(tab, firstItem) { if (firstItem != null) e.hero = firstItem }
    Column(Modifier.fillMaxSize()) {
        HeroInfo(e.hero, Modifier.padding(top = 16.dp).height(150.dp))
        ProvidePivot(52.dp) {
            LazyColumn(state = e.list("tab:$tab"), contentPadding = PaddingValues(top = 8.dp, bottom = 200.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (tab == 0) {
                    item("continue") { ContinueRow() }
                    if (Store.myList.isNotEmpty()) item("mylist") {
                        ItemsRow("Minha lista", Store.myList.map { it.item }, "mylist")
                    }
                }
                items(rows, key = { it.key }) { def ->
                    CatalogRow(def, first = false, onFocus = { e.hero = it }) { open(it) }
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
                        "cont:${p.item.ref}", progress = if (p.finished) 0f else p.fraction,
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
        GridCells.Adaptive(POSTER_W + 14.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 24.dp, bottom = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        items(list, key = { it.item.ref }) { s -> PosterCard(s.item, "grid/${s.item.ref}") { open(s.item) } }
    }
}
