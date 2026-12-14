package com.streamhub.hub

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.focus.FocusDirection
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

/** Campo de texto para o controle remoto: OK abre o teclado da TV. */
@Composable
fun TvTextField(
    value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, password: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text, action: ImeAction = ImeAction.Done, onAction: () -> Unit = {},
    /** para onde vai a seta para baixo (o botão principal do diálogo); sem isso, o item mais perto */
    down: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val fm = LocalFocusManager.current
    val kb = LocalSoftwareKeyboardController.current
    // com a posição do cursor: ←/→ saem do campo quando o cursor já está no começo ou no fim do texto
    var tfv by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (tfv.text != value) tfv = TextFieldValue(value, TextRange(value.length))
    BasicTextField(
        value = tfv, onValueChange = { tfv = it; if (it.text != value) onChange(it.text) }, singleLine = true,
        textStyle = TextStyle(color = C.fg, fontSize = 18.sp), cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = action, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onAny = { onAction(); kb?.hide(); if (down != null) runCatching { down.requestFocus() } else fm.moveFocus(FocusDirection.Down) }),
        // ↑/↓ do controle saem do campo (para o botão de baixo ou o item de cima), fechando o teclado
        modifier = modifier.onFocusChanged { focused = it.isFocused }.onPreviewKeyEvent { ev ->
            val dir = when (ev.key) {
                Key.DirectionDown -> FocusDirection.Down
                Key.DirectionUp -> FocusDirection.Up
                Key.DirectionLeft -> if (tfv.selection.start == 0) FocusDirection.Left else null
                Key.DirectionRight -> if (tfv.selection.end >= tfv.text.length) FocusDirection.Right else null
                else -> null
            }
            if (dir != null && ev.type == KeyEventType.KeyDown) {
                kb?.hide()
                if (dir == FocusDirection.Down && down != null) runCatching { down.requestFocus() } else fm.moveFocus(dir)
                true
            } else false
        },
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (focused) C.surface2 else C.surface)
                    .border(2.dp, if (focused) MaterialTheme.colorScheme.primary else C.line, RoundedCornerShape(12.dp)).padding(horizontal = 18.dp, vertical = 14.dp),
            ) {
                if (value.isEmpty()) Text(placeholder, color = C.muted, fontSize = 18.sp)
                inner()
            }
        },
    )
}

/** O que foi buscado fica guardado enquanto o app está aberto. */
private object SearchState {
    var query by mutableStateOf("")
    var results by mutableStateOf<Map<Kind, List<Item>>>(emptyMap())
    var searched by mutableStateOf("")
    var busy by mutableStateOf(false)
}

@Composable
fun SearchTab() {
    val e = LocalEntry.current
    LaunchedEffect(SearchState.query) {
        val q = SearchState.query.trim()
        if (q.length < 2 || q == SearchState.searched) return@LaunchedEffect
        delay(450)
        SearchState.busy = true
        val got = coroutineScope {
            Kind.entries.map { k -> async { k to runCatching { Rows.search(q, k) }.getOrDefault(emptyList()) } }.awaitAll().toMap()
        }
        SearchState.results = got
        SearchState.searched = q
        SearchState.busy = false
    }
    Column(Modifier.fillMaxSize()) {
        TvTextField(
            SearchState.query, { SearchState.query = it }, "Nome do filme, série ou anime (em português ou no original)",
            Modifier.padding(start = 48.dp, end = 48.dp, top = 20.dp, bottom = 12.dp).fillMaxWidth(0.7f).focusMemory("search", first = true),
            action = ImeAction.Search,
        )
        val r = SearchState.results
        when {
            SearchState.busy && r.isEmpty() -> Message("Buscando…")
            SearchState.searched.isNotEmpty() && r.values.all { it.isEmpty() } -> Message("Nada encontrado para \"${SearchState.searched}\".")
            r.isEmpty() -> Message("Digite e aperte OK no teclado. Filmes e séries vêm do TMDB; animes, da AniList.")
            else -> ProvidePivot(52.dp) {
                LazyColumn(state = e.list("search"), contentPadding = PaddingValues(top = 8.dp, bottom = 200.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    for ((k, title) in listOf(Kind.MOVIE to "Filmes", Kind.SERIES to "Séries", Kind.ANIME to "Animes")) {
                        val list = r[k].orEmpty()
                        if (list.isNotEmpty()) item("s:$k:${SearchState.searched}") { ItemsRow(title, list, "search-$k") }
                    }
                }
            }
        }
    }
}
