package com.streamhub.hub

import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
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
import com.streamhub.anime.Net
import com.streamhub.anime.PlayerActivity
import com.streamhub.anime.Torrents
import com.streamhub.anime.Updater
import kotlinx.coroutines.launch

/** Começo do app: dados guardados, cache de imagens (memória e disco) e o que a TV reproduz. */
class HubApp : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Torrents.init(this)
        if (savedInstanceState == null) Updater.cleanup(this)
        // abre em "Quem está assistindo?" (como nos streamings)
        if (savedInstanceState == null) { Nav.stack.clear(); Nav.stack.add(Entry(Screen.Profiles)) }
        Playback.launcher = { json -> player.launch(Intent(this, PlayerActivity::class.java).putExtra(PlayerActivity.ARGS, json)) }
        // lista de episódios no player: trocar de episódio sem sair dele (a fonte é escolhida aqui, sem a tela de fontes)
        PlayerActivity.switcher = PlayerActivity.EpisodeSwitcher { key, state, report, done -> Playback.switchTo(key, state, report, done) }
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
                // uma tela por vez; Voltar desce a pilha (a tela inicial trata o próprio Voltar)
                BackHandler(Nav.stack.size > 1) { Nav.pop() }
                key(top) {
                    CompositionLocalProvider(LocalEntry provides top) {
                        when (val s = top.screen) {
                            Screen.Profiles -> ProfilesScreen()
                            Screen.Home -> HomeScreen()
                            is Screen.Title -> TitleScreen(s.item, s.resume)
                            is Screen.Anime -> AnimeScreen(s.item, s.resume)
                            is Screen.Sources -> SourcesScreen(s.ctx, s.autoAddon)
                            is Screen.Category -> CategoryScreen(s.kind, s.genre)
                            Screen.Guide -> GuideScreen()
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) Torrents.cancel()
        Playback.launcher = null
        PlayerActivity.switcher = null
        super.onDestroy()
    }
}
