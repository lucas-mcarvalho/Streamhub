package com.streamhub.hub

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import kotlinx.coroutines.delay

/** O campo é um botão. Sem criar uma conexão com o IME, o Android não abre o teclado do sistema. */
@Composable
fun TvTextField(
    value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    password: Boolean = false, uri: Boolean = false, down: FocusRequester? = null, limit: Int = 4096,
) {
    var opened by remember { mutableStateOf(false) }
    var advance by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    Surface(onClick = { opened = true }, modifier = modifier.focusRequester(field).onPreviewKeyEvent {
        if (down != null && it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown) {
            runCatching { down.requestFocus() }.isSuccess
        } else false
    }, shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.015f),
        colors = ClickableSurfaceDefaults.colors(containerColor = C.surface2, contentColor = C.fg,
            focusedContainerColor = C.fg, focusedContentColor = C.base)) {
        Text(if (value.isBlank()) placeholder else if (password) "•".repeat(value.length.coerceAtMost(24)) else value,
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp), fontSize = 16.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
    if (opened) {
        var draft by remember { mutableStateOf(KeyboardInput(value)) }
        TvDialog(placeholder, onClose = { opened = false }) {
            TvKeyboard(draft, { draft = it }, placeholder, password, uri, limit, search = false) {
                onChange(draft.text)
                opened = false
                advance = true
            }
        }
    }
    LaunchedEffect(advance) {
        if (advance) {
            delay(60)
            runCatching { (down ?: field).requestFocus() }
            advance = false
        }
    }
}

@Composable
private fun PadKey(label: String, modifier: Modifier, selected: Boolean = false, action: Boolean = false,
                   letter: Boolean = false, click: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Surface(onClick = click, modifier = modifier.height(34.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.075f),
        colors = ClickableSurfaceDefaults.colors(containerColor = when {
            action -> accent
            selected -> accent.copy(.26f)
            letter -> C.surface
            else -> C.surface2
        }, contentColor = if (action) MaterialTheme.colorScheme.onPrimary else C.fg,
            focusedContainerColor = C.fg, focusedContentColor = C.base)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(label, fontWeight = FontWeight.SemiBold, fontSize = if (letter) 17.sp else 13.sp, maxLines = 1)
        }
    }
}

@Composable
internal fun TvKeyboard(
    input: KeyboardInput, update: (KeyboardInput) -> Unit, placeholder: String, password: Boolean = false,
    uri: Boolean = false, limit: Int = 100, search: Boolean = true, submit: () -> Unit,
) {
    var page by remember { mutableStateOf(KeyPage.LETTERS) }
    var upper by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val first = remember { FocusRequester() }
    val entry = LocalEntry.current
    val restoring = remember { entry.restore }
    LaunchedEffect(Unit) {
        if (!search || !restoring) {
            delay(50)
            runCatching { first.requestFocus() }
        }
    }
    // Teclas rápidas chegam antes da próxima composição: cada uma parte do último texto, e não do que está na tela.
    val latest = remember { arrayOf(input) }
    SideEffect { latest[0] = input }
    fun edit(change: (KeyboardInput) -> KeyboardInput) { latest[0] = change(latest[0]); update(latest[0]) }
    fun insert(s: String) = edit { it.put(s, limit) }
    val gap = Arrangement.spacedBy(5.dp)
    Column(Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
        // Teclados físicos também funcionam. Setas e OK continuam com a navegação da TV.
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.Backspace -> edit { it.erase() }
            Key.Enter, Key.NumPadEnter, Key.DirectionCenter -> return@onPreviewKeyEvent false
            else -> {
                val code = event.nativeKeyEvent.unicodeChar
                if (code < 32 || !Character.isValidCodePoint(code)) return@onPreviewKeyEvent false
                insert(String(Character.toChars(code)))
            }
        }
        true
    }, verticalArrangement = gap) {
        val display = if (password) "•".repeat(input.text.length) else input.text
        val radius = if (search) 16 else 29
        val lead = display.take(input.cursor).takeLast(radius)
        val trail = display.drop(input.cursor).take(8)
        val cursorColor = MaterialTheme.colorScheme.primary
        Text(buildAnnotatedString {
            if (lead.length < input.cursor) append("…")
            append(lead)
            withStyle(SpanStyle(color = cursorColor, fontWeight = FontWeight.Bold)) { append("│") }
            append(if (display.isEmpty()) placeholder else trail)
            if (input.cursor + trail.length < display.length) append("…")
        }, Modifier.fillMaxWidth().padding(bottom = 7.dp).background(C.surface2, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp), color = if (display.isBlank()) C.muted else C.fg,
            maxLines = 1, fontSize = 16.sp, overflow = TextOverflow.Ellipsis)
        repeat(5) { row ->
            Row(horizontalArrangement = gap) {
                repeat(8) { col ->
                    val n = row * 8 + col
                    val value = page.keys[n].let { if (upper) it.uppercase() else it.toString() }
                    val m = Modifier.weight(1f).then(if (n == 0) Modifier.focusRequester(first) else Modifier)
                    PadKey(value, if (search) m.focusMemory("kb:$n", first = n == 0) else m,
                        letter = true) { insert(value) }
                }
            }
        }
        Row(horizontalArrangement = gap) {
            PadKey("Aa", Modifier.weight(1f), selected = upper) { upper = !upper }
            PadKey(if (page == KeyPage.ACCENTS) "ABC" else "ÁÇ", Modifier.weight(1f), selected = page == KeyPage.ACCENTS) {
                page = if (page == KeyPage.ACCENTS) KeyPage.LETTERS else KeyPage.ACCENTS
            }
            PadKey(if (page == KeyPage.SIGNS) "ABC" else "#+=", Modifier.weight(1f), selected = page == KeyPage.SIGNS) {
                page = if (page == KeyPage.SIGNS) KeyPage.LETTERS else KeyPage.SIGNS
            }
            PadKey("←", Modifier.weight(1f)) { edit { it.move(-1) } }
            PadKey("→", Modifier.weight(1f)) { edit { it.move(1) } }
            PadKey("Apagar", Modifier.weight(1.65f)) { edit { it.erase() } }
        }
        if (uri) Row(horizontalArrangement = gap) {
            for (part in listOf("https://", "http://", ".com", "/manifest.json")) {
                PadKey(part, Modifier.weight(if (part.length > 9) 1.5f else 1f)) { insert(part) }
            }
        }
        Row(horizontalArrangement = gap) {
            PadKey("Limpar", Modifier.weight(1f)) { edit { KeyboardInput() } }
            PadKey("Espaço", Modifier.weight(1.25f)) { insert(" ") }
            if (!search) PadKey("Colar", Modifier.weight(1f)) { clipboard.getText()?.text?.let { insert(it) } }
            PadKey(if (search) "Buscar" else "Pronto", Modifier.weight(1.25f), action = true, click = submit)
        }
    }
}
