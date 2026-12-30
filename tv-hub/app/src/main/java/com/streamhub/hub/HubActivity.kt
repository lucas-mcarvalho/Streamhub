package com.streamhub.hub

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.key
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.streamhub.anime.Backup
import com.streamhub.anime.Net
import com.streamhub.anime.OpeningRule
import com.streamhub.anime.PlayerActivity
import com.streamhub.anime.Torrents
import com.streamhub.anime.Updater
import kotlinx.coroutines.launch

/** Começo do app: dados guardados, cache de imagens (memória e disco) e o que a TV reproduz. */
class HubApp : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        AvatarImages.init(this)
        Addons.init(this)
        Http.init(cacheDir)
        Device.init(this)
        Updates.current = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "0"
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { Net.client })) }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.25).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(300L * 1024 * 1024).build() }
        .build()
}

class HubActivity : ComponentActivity() {
    private val player = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        Playback.closed(r.data?.getStringExtra(PlayerActivity.RESULT))
    }

    private val storage = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** a abertura (Opening.kt) está na tela */
    private var opening by mutableStateOf(false)
    private val ok = OkGuard()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android 10 e anteriores: a cópia automática precisa da permissão de armazenamento (pede uma vez, com algo para salvar)
        if (HubBackup.hasData(Store.snapshot()) && Backup.takePermissionPrompt(this)) storage.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        Torrents.init(this)
        if (savedInstanceState == null) Updater.cleanup(this)
        // abre em "Quem está assistindo?" (como nos streamings)
        if (savedInstanceState == null) { Nav.stack.clear(); Nav.stack.add(Entry(Screen.Profiles)) }
        opening = OpeningRule.shows(savedInstanceState != null, inMemory)
        Playback.launcher = { json -> player.launch(Intent(this, PlayerActivity::class.java).putExtra(PlayerActivity.ARGS, json)) }
        // lista de episódios no player: trocar de episódio sem sair dele (a fonte é escolhida aqui, sem a tela de fontes)
        PlayerActivity.switcher = PlayerActivity.EpisodeSwitcher { key, state, report, done -> Playback.switchTo(key, state, report, done) }
        PlayerActivity.sources = Playback.sources
        PlayerActivity.miniHost = Mini
        lifecycleScope.launch { runCatching { Addons.installDefaults() } }
        lifecycleScope.launch { Updates.check() }
        // tela cheia: sem barra de status nem de navegação (as TVs não têm; algumas TV boxes genéricas mostram)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        setContent {
            HubTheme {
                val top = Nav.top
                // saiu do título do vídeo que está na janela: ele para
                LaunchedEffect(Nav.stack.size, top) { Mini.check() }
                // uma tela por vez; Voltar desce a pilha (a tela inicial trata o próprio Voltar)
                BackHandler(Nav.stack.size > 1) { Nav.pop() }
                val modal = panelEnabled && (top.screen is Screen.Title || top.screen is Screen.Anime)
                val home = if (modal) Nav.stack.lastOrNull { it.screen == Screen.Home } else null
                val page = home ?: top
                GlideLayer { key(page) { HubPage(page) } }
                if (opening) TvOpening { opening = false; inMemory = true }
                if (home != null) key(top) {
                    Dialog(onDismissRequest = { Nav.pop() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                        Box(Modifier.fillMaxSize(.79f).arrive(top).clip(RoundedCornerShape(18.dp))) {
                            HubPage(top)
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        Mini.shown()
    }

    /** Teclas de mídia do controle com o vídeo na janela. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode in CONFIRM && ok.swallows(opening, event.action == KeyEvent.ACTION_DOWN, event.repeatCount)) return true
        val media = event.keyCode in listOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE)
        val p = Mini.player
        if (!media || p == null) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) p.togglePlay()
        return true
    }

    /** Ao sair (ou abrir o player), os dados vão para a cópia em Documentos/StreamHub. */
    override fun onStop() {
        super.onStop()
        Mini.hidden()
        HubBackup.autoSave(applicationContext)
    }

    companion object {
        /** a abertura já passou neste processo */
        private var inMemory = false
        private val CONFIRM = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A)
    }

    override fun onDestroy() {
        Mini.close()
        if (isFinishing) Torrents.cancel()
        Playback.launcher = null
        PlayerActivity.switcher = null
        PlayerActivity.sources = null
        PlayerActivity.miniHost = null
        super.onDestroy()
    }
}

@Composable
private fun HubPage(entry: Entry) {
    CompositionLocalProvider(LocalEntry provides entry) {
        when (val s = entry.screen) {
            Screen.Profiles -> ProfilesScreen()
            Screen.Home -> HomeScreen()
            is Screen.Title -> TitleScreen(s.item, s.resume)
            is Screen.Anime -> AnimeScreen(s.item, s.resume)
            is Screen.Sources -> SourcesScreen(s.ctx, s.autoAddon, s.resumeLast)
            is Screen.Category -> CategoryScreen(s.kind, s.genre)
            is Screen.Person -> PersonScreen(s.name, s.photo)
        }
    }
}
