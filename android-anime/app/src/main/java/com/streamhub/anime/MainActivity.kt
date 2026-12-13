package com.streamhub.anime

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Tela principal: o app (React, em assets/www) roda num WebView servido como https://appassets.androidplatform.net.
 * O JavaScript chama o Android pela ponte {@link Bridge} (window.Native): requisições, teste da fonte, player e tema.
 */
class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private lateinit var root: FrameLayout
    private val prefs by lazy { getSharedPreferences("theme", MODE_PRIVATE) }

    private val player = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val json = r.data?.getStringExtra(PlayerActivity.RESULT) ?: return@registerForActivityResult
        js("window.__playerClosed && window.__playerClosed(${JSONObject.quote(json)})")
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Torrents.init(this)
        if (savedInstanceState == null) Updater.cleanup(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val base = prefs.getInt("base", Color.parseColor("#101013"))
        root = FrameLayout(this).apply { setBackgroundColor(base) }
        applyBars(prefs.getBoolean("dark", true), base)

        // só nas versões de teste (debug): inspecionar o app web pelo Chrome
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) WebView.setWebContentsDebuggingEnabled(true)
        val assets = WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        web = WebView(this).apply {
            setBackgroundColor(base)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            settings.mediaPlaybackRequiresUserGesture = false
            settings.textZoom = 100
            overScrollMode = WebView.OVER_SCROLL_NEVER
            webChromeClient = WebChromeClient()   // confirm() e alert() do app
            webViewClient = object : WebViewClientCompat() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = assets.shouldInterceptRequest(request.url)
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val u = request.url
                    if (u.host == "appassets.androidplatform.net") return false
                    openUrl(u.toString())
                    return true
                }
            }
            addJavascriptInterface(Bridge(this@MainActivity), "Native")
        }
        root.addView(web, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        // o conteúdo fica entre a barra de status e a de navegação (e acima do teclado)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            WindowInsetsCompat.CONSUMED
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                web.evaluateJavascript("window.__nativeBack ? window.__nativeBack() : false") { handled ->
                    if (handled != "true") finish()
                }
            }
        })

        if (savedInstanceState != null) web.restoreState(savedInstanceState)
        else web.loadUrl("https://appassets.androidplatform.net/assets/www/index.html")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onDestroy() {
        if (isFinishing) Torrents.cancel()
        web.destroy()
        super.onDestroy()
    }

    fun js(code: String) = runOnUiThread { if (!isDestroyed) web.evaluateJavascript(code, null) }

    fun openUrl(url: String) = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: Exception) {
        Toast.makeText(this, "Nenhum app abre este link", Toast.LENGTH_SHORT).show()
    }

    fun play(json: String) = runOnUiThread {
        player.launch(Intent(this, PlayerActivity::class.java).putExtra(PlayerActivity.ARGS, json))
    }

    fun applyTheme(dark: Boolean, accent: Int, base: Int) = runOnUiThread {
        prefs.edit().putBoolean("dark", dark).putInt("accent", accent).putInt("base", base).apply()
        root.setBackgroundColor(base)
        web.setBackgroundColor(base)
        applyBars(dark, base)
    }

    @Suppress("DEPRECATION")
    private fun applyBars(dark: Boolean, base: Int) {
        window.statusBarColor = base
        window.navigationBarColor = base
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
}

/** window.Native no JavaScript. Os métodos rodam fora da thread da tela; as respostas voltam por __nativeDone. */
class Bridge(private val a: MainActivity) {
    // o início de um torrent espera até 90 s: um pool que cresce, para não travar as outras requisições
    private val pool = Executors.newCachedThreadPool()

    @JavascriptInterface
    fun request(id: String, json: String) {
        pool.execute {
            val (ok, data) = try {
                val args = JSONObject(json)
                when (args.getString("op")) {
                    "http" -> true to Net.http(args).toString()
                    "speed" -> true to Net.speed(args).toString()
                    "torrent.start" -> true to Torrents.start(args).toString()
                    "torrent.status" -> true to Torrents.status().toString()
                    // com hash, só aquele torrent (um pedido antigo não derruba o novo)
                    "torrent.stop" -> { if (args.isNull("hash") || args.optString("hash").isBlank()) Torrents.cancel() else Torrents.stopHash(args.optString("hash").lowercase()); true to "{}" }
                    "update.download" -> true to Updater.download(a, args).toString()
                    "update.status" -> true to Updater.status().toString()
                    "update.install" -> true to Updater.install(a).toString()
                    else -> false to "Operação desconhecida"
                }
            } catch (e: Exception) {
                false to (when (e) {
                    is InterruptedException -> "Cancelado"
                    is java.net.UnknownHostException -> "Sem internet (ou o site não existe)"
                    is java.net.SocketTimeoutException, is java.io.InterruptedIOException -> "Tempo esgotado"
                    is javax.net.ssl.SSLException -> "Falha de conexão segura"
                    is java.net.ConnectException -> "O servidor recusou a conexão"
                    else -> e.message ?: e.javaClass.simpleName
                })
            }
            a.js("window.__nativeDone && window.__nativeDone(${JSONObject.quote(id)}, $ok, ${JSONObject.quote(data)})")
        }
    }

    @JavascriptInterface
    fun play(json: String) = a.play(json)

    @JavascriptInterface
    fun setTheme(dark: Boolean, accent: String, background: String) {
        try { a.applyTheme(dark, Color.parseColor(accent), Color.parseColor(background)) } catch (_: Exception) {}
    }

    @JavascriptInterface
    fun toast(message: String) = a.runOnUiThread { Toast.makeText(a, message, Toast.LENGTH_SHORT).show() }

    @JavascriptInterface
    fun openUrl(url: String) = a.runOnUiThread { a.openUrl(url) }

    @JavascriptInterface
    fun version(): String = try {
        a.packageManager.getPackageInfo(a.packageName, 0).versionName ?: ""
    } catch (_: Exception) { "" }
}
