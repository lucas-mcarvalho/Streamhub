package com.streamhub.hub

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

private object SearchState {
    var input by mutableStateOf(KeyboardInput())
    var results by mutableStateOf<List<Item>>(emptyList())
    var searched by mutableStateOf("")
}

@Composable
fun SearchTab() {
    val e = LocalEntry.current
    val query = SearchState.input.text.trim()
    val current = query == SearchState.searched && query.length >= 2
    val results = if (current) SearchState.results else emptyList()
    val first = remember { FocusRequester() }
    val grid = e.grid("search")
    var jump by remember(query) { mutableStateOf(false) }
    LaunchedEffect(query, jump) {
        if (query.length < 2) return@LaunchedEffect
        if (!current) {
            if (!jump) delay(360)
            val found = coroutineScope {
                Kind.entries.map { k -> async { runCatching { Rows.search(query, k) }.getOrDefault(emptyList()) } }.awaitAll()
            }
            // Intercala as categorias para não esconder animes atrás de todos os filmes.
            val mixed = buildList {
                for (index in 0 until found.maxOf { it.size }) for (group in found) group.getOrNull(index)?.let { add(it) }
            }
            SearchState.results = mixed.distinctBy { it.ref }
            SearchState.searched = query
        }
        if ((!current || jump) && SearchState.results.isNotEmpty()) {
            // A grade só é montada depois que chegam os resultados.
            withFrameNanos { }
            grid.scrollToItem(0)
            if (jump) {
                withFrameNanos { }
                runCatching { first.requestFocus() }
            }
        }
        jump = false
    }

    Row(Modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(30.dp)) {
        Column(Modifier.width(319.dp)) {
            TvKeyboard(SearchState.input, { SearchState.input = it }, "Filme, série ou anime") {
                if (query.length >= 2) jump = true
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            when {
                query.length < 2 -> Message("Digite pelo menos duas letras.")
                !current -> Message("Buscando…")
                results.isEmpty() -> Message("Nada encontrado para “$query”.")
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(114.dp), state = grid,
                    contentPadding = PaddingValues(6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    itemsIndexed(results, key = { _, item -> item.ref }) { index, item ->
                        Column {
                            val shape = RoundedCornerShape(8.dp)
                            Card(onClick = { open(item) },
                                modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3)
                                    .then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                                    .glide(8.dp, 1.05f, 2.dp, C.fg).focusMemory("result:${item.ref}"),
                                shape = CardDefaults.shape(shape), scale = CardDefaults.scale(focusedScale = 1.05f),
                                border = CardDefaults.border(focusedBorder = glideBorder(Border(BorderStroke(2.dp, C.fg), shape = shape))),
                                colors = CardDefaults.colors(containerColor = C.surface2)) {
                                Img(item.poster ?: item.backdrop, 156.dp, 234.dp, Modifier.fillMaxSize())
                            }
                            Text(item.title, Modifier.padding(top = 7.dp), color = C.fg, maxLines = 1,
                                style = MaterialTheme.typography.titleSmall, overflow = TextOverflow.Ellipsis)
                            val kind = when (item.kind) { Kind.MOVIE -> "Filme"; Kind.SERIES -> "Série"; Kind.ANIME -> "Anime" }
                            Text(listOfNotNull(kind, item.year).joinToString(" · "), color = C.muted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}
