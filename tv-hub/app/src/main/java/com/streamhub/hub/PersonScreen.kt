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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.tv.material3.FilterChip
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject

/** Filmografia pelo catálogo do TMDB: a busca dele também procura pelo nome de quem atua. */
object People {
    private val EXTRAS = Regex("document[aá]rio|\\btalk\\b|reality|\\bnews\\b|not[ií]cias", RegexOption.IGNORE_CASE)

    /**
     * Os títulos em que a pessoa está no elenco, os mais novos primeiro; documentários e programas de entrevista vão para o
     * fim. {@code strict}: tira os que só têm o nome no título (nas séries o elenco vem só com os fixos, então lá ficam).
     */
    fun credits(metas: List<JSONObject>, name: String, strict: Boolean): List<JSONObject> {
        val wanted = Addons.norm(name)
        fun inCast(m: JSONObject) = castOf(m).any { Addons.norm(it.name) == wanted }
        fun year(m: JSONObject) = m.optString("releaseInfo").take(4).toIntOrNull() ?: 0
        return metas.filter { it.str("poster") != null && year(it) > 0 && (!strict || inCast(it)) }
            .sortedWith(compareBy<JSONObject> { m -> if (m.arr("genres").strings().any { EXTRAS.containsMatchIn(it) }) 2 else if (inCast(m)) 0 else 1 }
                .thenByDescending { year(it) })
    }

    suspend fun load(name: String, kind: Kind): List<Item> {
        val type = if (kind == Kind.MOVIE) "movie" else "series"
        val (a, c) = Addons.active(Kind.MOVIE).sortedBy { if (it.url == Addons.TMDB_URL) 0 else 1 }
            .firstNotNullOfOrNull { a -> a.catalogs.firstOrNull { it.type == type && it.searchable }?.let { a to it } }
            ?: throw Http.Failure("Falta um addon de catálogo com busca (o do TMDB): veja Ajustes → Addons")
        // a primeira busca de um nome pode demorar no servidor do catálogo; a segunda já o encontra pronto
        val metas = runCatching { Addons.catalog(a, c, search = name) }.getOrElse { if (it is CancellationException) throw it; Addons.catalog(a, c, search = name) }
        return credits(metas, name, kind == Kind.MOVIE).mapNotNull { Item.fromMeta(it, type) }.distinctBy { it.ref }
    }
}

/** Os filmes e as séries de um ator ou atriz: abre pelo elenco, na tela do título. */
@Composable
fun PersonScreen(name: String, photo: String?) {
    val e = LocalEntry.current
    var movies by remember(name) { mutableStateOf<List<Item>?>(null) }
    var series by remember(name) { mutableStateOf<List<Item>?>(null) }
    var error by remember(name) { mutableStateOf<String?>(null) }
    LaunchedEffect(name) {
        coroutineScope {
            val s = async { runCatching { People.load(name, Kind.SERIES) } }
            runCatching { People.load(name, Kind.MOVIE) }.onSuccess { movies = it }.onFailure { error = Http.friendly(it); movies = emptyList() }
            s.await().onSuccess { series = it }.onFailure { error = error ?: Http.friendly(it); series = emptyList() }
        }
    }
    val tab = e.tab
    val items = if (tab == 0) movies else series
    Box(Modifier.fillMaxSize().background(C.base)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, top = 28.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(84.dp).clip(CircleShape).background(C.surface2), contentAlignment = Alignment.Center) {
                    Text(name.firstOrNull()?.uppercase() ?: "?", style = MaterialTheme.typography.headlineMedium, color = C.muted)
                    Img(photo, 84.dp, 84.dp, Modifier.fillMaxSize())
                }
                Spacer(Modifier.width(20.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(name, style = MaterialTheme.typography.headlineSmall, color = C.fg, maxLines = 1)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for ((i, label) in listOf("Filmes" to movies, "Séries" to series).withIndex()) {
                            FilterChip(selected = tab == i, onClick = { e.tab = i }, modifier = Modifier.focusMemory("person:$i", first = i == 0)) {
                                Text(label.first + (label.second?.let { " (${it.size})" } ?: ""))
                            }
                        }
                    }
                }
            }
            when {
                items == null -> Message("Procurando os títulos de $name…")
                items.isEmpty() -> Message(error ?: "Nenhum título encontrado.")
                else -> LazyVerticalGrid(
                    GridCells.Adaptive(POSTER_W + 18.dp), Modifier.fillMaxSize(), state = e.grid("person:$tab"),
                    contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 18.dp, bottom = 60.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    itemsIndexed(items, key = { _, it -> it.ref }) { _, it -> PosterCard(it, "person/${it.ref}") { open(it) } }
                }
            }
        }
    }
}
