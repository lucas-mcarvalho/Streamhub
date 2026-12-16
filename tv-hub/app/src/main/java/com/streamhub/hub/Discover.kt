package com.streamhub.hub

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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.FilterChip
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

/** "Parecidos" no fim da tela de um filme, série ou anime: o mesmo tema (gêneros em comum; no anime, as recomendações da AniList). */
@Composable
fun SimilarRow(item: Item) {
    var list by remember(item.ref) { mutableStateOf<List<Item>?>(null) }
    // os gêneros chegam com os detalhes (depois da primeira composição): busca de novo quando mudam
    LaunchedEffect(item.ref, item.genres) { list = runCatching { Recs.similar(item) }.getOrDefault(emptyList()) }
    val l = list ?: return
    if (l.isEmpty()) return
    val title = when (item.kind) { Kind.MOVIE -> "Filmes parecidos"; Kind.SERIES -> "Séries parecidas"; Kind.ANIME -> "Animes parecidos" }
    Column {
        Spacer(Modifier.height(20.dp))
        ItemsRow(title, l, "similar") {}
    }
}

private fun kindLabel(kind: Kind) = when (kind) { Kind.MOVIE -> "Filmes"; Kind.SERIES -> "Séries"; Kind.ANIME -> "Animes" }

/** Fileira de categorias no topo das abas Filmes, Séries e Animes: OK abre todos os títulos da categoria. */
@Composable
fun CategoryChips(kind: Kind) {
    val e = LocalEntry.current
    val options = remember(kind) { Rows.genreOptions(kind) }
    Column {
        RowTitle("Explorar por categoria", "para escolher o que assistir")
        LazyRow(state = e.list("cats:$kind"), contentPadding = PaddingValues(horizontal = 48.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(options, key = { it.second }) { (label, value) ->
                FilterChip(selected = false, onClick = { Nav.push(Screen.Category(kind, value)) }, modifier = Modifier.focusMemory("cat:$kind:$value")) { Text(label) }
            }
        }
    }
}

/**
 * Todos os títulos de uma categoria em grade, com a ordem (populares, lançamentos…) e as outras categorias no topo para
 * trocar sem voltar. A grade carrega mais ao chegar perto do fim.
 */
@Composable
fun CategoryScreen(kind: Kind, initial: String) {
    val e = LocalEntry.current
    val options = remember(kind) { Rows.genreOptions(kind) }
    val sorts = remember(kind) { Rows.sortOptions(kind) }
    val genre = e.genre ?: initial
    val sort = e.sort.coerceIn(0, sorts.size - 1)
    val def = remember(kind, genre, sort) { Rows.category(kind, genre, sort) }
    val data = remember(def.key) { RowCache.of(def) }
    LaunchedEffect(def.key) { data.ensure() }
    val grid = e.grid(def.key)
    LaunchedEffect(def.key) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { if (it >= data.items.size - 12) data.more() }
    }
    val label = options.firstOrNull { it.second == genre }?.first ?: genre

    Box(Modifier.fillMaxSize().background(C.base)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, top = 28.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${kindLabel(kind)} · $label", style = MaterialTheme.typography.headlineSmall, color = C.fg)
                Spacer(Modifier.width(24.dp))
                for ((i, s) in sorts.withIndex()) {
                    FilterChip(selected = sort == i, onClick = { e.sort = i }, modifier = Modifier.padding(end = 8.dp).focusMemory("sort:$i")) { Text(s) }
                }
            }
            LazyRow(state = e.list("genres"), contentPadding = PaddingValues(horizontal = 48.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(options, key = { it.second }) { (text, value) ->
                    FilterChip(selected = value == genre, onClick = { e.genre = value }, modifier = Modifier.focusMemory("g:$value", first = value == genre)) { Text(text) }
                }
            }
            when {
                data.items.isEmpty() && data.loading -> Message("Carregando…")
                data.items.isEmpty() && data.error != null -> Message(data.error!!)
                data.items.isEmpty() -> Message("Nada encontrado nesta categoria.")
                else -> LazyVerticalGrid(
                    GridCells.Adaptive(POSTER_W + 18.dp), Modifier.fillMaxSize(), state = grid,
                    contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 18.dp, bottom = 60.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    items(data.items, key = { it.ref }) { PosterCard(it, "cat/${it.ref}") { open(it) } }
                }
            }
        }
    }
}
