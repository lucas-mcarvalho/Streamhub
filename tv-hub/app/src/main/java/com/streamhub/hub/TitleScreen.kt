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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.launch
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Close
import androidx.tv.material3.IconButton
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.FilterChip
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

// ---------------------------------------------------------------------------------------------------------------
// Esqueleto das telas de detalhes

@Composable
fun DetailScaffold(backdrop: String?, content: LazyListScope.() -> Unit) {
    val panel = panelEnabled
    val page = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(if (panel) C.surface else C.base)) {
        if (panel) {
            Box(Modifier.fillMaxWidth().height(200.dp)) {
                Img(backdrop, 720.dp, 200.dp, Modifier.fillMaxSize(), fade = true)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(C.surface.copy(if (C.light) .88f else .64f), C.surface))))
            }
        } else if (cinemaEnabled) CinemaBackdrop(backdrop) else Backdrop(backdrop)
        // aqui a rolagem é a padrão (só o necessário): o cabeçalho fica inteiro na tela enquanto o foco está nos botões
        LazyColumn(Modifier.focusRequester(page), state = LocalEntry.current.list("detail"), contentPadding = PaddingValues(top = if (panel) 24.dp else 48.dp, bottom = 80.dp), content = content)
        if (panel) IconButton(onClick = { Nav.pop() }, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
            Icon(Icons.Default.Close, "Fechar detalhes")
        }
        MiniVideo(Modifier.align(Alignment.TopEnd), page)
    }
}

@Composable
fun DetailHeader(item: Item, logo: String?, extra: List<String>, description: String?, rt: String? = null, credits: String? = null, buttons: @Composable () -> Unit) {
    // ao voltar o foco para os botões, rola até o topo: senão só o botão aparece e o título e a sinopse ficam cortados
    val list = LocalEntry.current.list("detail")
    val scope = rememberCoroutineScope()
    if (panelEnabled) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp).onFocusChanged {
            if (it.hasFocus) scope.launch { list.animateScrollToItem(0) }
        }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Img(item.poster, 92.dp, 138.dp, Modifier.size(92.dp, 138.dp).clip(RoundedCornerShape(8.dp)))
                Column(Modifier.weight(1f).padding(end = if (Mini.on(LocalEntry.current.screen)) 262.dp else 26.dp)) {
                    Text(item.title, style = MaterialTheme.typography.headlineSmall, color = C.fg,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    MetaLine(item, extra, rt)
                }
            }
            if (!description.isNullOrBlank()) Text(description, Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.bodyMedium, color = C.fg, maxLines = 6, overflow = TextOverflow.Ellipsis)
            if (!credits.isNullOrBlank()) Text(credits, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall,
                color = C.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(vertical = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { buttons() }
        }
        return
    }
    Column(Modifier.onFocusChanged { if (it.hasFocus) scope.launch { kotlinx.coroutines.delay(120); list.animateScrollToItem(0) } }.fillMaxWidth(0.6f).padding(start = 48.dp).heightIn(min = 300.dp)) {
        if (logo != null && !C.light) {
            Img(logo, 360.dp, 110.dp, Modifier.size(360.dp, 110.dp), crop = false, alignStart = true)
        } else {
            Text(item.title, style = MaterialTheme.typography.displaySmall, color = C.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(12.dp))
        MetaLine(item, extra, rt)
        if (description != null) {
            Spacer(Modifier.height(12.dp))
            Text(description, style = MaterialTheme.typography.bodyMedium, color = C.fg.copy(alpha = 0.88f), maxLines = 5, overflow = TextOverflow.Ellipsis)
        }
        if (credits != null) {
            Spacer(Modifier.height(8.dp))
            Text(credits, style = MaterialTheme.typography.bodyMedium, color = C.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { buttons() }
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
fun IconButtonText(icon: ImageVector, text: String, key: String, primary: Boolean = false, first: Boolean = false, onClick: () -> Unit) {
    val m = Modifier.focusMemory(key, first)
    if (primary) Button(onClick = onClick, modifier = m) {
        Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(text)
    } else OutlinedButton(onClick = onClick, modifier = m) {
        Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(text)
    }
}

@Composable
fun ListButton(item: Item) {
    val saved = Store.inList(item.ref)
    IconButtonText(if (saved) Icons.Default.Check else Icons.Default.Add, if (saved) "Na minha lista" else "Minha lista", "list") { Store.toggleList(item) }
}

/** "2h 46min", "166 min" ou 166 → minutos. */
fun runtimeMin(v: Any?): Int? = when (v) {
    is Number -> v.toInt().takeIf { it > 0 }
    is String -> {
        val h = Regex("(\\d+)\\s*h", RegexOption.IGNORE_CASE).find(v)?.groupValues?.get(1)?.toInt()
        val m = Regex("(\\d+)\\s*m", RegexOption.IGNORE_CASE).find(v)?.groupValues?.get(1)?.toInt()
        if (h != null || m != null) ((h ?: 0) * 60 + (m ?: 0)).takeIf { it > 0 } else v.trim().takeWhile { it.isDigit() }.toIntOrNull()?.takeIf { it > 0 }
    }
    else -> null
}

fun dateBr(iso: String?): String? = runCatching {
    val d = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso!!.take(10))!!
    SimpleDateFormat("dd/MM/yyyy", Locale.US).format(d)
}.getOrNull()

// ---------------------------------------------------------------------------------------------------------------
// Filme ou série (catálogo do TMDB)

private class Ep(val id: String, val season: Int, val episode: Int, val title: String?, val thumb: String?, val overview: String?, val released: String?) {
    val key get() = season * 1000 + episode
    val aired get() = released == null || released.take(10) <= today()

    companion object {
        fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(System.currentTimeMillis())
    }
}

@Composable
fun TitleScreen(base: Item, resume: Boolean) {
    var meta by remember { mutableStateOf<JSONObject?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(base.ref) {
        runCatching { Addons.meta(base.type, base.id) }.onSuccess { meta = it }.onFailure { error = Http.friendly(it) }
    }
    val m = meta
    val item = remember(m) {
        if (m == null) base else base.copy(
            backdrop = Images.backdrop(m.str("background")) ?: base.backdrop, poster = Images.poster(m.str("poster")) ?: base.poster,
            description = m.str("description") ?: base.description, genres = m.arr("genres").strings().ifEmpty { base.genres },
            year = m.str("releaseInfo")?.take(4) ?: base.year, rating = m.str("imdbRating")?.toDoubleOrNull()?.let { Fmt.decimal(it) } ?: base.rating,
        )
    }
    val episodes = remember(m) {
        m?.arr("videos").objects().mapNotNull { v ->
            val s = v.int("season") ?: return@mapNotNull null
            val e = v.int("episode") ?: v.int("number") ?: return@mapNotNull null
            Ep(v.optString("id"), s, e, v.str("name") ?: v.str("title"), Images.still(v.str("thumbnail")), v.str("overview") ?: v.str("description"), v.str("released"))
        }.sortedWith(compareBy({ if (it.season == 0) 9999 else it.season }, { it.episode }))
    }
    val cast = remember(m) { castOf(m) }
    val imdb = m?.str("imdb_id") ?: m?.str("id")?.takeIf { it.startsWith("tt") } ?: base.id.takeIf { it.startsWith("tt") }
    // nota do Rotten Tomatoes ao lado da do IMDb (precisa da chave do OMDb em Ajustes)
    var rt by remember(imdb) { mutableStateOf<String?>(null) }
    LaunchedEffect(imdb, Store.omdbKey) { rt = if (base.kind != Kind.ANIME) imdb?.let { Ratings.rottenTomatoes(it) } else null }
    val progress = Store.progressOf(base.ref)
    val watched = Store.watched[base.ref] ?: emptySet()

    // nomes do título (o do catálogo e o dos dados do addon) e a duração: para conferir o nome e a duração das fontes
    val names = listOfNotNull(item.title, m?.str("name")).distinct()
    val runtime = runtimeMin(m?.opt("runtime"))

    fun ctxFor(ep: Ep?): WatchCtx {
        if (ep == null) {
            return WatchCtx(item, Lookup(Kind.MOVIE, listOf("movie"), listOfNotNull(imdb, base.id).distinct(), names, item.year?.toIntOrNull()),
                "Filme", 0, null, null, emptyList(), 0, item.backdrop, runtimeMin = runtime)
        }
        val ids = listOfNotNull(ep.id.takeIf { it.isNotBlank() }, imdb?.let { "$it:${ep.season}:${ep.episode}" }, "${base.id}:${ep.season}:${ep.episode}").distinct()
        val aired = episodes.filter { it.aired && it.season > 0 }
        val briefs = aired.map { EpBrief(it.key, "T${it.season} · E${it.episode}", it.title, it.overview, it.thumb, dateBr(it.released)) }
        val idx = aired.indexOfFirst { it.key == ep.key }
        val nextEp = if (idx >= 0) aired.getOrNull(idx + 1) else null
        return WatchCtx(
            item, Lookup(Kind.SERIES, listOf("series"), ids, names, item.year?.toIntOrNull(), ep.episode, ep.season, ep.episode),
            "T${ep.season} · E${ep.episode}" + (ep.title?.let { " · $it" } ?: ""), ep.key, ep.season, ep.episode, listOf(ep.episode), ep.season,
            ep.thumb ?: item.backdrop, hasNext = nextEp != null, next = { nextEp?.let { ctxFor(it) } },
            episodes = briefs, forEpisode = { k -> aired.firstOrNull { it.key == k }?.let { ctxFor(it) } }, runtimeMin = runtime,
        )
    }

    // o próximo a ver: continua o que parou, ou o seguinte ao último visto
    val nextUp: Ep? = remember(episodes, progress, watched) {
        val aired = episodes.filter { it.aired && it.season > 0 }
        when {
            aired.isEmpty() -> null
            progress != null && progress.epKey > 0 -> {
                val i = aired.indexOfFirst { it.key == progress.epKey }
                if (i < 0) aired.first() else if (progress.finished) aired.getOrNull(i + 1) ?: aired[i] else aired[i]
            }
            else -> aired.firstOrNull { it.key !in watched } ?: aired.first()
        }
    }
    val e = LocalEntry.current
    val series = base.kind == Kind.SERIES
    // "Continuar assistindo": abre direto as fontes do episódio
    LaunchedEffect(m, resume) {
        if (resume && m != null && !e.resumeConsumed) {
            e.resumeConsumed = true
            if (!series) watch(ctxFor(null)) else nextUp?.let { watch(ctxFor(it)) }
        }
    }
    // fontes buscadas de antemão: o próximo episódio ao abrir; o episódio em foco, quando o foco para nele
    var focusedEp by remember { mutableStateOf<Ep?>(null) }
    LaunchedEffect(m, nextUp?.key) { if (m != null) Prefetch.sources(if (!series) ctxFor(null) else nextUp?.let { ctxFor(it) }) }
    LaunchedEffect(focusedEp) { val f = focusedEp ?: return@LaunchedEffect; kotlinx.coroutines.delay(900); if (f.aired) Prefetch.sources(ctxFor(f)) }
    val seasons = episodes.map { it.season }.distinct()
    var season by remember(seasons) { mutableStateOf(nextUp?.season ?: seasons.firstOrNull { it > 0 } ?: seasons.firstOrNull() ?: 1) }

    DetailScaffold(item.backdrop) {
        item("header") {
            DetailHeader(item, Images.logo(m?.str("logo")), listOfNotNull(Fmt.minutes(runtimeMin(m?.opt("runtime"))), m?.str("ageRating")),
                item.description, rt, creditsLine(m)) {
                when {
                    error != null && m == null -> Text("Não deu para abrir: $error", color = C.bad)
                    m == null -> Text("Carregando…", color = C.muted)
                    !series -> {
                        val pos = Store.position(base.ref, 0)
                        IconButtonText(Icons.Default.PlayArrow, if (pos > 5) "Continuar (${Fmt.time(pos)})" else if (progress?.finished == true) "Assistir novamente" else "Assistir", "play", primary = true, first = true) {
                            watch(ctxFor(null))
                        }
                        ListButton(item)
                    }
                    else -> {
                        if (nextUp != null) {
                            val started = progress != null
                            IconButtonText(Icons.Default.PlayArrow, (if (started) "Continuar " else "Assistir ") + "T${nextUp.season}:E${nextUp.episode}", "play", primary = true, first = true) {
                                watch(ctxFor(nextUp))
                            }
                        }
                        ListButton(item)
                    }
                }
            }
        }
        if (m != null && (!series || nextUp != null)) {
            val target = if (series) nextUp else null
            if (hasSavedSource(base.ref, target?.key ?: 0)) item("sources") { ChangeSource { ctxFor(target) } }
        }
        if (series && episodes.isNotEmpty()) {
            item("seasons") {
                LazyRow(state = e.list("seasons"), contentPadding = PaddingValues(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(seasons, key = { it }) { s ->
                        FilterChip(selected = s == season, onClick = { season = s }, modifier = Modifier.focusMemory("season:$s")) {
                            Text(if (s == 0) "Especiais" else "Temporada $s")
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
            if (panelEnabled) {
                items(episodes.filter { it.season == season }, key = { "episode:${it.key}" }) { ep ->
                    val date = dateBr(ep.released)
                    PanelEpisode("ep:${ep.key}", ep.thumb ?: item.backdrop, "${ep.episode}. ${ep.title ?: "Episódio ${ep.episode}"}",
                        ep.overview, if (ep.aired) date.orEmpty() else "Estreia ${date ?: "em breve"}",
                        ep.key in watched, ep.aired, onFocus = { focusedEp = ep }) {
                        if (ep.aired) watch(ctxFor(ep))
                    }
                }
            } else item("episodes:$season") {
                Column {
                    val list = episodes.filter { it.season == season }
                    // sinopse do episódio em foco (ou do próximo a ver), inteira, acima da fileira
                    val shown = focusedEp?.takeIf { it.season == season } ?: list.firstOrNull { it.key == nextUp?.key } ?: list.firstOrNull()
                    if (shown != null) EpisodeInfo(
                        "${shown.episode}. ${shown.title ?: "Episódio ${shown.episode}"}",
                        listOfNotNull(if (!shown.aired) "Estreia em ${dateBr(shown.released) ?: "breve"}" else dateBr(shown.released), if (shown.key in watched) "✓ Visto" else null).joinToString(" · "),
                        shown.overview,
                    )
                    val start = list.indexOfFirst { it.key == nextUp?.key }.coerceAtLeast(0)
                    val state = e.list("eps:$season")
                    LaunchedEffect(season) { if (state.firstVisibleItemIndex == 0 && start > 0) state.scrollToItem(start) }
                    ProvidePivot(48.dp) {
                        LazyRow(state = state, contentPadding = PaddingValues(horizontal = 48.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            itemsIndexed(list, key = { _, it -> it.key }, contentType = { _, _ -> "ep" }) { _, ep ->
                                val pos = Store.position(base.ref, ep.key)
                                val frac = if (progress?.epKey == ep.key && progress.duration > 0) (pos / progress.duration).toFloat() else 0f
                                WideCard(
                                    ep.thumb, "${ep.episode}. ${ep.title ?: "Episódio ${ep.episode}"}",
                                    if (!ep.aired) "Estreia em ${dateBr(ep.released) ?: "breve"}" else dateBr(ep.released),
                                    "ep:${ep.key}", progress = frac, dim = ep.key in watched, badge = if (ep.key in watched) "✓ Visto" else null, enabled = ep.aired,
                                    onFocus = { focusedEp = ep },
                                ) { if (ep.aired) watch(ctxFor(ep)) }
                            }
                        }
                    }
                }
            }
        }
        item("cast") { CastRow(cast) }
        item("similar") { SimilarRow(item) }
        item("pad") { Spacer(Modifier.height(120.dp)) }
    }
}

/** Nome, data e sinopse inteira do episódio em foco (altura fixa: a fileira de baixo não pula ao trocar o foco). */
@Composable
fun EpisodeInfo(title: String, meta: String, overview: String?) {
    Column(Modifier.padding(horizontal = 48.dp).fillMaxWidth(0.7f).height(112.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = C.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.bodySmall, color = C.muted, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Text(overview?.takeIf { it.isNotBlank() } ?: "Sem descrição para este episódio.", style = MaterialTheme.typography.bodyMedium,
            color = C.fg.copy(alpha = if (overview.isNullOrBlank()) 0.5f else 0.85f), maxLines = 4, overflow = TextOverflow.Ellipsis)
    }
}
