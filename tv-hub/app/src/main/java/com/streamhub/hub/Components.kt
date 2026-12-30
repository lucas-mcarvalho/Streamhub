package com.streamhub.hub

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------------------------------------------
// Dados das fileiras: ficam guardados enquanto o app está aberto (trocar de aba ou voltar não busca de novo).

@Stable
class RowData(private val def: RowDef) {
    var items by mutableStateOf<List<Item>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var page = 0
    private var done = false

    fun ensure() { if (items.isEmpty() && !loading && error == null) more() }

    /** Próxima página (chamada quando o foco chega perto do fim da fileira). */
    fun more() {
        if (loading || done) return
        loading = true
        RowCache.scope.launch {
            try {
                val got = def.load(page)
                val seen = items.map { it.ref }.toHashSet()
                items = items + got.filter { seen.add(it.ref) }
                page++
                if (got.size < def.pageSize / 2) done = true
            } catch (e: Exception) {
                if (items.isEmpty()) error = Http.friendly(e)
                done = true
            } finally {
                loading = false
            }
        }
    }

    fun retry() { error = null; done = false; ensure() }
}

object RowCache {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val map = HashMap<String, RowData>()
    fun of(def: RowDef) = map.getOrPut(def.key) { RowData(def) }
    fun clear() = map.clear()
}

// ---------------------------------------------------------------------------------------------------------------
// Imagens

/** Imagem no tamanho exato em que aparece (decodifica menos e rola mais leve). */
@Composable
fun Img(url: String?, w: Dp, h: Dp, modifier: Modifier = Modifier, fade: Boolean = false, crop: Boolean = true, alignStart: Boolean = false) {
    if (url == null) return
    val ctx = LocalContext.current
    val d = LocalDensity.current
    val req = remember(url, w, h) {
        ImageRequest.Builder(ctx).data(url)
            .size(with(d) { w.roundToPx() }, with(d) { h.roundToPx() })
            .crossfade(if (fade) 250 else 0)
            .build()
    }
    AsyncImage(req, null, modifier, contentScale = if (crop) ContentScale.Crop else ContentScale.Fit,
        alignment = if (alignStart) Alignment.CenterStart else Alignment.Center)
}

/** A arte de fundo: a nova entra por cima da anterior em 450 ms, só depois de baixada. */
@Composable
internal fun FadingArt(url: String?) {
    val ctx = LocalContext.current
    val d = LocalDensity.current
    val still = reducedMotion()
    // a de baixo (já inteira) e a que está entrando
    var under by remember { mutableStateOf<String?>(null) }
    @Composable
    fun art(u: String, modifier: Modifier, ready: () -> Unit) {
        val req = remember(u) { ImageRequest.Builder(ctx).data(u).size(with(d) { 960.dp.roundToPx() }, with(d) { 540.dp.roundToPx() }).build() }
        AsyncImage(req, null, modifier.fillMaxSize(), contentScale = ContentScale.Crop, onSuccess = { ready() })
    }
    under?.let { key(it) { art(it, Modifier) {} } }
    if (url != null && url != under) key(url) {
        val show = remember { Animatable(0f) }
        var ready by remember { mutableStateOf(false) }
        // trocou no meio do caminho: a que estava entrando passa para baixo, e o fundo não fica preto
        DisposableEffect(Unit) { onDispose { if (ready) under = url } }
        LaunchedEffect(ready) { if (ready) { show.animateTo(1f, Motion.of(if (still) Motion.STILL else Motion.TINT)); under = url } }
        art(url, Modifier.graphicsLayer { alpha = show.value }) { ready = true }
    }
}

val POSTER_W = 124.dp
val POSTER_H = 186.dp
val WIDE_W = 232.dp
val WIDE_H = 130.dp

@Composable
private fun cardBorder(radius: Dp = 12.dp) = CardDefaults.border(
    focusedBorder = glideBorder(Border(BorderStroke(3.dp, MaterialTheme.colorScheme.primary), shape = RoundedCornerShape(radius))),
)

/** Cartaz (2:3). O nome aparece por cima só quando não há imagem. */
@Composable
fun PosterCard(item: Item, focusKey: String, first: Boolean = false, onFocus: () -> Unit = {}, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.size(POSTER_W, POSTER_H).glide(12.dp, 1.08f).focusMemory(focusKey, first).onFocusChanged { if (it.isFocused) onFocus() },
        shape = CardDefaults.shape(RoundedCornerShape(12.dp)),
        scale = CardDefaults.scale(focusedScale = 1.08f),
        border = cardBorder(),
        colors = CardDefaults.colors(containerColor = C.surface2),
    ) {
        Box(Modifier.fillMaxSize()) {
            if (item.poster == null) {
                Text(item.title, Modifier.align(Alignment.Center).padding(10.dp), style = MaterialTheme.typography.titleSmall, color = C.fg, maxLines = 4)
            }
            Img(item.poster, POSTER_W, POSTER_H, Modifier.fillMaxSize())
        }
    }
}

val TILE_W = 190.dp
val TILE_H = 107.dp

/** Cartão 16:9 com o nome por cima (interface C, estilo Netflix). */
@Composable
fun TileCard(item: Item, focusKey: String, first: Boolean = false, onFocus: () -> Unit = {}, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.size(TILE_W, TILE_H).glide(10.dp, 1.08f).focusMemory(focusKey, first).onFocusChanged { if (it.isFocused) onFocus() },
        shape = CardDefaults.shape(RoundedCornerShape(10.dp)),
        scale = CardDefaults.scale(focusedScale = 1.08f),
        border = cardBorder(10.dp),
        colors = CardDefaults.colors(containerColor = C.surface2),
    ) {
        Box(Modifier.fillMaxSize()) {
            Img(item.backdrop ?: item.poster, TILE_W, TILE_H, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.78f))))
            Text(item.title, Modifier.align(Alignment.BottomStart).padding(horizontal = 10.dp, vertical = 8.dp), style = MaterialTheme.typography.titleSmall,
                color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Cartão largo (16:9): continuar assistindo e episódios. */
@Composable
fun WideCard(
    image: String?, title: String, subtitle: String?, focusKey: String, progress: Float = 0f, first: Boolean = false, dim: Boolean = false,
    badge: String? = null, enabled: Boolean = true, onFocus: () -> Unit = {}, onLongClick: (() -> Unit)? = null,
    w: androidx.compose.ui.unit.Dp = WIDE_W, h: androidx.compose.ui.unit.Dp = WIDE_H, onClick: () -> Unit,
) {
    Column(Modifier.width(w)) {
        Card(
            onClick = onClick, onLongClick = onLongClick,
            modifier = Modifier.size(w, h).glide(12.dp, 1.06f).focusMemory(focusKey, first).onFocusChanged { if (it.isFocused) onFocus() },
            shape = CardDefaults.shape(RoundedCornerShape(12.dp)),
            scale = CardDefaults.scale(focusedScale = 1.06f),
            border = cardBorder(),
            colors = CardDefaults.colors(containerColor = C.surface2),
        ) {
            Box(Modifier.fillMaxSize()) {
                if (image == null) Text(title, Modifier.align(Alignment.Center).padding(12.dp), style = MaterialTheme.typography.titleSmall, color = C.muted, maxLines = 2)
                Img(image, w, h, Modifier.fillMaxSize())
                if (dim || !enabled) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
                if (badge != null) Pill(badge, Modifier.align(Alignment.TopEnd).padding(6.dp), Color.Black.copy(alpha = 0.7f), Color.White)
                if (progress > 0f) {
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.3f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0.03f, 1f)).background(MaterialTheme.colorScheme.primary))
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, color = if (dim) C.muted else C.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = C.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Pill(text: String, modifier: Modifier = Modifier, bg: Color = C.surface2, fg: Color = C.fg) {
    Text(
        text, modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp),
        style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1,
    )
}

@Composable
fun RowTitle(text: String, subtitle: String? = null) {
    Row(Modifier.padding(start = 48.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(4.dp).height(16.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.primary))
        Spacer(Modifier.width(9.dp))
        Text(text, style = MaterialTheme.typography.titleMedium, color = C.fg)
        if (subtitle != null) {
            Spacer(Modifier.width(10.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = C.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Uma fileira de cartazes que carrega mais ao chegar perto do fim. Some se o catálogo falhar ou vier vazio. */
@Composable
fun CatalogRow(def: RowDef, first: Boolean, onFocus: (Item) -> Unit, onOpen: (Item) -> Unit) {
    val data = remember(def.key) { RowCache.of(def) }
    LaunchedEffect(def.key) { data.ensure() }
    val items = data.items
    if (items.isEmpty()) {
        if (data.loading) Column { RowTitle(def.title, def.subtitle); Box(Modifier.height(POSTER_H).padding(start = 48.dp)) { Text("Carregando…", color = C.muted) } }
        else if (data.error != null) Column { RowTitle(def.title, def.subtitle); Text(data.error!!, Modifier.padding(start = 48.dp, bottom = 16.dp), color = C.muted, style = MaterialTheme.typography.bodySmall) }
        return
    }
    val e = LocalEntry.current
    Column {
        RowTitle(def.title, def.subtitle)
        ProvidePivot(48.dp) {
            LazyRow(
                state = e.list("row:" + def.key),
                contentPadding = PaddingValues(horizontal = 48.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                itemsIndexed(items, key = { _, it -> it.ref }, contentType = { _, _ -> "poster" }) { i, it ->
                    val focus = { onFocus(it); if (i >= items.size - 6) data.more() }
                    if (cinemaEnabled) CinemaTile(it, "${def.key}/${it.ref}", first = first && i == 0, onFocus = focus) { onOpen(it) }
                    else if (Store.settings.ui == "c") TileCard(it, "${def.key}/${it.ref}", first && i == 0, onFocus = focus) { onOpen(it) }
                    else PosterCard(it, "${def.key}/${it.ref}", first && i == 0, onFocus = focus) { onOpen(it) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Destaque do topo: a arte do título em foco ao fundo e as informações dele.

@Composable
fun Backdrop(url: String?, modifier: Modifier = Modifier) {
    // a arte na tela inteira, escurecida da esquerda (onde ficam os textos) e de baixo (onde ficam as fileiras)
    Box(modifier.fillMaxSize()) {
        FadingArt(url)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
            0f to C.base.copy(alpha = 0.96f), 0.25f to C.base.copy(alpha = 0.86f), 0.5f to C.base.copy(alpha = if (C.light) .86f else .5f), 0.78f to C.base.copy(alpha = if (C.light) .24f else .12f), 1f to Color.Transparent,
        )))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to C.base.copy(alpha = 0.35f), 0.3f to Color.Transparent, 0.55f to C.base.copy(alpha = 0.45f), 0.8f to C.base.copy(alpha = 0.92f), 1f to C.base,
        )))
    }
}

/**
 * Logotipo do título (a arte com o nome, no lugar do texto), dos detalhes do TMDB. Buscado só quando o foco para no
 * cartaz, e guardado: voltar a um título já visto mostra na hora.
 */
object Logos {
    private val known = HashMap<String, String?>()
    fun cached(item: Item): String? = known[item.ref]
    fun isKnown(item: Item) = item.kind == Kind.ANIME || known.containsKey(item.ref)
    suspend fun load(item: Item): String? {
        if (isKnown(item)) return known[item.ref]
        val logo = runCatching { Images.logo(Addons.meta(item.type, item.id).str("logo")) }.getOrNull()
        known[item.ref] = logo
        return logo
    }
}

@Composable
fun rememberLogo(item: Item?): String? {
    var logo by remember(item?.ref) { mutableStateOf(item?.let { Logos.cached(it) }) }
    LaunchedEffect(item?.ref) {
        if (item == null || Logos.isKnown(item)) return@LaunchedEffect
        kotlinx.coroutines.delay(350)
        logo = Logos.load(item)
    }
    return logo
}

@Composable
internal fun rememberSynopsis(item: Item): String? {
    // animes: a sinopse da AniList vem em inglês; a traduzida aparece quando o foco para no cartaz
    val ptKey = item.description?.takeIf { item.kind == Kind.ANIME && Store.settings.translate }?.let { AniList.ptKey(item.id, it) }
    var desc by remember(item.ref, item.description) { mutableStateOf(ptKey?.let { AniList.cachedPt(it) } ?: item.description) }
    LaunchedEffect(item.ref, item.description) {
        val d = item.description
        if (ptKey == null || d == null || AniList.cachedPt(ptKey) != null) return@LaunchedEffect
        kotlinx.coroutines.delay(400)
        AniList.translate(ptKey, d)?.let { desc = it }
    }
    return desc
}

@Composable
fun HeroInfo(item: Item?, modifier: Modifier = Modifier, actions: Boolean = false, lines: Int = 3) {
    Column(modifier.padding(start = 48.dp, end = 48.dp).fillMaxWidth(0.52f), verticalArrangement = Arrangement.Bottom) {
        if (item == null) return@Column
        val logo = if (C.light) null else rememberLogo(item)
        val heading = Modifier.arrive(item.ref, 6.dp)
        if (logo != null) {
            Img(logo, 300.dp, 104.dp, heading.size(300.dp, 104.dp), crop = false, alignStart = true)
        } else {
            Text(item.title, modifier = heading, style = MaterialTheme.typography.displaySmall, color = C.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(10.dp))
        // nota do Rotten Tomatoes ao lado da do IMDb (só com a chave do OMDb em Ajustes)
        var rt by remember(item.ref) { mutableStateOf<String?>(null) }
        LaunchedEffect(item.ref, Store.omdbKey) {
            rt = null
            if (item.kind == Kind.ANIME || !Ratings.on) return@LaunchedEffect
            kotlinx.coroutines.delay(600)
            val imdb = item.id.takeIf { it.startsWith("tt") } ?: runCatching { Addons.meta(item.type, item.id).str("imdb_id") }.getOrNull()
            rt = imdb?.let { Ratings.rottenTomatoes(it) }
        }
        MetaLine(item, rt = rt)
        val desc = rememberSynopsis(item)
        desc?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium, color = C.fg.copy(alpha = 0.85f), maxLines = lines, overflow = TextOverflow.Ellipsis)
        }
        if (actions) {
            Spacer(Modifier.height(14.dp))
            HeroActions(item)
        }
    }
}

@Composable
fun MetaLine(item: Item, extra: List<String> = emptyList(), rt: String? = null) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Pill(when (item.kind) { Kind.MOVIE -> "Filme"; Kind.SERIES -> "Série"; Kind.ANIME -> "Anime" }, bg = MaterialTheme.colorScheme.primary, fg = MaterialTheme.colorScheme.onPrimary)
        item.rating?.let { Text(if (item.kind != Kind.ANIME) "IMDb ★ $it" else "★ $it", color = if (C.light) Color(0xFF885000) else Color(0xFFFACC15), fontWeight = FontWeight.Bold, fontSize = 14.sp) }
        rt?.let { Text("🍅 $it", color = if (C.light) C.bad else Color(0xFFFA5A3C), fontWeight = FontWeight.Bold, fontSize = 14.sp) }
        item.year?.let { Text(it, color = C.muted, fontSize = 14.sp) }
        for (x in extra) Text(x, color = C.muted, fontSize = 14.sp)
        item.extra?.takeIf { it.isNotBlank() }?.let { Text(it, color = C.muted, fontSize = 14.sp) }
        if (item.genres.isNotEmpty()) Text(item.genres.take(3).joinToString(" · "), color = C.muted, fontSize = 14.sp, maxLines = 1)
    }
}

@Composable
fun Message(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = C.muted)
    }
}
