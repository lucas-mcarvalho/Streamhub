package com.streamhub.hub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.FilterChip
import androidx.tv.material3.Text


@Composable
fun AnimeScreen(base: Item, resume: Boolean) {
    val id = base.id.toInt()
    var a by remember { mutableStateOf<AniList.Anime?>(null) }
    var map by remember { mutableStateOf<AniList.Mapping?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var synopsis by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(id) {
        runCatching { AniList.details(id) }.onSuccess { a = it }.onFailure { error = Http.friendly(it) }
    }
    LaunchedEffect(id) { map = AniList.mapping(id) }
    // sinopse em português: a já traduzida na hora; senão traduz (Google, MyMemory); sem tradução, a do TMDB
    LaunchedEffect(a, map) {
        val an0 = a ?: return@LaunchedEffect
        val d = an0.description
        if (!Store.settings.translate) { synopsis = d; return@LaunchedEffect }
        val key = d?.let { AniList.ptKey(id.toString(), it) }
        key?.let { k -> AniList.cachedPt(k)?.let { synopsis = it; return@LaunchedEffect } }
        if (synopsis == null) synopsis = d
        val pt = (if (d != null && key != null) AniList.translate(key, d) else null) ?: map?.let { AniList.tmdbSynopsis(an0, it) }
        if (pt != null) synopsis = pt
    }
    val an = a
    val m = map
    val item = an?.item() ?: base
    val total = if (an == null || an.movie) 0 else maxOf(an.released, m?.episodes?.keys?.maxOrNull() ?: 0).let { k ->
        if (an.released > 0) an.released else k.takeIf { it > 0 } ?: an.episodes ?: 0
    }
    val progress = Store.progressOf(base.ref)
    val watched = Store.watched[base.ref] ?: emptySet()
    val nextUp = when {
        progress == null || progress.episode == null -> 1
        progress.finished -> minOf(if (total > 0) total else progress.episode + 1, progress.episode + 1)
        else -> progress.episode
    }

    fun ctxFor(ep: Int?): WatchCtx? {
        val anime = an ?: return null
        val mp = m ?: return null
        val info = ep?.let { mp.episodes[it] }
        val titles = listOfNotNull(anime.romaji, anime.title)
        // lista do player: os episódios em volta deste (no One Piece seriam mais de mil)
        val briefs = if (ep == null) emptyList() else ((ep - 40).coerceAtLeast(1)..minOf(total, ep + 80)).map { n ->
            val x = mp.episodes[n]
            EpBrief(n, "Episódio $n", x?.title, x?.overview, x?.image ?: anime.banner ?: item.backdrop, dateBr(x?.airDate))
        }
        return WatchCtx(
            item,
            Lookup(Kind.ANIME, if (anime.movie) listOf("movie", "anime") else listOf("series", "anime"), AniList.videoIds(anime, mp, ep), titles, anime.year,
                ep, info?.season, info?.episode, info?.absolute),
            if (ep == null) "Filme" else "Episódio $ep" + (info?.title?.let { " · $it" } ?: ""),
            ep ?: 0, info?.season, ep,
            // número do arquivo nos pacotes: o desta entrada e o absoluto. O da temporada ("15" no S22E15) só nas séries
            // curtas: no One Piece, ele escolheria o "One Piece - 015" de um pacote com todos os episódios
            listOfNotNull(ep, info?.absolute, info?.episode?.takeIf { (info.absolute ?: 0) <= 200 }).distinct(), 0, info?.image ?: item.backdrop,
            mal = anime.idMal ?: mp.mal, hasNext = ep != null && ep < total, next = { ep?.let { ctxFor(it + 1) } },
            episodes = briefs, forEpisode = { k -> if (k in 1..total) ctxFor(k) else null },
        )
    }

    val e = LocalEntry.current
    LaunchedEffect(an, m, resume) {
        if (resume && an != null && m != null && !e.resumeConsumed) {
            e.resumeConsumed = true
            ctxFor(if (an.movie) null else nextUp)?.let { watch(it) }
        }
    }
    // blocos de 50 episódios; nas séries enormes (One Piece), de 100
    val PAGE = if (total > 300) 100 else 50
    var range by remember(PAGE) { mutableStateOf((nextUp - 1) / PAGE) }
    // fontes buscadas de antemão: o próximo episódio ao abrir; o episódio em foco, quando o foco para nele
    var focusedEp by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(an, m, nextUp) { if (an != null && m != null) Prefetch.sources(ctxFor(if (an.movie) null else nextUp)) }
    LaunchedEffect(focusedEp) { val f = focusedEp ?: return@LaunchedEffect; kotlinx.coroutines.delay(900); Prefetch.sources(ctxFor(f)) }

    DetailScaffold(item.backdrop) {
        item("header") {
            DetailHeader(item, null, listOfNotNull(an?.studio, an?.duration?.let { "$it min" }, if (total > 0) "$total episódios" else null), synopsis ?: item.description) {
                when {
                    error != null && an == null -> Text("Não deu para abrir: $error", color = C.bad)
                    an == null || m == null -> Text("Carregando…", color = C.muted)
                    an.movie -> {
                        val pos = Store.position(base.ref, 0)
                        IconButtonText(Icons.Default.PlayArrow, if (pos > 5) "Continuar (${Fmt.time(pos)})" else if (progress?.finished == true) "Assistir novamente" else "Assistir", "play", primary = true, first = true) {
                            ctxFor(null)?.let { watch(it) }
                        }
                        ListButton(item)
                    }
                    else -> {
                        if (total > 0) IconButtonText(Icons.Default.PlayArrow, (if (progress != null) "Continuar " else "Assistir ") + "episódio $nextUp", "play", primary = true, first = true) {
                            ctxFor(nextUp)?.let { watch(it) }
                        }
                        ListButton(item)
                    }
                }
            }
        }
        if (an != null && m != null && (an.movie || total > 0) && hasSavedSource(base.ref, if (an.movie) 0 else nextUp)) {
            item("sources") { ChangeSource { ctxFor(if (an.movie) null else nextUp) } }
        }
        if (an != null && m != null && total > 0) {
            if (total > PAGE) item("ranges") {
                val pages = (total + PAGE - 1) / PAGE
                LazyRow(state = e.list("ranges"), contentPadding = PaddingValues(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items((0 until pages).toList(), key = { it }) { p ->
                        FilterChip(selected = p == range, onClick = { range = p }, modifier = Modifier.focusMemory("range:$p")) {
                            Text("${p * PAGE + 1}–${minOf(total, (p + 1) * PAGE)}")
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
            if (panelEnabled) {
                val numbers = (range * PAGE + 1)..minOf(total, (range + 1) * PAGE)
                items(numbers.toList(), key = { "episode:$it" }) { n ->
                    val info = m.episodes[n]
                    PanelEpisode("ep:$n", info?.image ?: an.banner ?: item.backdrop,
                        "$n. ${info?.title ?: "Episódio $n"}", info?.overview,
                        info?.runtime?.let { "$it min" } ?: dateBr(info?.airDate).orEmpty(),
                        n in watched, onFocus = { focusedEp = n }) {
                        ctxFor(n)?.let { watch(it) }
                    }
                }
            } else item("episodes:$range") {
                Column {
                    val list = ((range * PAGE + 1)..minOf(total, (range + 1) * PAGE)).toList()
                    val shownEp = focusedEp?.takeIf { it in list } ?: nextUp.takeIf { it in list } ?: list.first()
                    val si = m.episodes[shownEp]
                    EpisodeInfo("$shownEp. ${si?.title ?: "Episódio $shownEp"}",
                        listOfNotNull(dateBr(si?.airDate), si?.runtime?.let { "$it min" }, if (shownEp in watched) "✓ Visto" else null).joinToString(" · "), si?.overview)
                    val state = e.list("eps:$range")
                    LaunchedEffect(range) { val i = list.indexOf(nextUp); if (state.firstVisibleItemIndex == 0 && i > 0) state.scrollToItem(i) }
                    ProvidePivot(48.dp) {
                        LazyRow(state = state, contentPadding = PaddingValues(horizontal = 48.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            items(list, key = { it }, contentType = { "ep" }) { n ->
                                val info = m.episodes[n]
                                val pos = Store.position(base.ref, n)
                                val frac = if (progress?.epKey == n && progress.duration > 0) (pos / progress.duration).toFloat() else 0f
                                WideCard(
                                    info?.image ?: an.banner ?: item.backdrop, "$n. ${info?.title ?: "Episódio $n"}",
                                    listOfNotNull(dateBr(info?.airDate), info?.runtime?.let { "$it min" }).joinToString(" · ").ifBlank { null },
                                    "ep:$n", progress = frac, dim = n in watched, badge = if (n in watched) "✓ Visto" else null,
                                    onFocus = { focusedEp = n },
                                ) { ctxFor(n)?.let { watch(it) } }
                            }
                        }
                    }
                }
            }
        }
        val rel = an?.relations.orEmpty()
        if (rel.isNotEmpty()) item("relations") {
            Column {
                Spacer(Modifier.height(20.dp))
                RowTitle("Relacionados")
                LazyRow(state = e.list("rel"), contentPadding = PaddingValues(horizontal = 48.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(rel, key = { it.second.id }) { (type, x) ->
                        Column {
                            PosterCard(x.item(), "rel:${x.id}") { Nav.push(Screen.Anime(x.item())) }
                            Text(AniList.RELATION_PT[type] ?: type, color = C.muted, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }
            }
        }
        item("similar") { SimilarRow(item) }
        item("pad") { Spacer(Modifier.height(120.dp)) }
    }
}
