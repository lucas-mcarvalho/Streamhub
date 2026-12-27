package com.streamhub.hub

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import androidx.tv.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.graphics.luminance
import kotlinx.coroutines.delay

@Immutable
internal class TvPalette(
    val base: Color, val surface: Color, val surface2: Color, val line: Color,
    val fg: Color, val muted: Color, val light: Boolean = false,
) {
    val good = if (light) Color(0xFF087443) else Color(0xFF22C55E)
    val warn = if (light) Color(0xFF8A4900) else Color(0xFFF59E0B)
    val bad = if (light) Color(0xFFB32031) else Color(0xFFEF4444)
    val amoled get() = base == Color.Black
}

private val dark = TvPalette(Color(0xFF081118), Color(0xFF0F1E28), Color(0xFF1A2D39),
    Color(0xFF334A56), Color(0xFFF2F9F8), Color(0xFFA5BAC2))
private val black = TvPalette(Color(0xFF090A0D), Color(0xFF19191D), Color(0xFF303036),
    Color(0xFF414249), Color.White, Color(0xFFCFD0D4))
private val amoled = TvPalette(Color.Black, Color(0xFF0E0E10), Color(0xFF1A1A1E),
    Color(0xFF2C2C32), Color(0xFFF4F4F6), Color(0xFFA8A8B2))
private val light = TvPalette(Color.White, Color(0xFFF5F5F8), Color(0xFFE7E8EF),
    Color(0xFFCACBD6), Color(0xFF16161C), Color(0xFF515160), light = true)

internal fun palette(mode: Background, darkSystem: Boolean): TvPalette = when (mode.resolve(darkSystem)) {
    Background.LIGHT -> light
    Background.AMOLED -> amoled
    Background.BLACK -> black
    else -> dark
}

private val LocalPalette = staticCompositionLocalOf { dark }
internal val C: TvPalette
    @Composable get() = LocalPalette.current

@Immutable
data class Accent(val id: String, val name: String, val color: Color)

val ACCENTS = listOf(
    Accent("menta", "Menta", Color(0xFF3AE1C1)), Accent("ouro", "Ouro", Color(0xFFFFC14C)),
    Accent("vermelho", "Vermelho", Color(0xFFE50914)), Accent("laranja", "Laranja", Color(0xFFF47521)),
    Accent("amarelo", "Amarelo", Color(0xFFEAB308)), Accent("verde", "Verde", Color(0xFF16A34A)),
    Accent("ciano", "Ciano", Color(0xFF06B6D4)), Accent("azul", "Azul", Color(0xFF2563EB)),
    Accent("roxo", "Roxo", Color(0xFF8B48E6)), Accent("rosa", "Rosa", Color(0xFFEC4899)),
)

fun accentOf(id: String) = (ACCENTS.firstOrNull { it.id == id } ?: ACCENTS[0]).color

/** Texto sobre a cor de destaque: preto nas cores claras (amarelo, ciano), branco nas outras. */
fun onAccent(c: Color) = if (0.299 * c.red + 0.587 * c.green + 0.114 * c.blue > 0.65) Color(0xFF111111) else Color.White

@Composable
fun HubTheme(content: @Composable () -> Unit) {
    val settings = Store.settings
    val colors = palette(Background.from(settings.theme, settings.ui), isSystemInDarkTheme())
    // A cor de destaque também serve de texto nos ajustes e precisa contrastar com a superfície.
    val accent = remember(settings.accent, colors) {
        var color = accentOf(settings.accent)
        while (colors.light && color.luminance() > .13f) {
            color = Color(color.red * .9f, color.green * .9f, color.blue * .9f)
        }
        color
    }
    val scheme = if (colors.light) lightColorScheme(
        primary = accent, onPrimary = onAccent(accent), background = colors.base, onBackground = colors.fg,
        surface = colors.surface, onSurface = colors.fg, surfaceVariant = colors.surface2, onSurfaceVariant = colors.muted,
        border = accent, secondary = accent,
        onPrimaryContainer = accent,   // fundo da aba escolhida em foco: o padrão (lilás claro) sumia com o texto
    ) else darkColorScheme(
        primary = accent, onPrimary = onAccent(accent), background = colors.base, onBackground = colors.fg,
        surface = colors.surface, onSurface = colors.fg, surfaceVariant = colors.surface2, onSurfaceVariant = colors.muted,
        border = accent, secondary = accent,
        onPrimaryContainer = accent,   // fundo da aba escolhida em foco: o padrão (lilás claro) sumia com o texto
    )
    val t = Typography()
    val typography = Typography(
        displaySmall = t.displaySmall.copy(fontWeight = FontWeight.Black, fontSize = 34.sp, lineHeight = 38.sp),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.Bold, fontSize = 22.sp),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 17.sp),
        titleSmall = t.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
        bodyMedium = t.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = t.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp),
        labelMedium = t.labelMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 12.sp),
    )
    CompositionLocalProvider(LocalPalette provides colors) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Navegação: uma pilha de telas. Cada tela guarda a rolagem das listas e o item em foco, para voltar exatamente onde
// estava (o foco cai no mesmo cartaz ao apertar Voltar).

sealed interface Screen {
    data object Profiles : Screen
    data object Home : Screen
    data class Title(val item: Item, val resume: Boolean = false) : Screen
    data class Anime(val item: Item, val resume: Boolean = false) : Screen
    data class Sources(val ctx: WatchCtx, val autoAddon: String? = null, val resumeLast: Boolean = false) : Screen
    /** Todos os títulos de uma categoria (gênero) de filmes, séries ou animes. */
    data class Category(val kind: Kind, val genre: String) : Screen
    /** Filmes e séries de um ator ou atriz. */
    data class Person(val name: String, val photo: String?) : Screen
}

class Entry(val screen: Screen) {
    private val lists = HashMap<String, LazyListState>()
    fun list(key: String) = lists.getOrPut(key) { LazyListState() }
    private val grids = HashMap<String, androidx.compose.foundation.lazy.grid.LazyGridState>()
    fun grid(key: String) = grids.getOrPut(key) { androidx.compose.foundation.lazy.grid.LazyGridState() }
    /** item em foco (chave), para devolver o foco ao voltar */
    var focus: String? = null
    var restore = false
    var resumeConsumed = false
    var tab by mutableStateOf(0)
    val panelSelections = androidx.compose.runtime.mutableStateMapOf<Int, String>()
    /** título em destaque no topo (o cartaz em foco) */
    var hero by mutableStateOf<Item?>(null)
    /** tela de categoria: o gênero e a ordem escolhidos agora (ficam ao voltar de um título) */
    var genre by mutableStateOf<String?>(null)
    var sort by mutableStateOf(0)
}

object Nav {
    val stack = mutableStateListOf(Entry(Screen.Home))
    val top get() = stack.last()

    fun push(s: Screen) { stack.add(Entry(s)) }

    /** Troca a tela de cima (ex.: fontes do próximo episódio no lugar das do atual). */
    fun replace(s: Screen) { stack[stack.lastIndex] = Entry(s) }

    fun pop(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        top.restore = true
        return true
    }
}

val LocalEntry = staticCompositionLocalOf { Entry(Screen.Home) }

/**
 * Marca um item focável: guarda que ele estava em foco e, ao voltar para a tela, devolve o foco a ele. {@code first}:
 * o item que recebe o foco quando a tela abre (ou quando o item lembrado não existe mais).
 */
@Composable
fun Modifier.focusMemory(key: String, first: Boolean = false): Modifier {
    val e = LocalEntry.current
    val fr = remember { FocusRequester() }
    if (e.restore && e.focus == key) {
        LaunchedEffect(Unit) {
            delay(30)
            if (runCatching { fr.requestFocus() }.isSuccess) e.restore = false
        }
    } else if (first && (e.focus == null || e.restore)) {
        LaunchedEffect(Unit) {
            // o lembrado tem a vez; se ele não aparecer, o primeiro item fica com o foco
            if (e.restore) delay(350)
            if (e.focus == null || e.restore) { runCatching { fr.requestFocus() }; e.restore = false }
        }
    }
    // hasFocus: num grupo (a fileira de abas), conta o foco em qualquer item dele
    return this.focusRequester(fr).onFocusChanged { if (it.hasFocus) e.focus = key }
}

/** Rolagem que mantém o item em foco numa posição fixa (a fileira em foco sempre na mesma altura, como no Google TV). */
@OptIn(ExperimentalFoundationApi::class)
class Pivot(private val at: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = offset - at
}

/** Listas dentro deste bloco mantêm o item em foco a {@code at} do começo. */
@Composable
fun ProvidePivot(at: androidx.compose.ui.unit.Dp, content: @Composable () -> Unit) {
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { at.toPx() }
    val spec = remember(px) { Pivot(px) }
    @OptIn(ExperimentalFoundationApi::class)
    CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides spec, content = content)
}
