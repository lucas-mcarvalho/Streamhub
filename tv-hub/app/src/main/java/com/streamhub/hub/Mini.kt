package com.streamhub.hub

import android.content.Intent
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamhub.anime.PlayerActivity
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * Vídeo na janela: Voltar no player traz a tela do título com o vídeo tocando num canto, para ler a sinopse ou ver o elenco
 * sem parar. OK na janela volta à tela cheia; sair do título (Voltar) fecha o vídeo e guarda onde parou.
 */
object Mini : PlayerActivity.MiniHost {
    var player by mutableStateOf<PlayerActivity?>(null)
        private set
    /** muda a cada vez que o vídeo encolhe: a janela pede o foco */
    var turn by mutableStateOf(0)
        private set
    private var closing = false

    private fun ref(s: Screen) = when (s) { is Screen.Title -> s.item.ref; is Screen.Anime -> s.item.ref; else -> null }

    /** O vídeo da janela é deste título? */
    fun on(s: Screen) = player != null && ref(s) != null && ref(s) == Playback.current?.item?.ref

    override fun shrink(player: PlayerActivity, state: JSONObject): Boolean {
        val ctx = Playback.current ?: return false
        if (Playback.launcher == null) return false   // a tela do app não existe mais
        if (ref(Nav.top.screen) != ctx.item.ref) open(ctx.item)
        Playback.checkpoint(state)
        this.player = player
        turn++
        player.startActivity(Intent(player, HubActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        return true
    }

    fun expand() {
        val p = player ?: return
        p.startActivity(Intent(p, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION))
    }

    override fun expanded() { player = null }

    override fun closed(result: String) {
        player = null
        Playback.closed(result, quiet = closing)
    }

    fun close() {
        val p = player ?: return
        closing = true
        try { p.closeShrunk() } finally { closing = false; player = null }
    }

    /** O título do vídeo não está mais na pilha de telas: fecha. */
    fun check() {
        val mine = Playback.current?.item?.ref
        if (player != null && Nav.stack.none { ref(it.screen) == mine }) close()
    }

    /** Botão Início da TV: pausa e guarda onde parou; ao voltar ao app, continua. */
    fun hidden() { player?.let { it.suspendShrunk(); Playback.checkpoint(it.state()) } }

    private var attached = false
    fun shown() { if (attached) player?.resumeShrunk() }

    fun attach(p: PlayerActivity, view: PlayerView) { attached = true; p.attachWindow(view) }

    fun detach(p: PlayerActivity, view: PlayerView) {
        attached = false
        p.detachWindow(view)
        // foi para outra página (fontes, ator): o ponto certo fica guardado para a próxima fonte
        if (player === p) Playback.checkpoint(p.state())
    }
}

/** A janela, no canto da tela do título. Com a página rolada ela diminui, para não cobrir as fileiras. */
@Composable
fun MiniVideo(modifier: Modifier, page: FocusRequester) {
    val entry = LocalEntry.current
    val p = Mini.player
    val shown = Mini.on(entry.screen)
    // o vídeo acabou com o foco na janela: o foco volta para a página
    LaunchedEffect(shown) {
        if (!shown && entry.focus == "mini") { delay(80); entry.focus = null; runCatching { page.requestFocus() } }
    }
    if (!shown || p == null) return
    val list = entry.list("detail")
    val small by remember(list) { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 160 } }
    val panel = panelEnabled
    val width = when { panel -> 230.dp; small -> 214.dp; else -> 320.dp }
    val context = LocalContext.current
    key(p) {
        val focus = remember { FocusRequester() }
        var focused by remember { mutableStateOf(false) }
        val view = remember {
            PlayerView(context).apply {
                useController = false
                keepScreenOn = true
                isFocusable = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                subtitleView?.visibility = android.view.View.GONE   // pequenas demais para ler
            }
        }
        DisposableEffect(p) { Mini.attach(p, view); onDispose { Mini.detach(p, view) } }
        LaunchedEffect(Mini.turn) {
            // depois de a tela devolver o foco ao item de antes
            delay(450)
            list.scrollToItem(0)
            runCatching { focus.requestFocus() }
        }
        Column(modifier.padding(top = if (panel || small) 24.dp else 48.dp, end = if (panel) 56.dp else if (small) 24.dp else 48.dp).width(width)) {
            Box(Modifier.size(width, width * 9 / 16).focusRequester(focus)
                .onFocusChanged { focused = it.isFocused; if (it.isFocused) entry.focus = "mini" }
                .border(3.dp, if (focused) MaterialTheme.colorScheme.primary else Color.White.copy(.25f))
                // a página ocupa a tela toda, então a busca de foco não a vê "ao lado" da janela: ← e ↓ voltam para ela aqui
                .onPreviewKeyEvent {
                    val out = it.key == Key.DirectionLeft || it.key == Key.DirectionDown
                    if (out && it.type == KeyEventType.KeyDown) runCatching { page.requestFocus() }
                    out
                }
                .clickable { Mini.expand() }.padding(3.dp).background(Color.Black)) {
                AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
            }
            if (!small && !panel) {
                Column(Modifier.fillMaxWidth().background(C.surface.copy(.85f)).padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text("▶ " + (Playback.current?.label ?: ""), style = MaterialTheme.typography.labelMedium, color = C.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("OK: tela cheia  ·  Voltar: parar", style = MaterialTheme.typography.bodySmall, color = C.muted, maxLines = 1)
                }
            }
        }
    }
}
