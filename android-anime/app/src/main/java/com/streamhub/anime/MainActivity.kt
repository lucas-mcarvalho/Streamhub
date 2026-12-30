package com.streamhub.anime

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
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
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebResourceErrorCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Tela principal: o app (React, em assets/www) roda num WebView servido como https://appassets.androidplatform.net.
 * O JavaScript chama o Android pela ponte {@link Bridge} (window.Native): requisições, teste da fonte, player e tema.
 */
class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private lateinit var root: FrameLayout
    /** a abertura, enquanto está na tela */
    @Volatile private var opening: Opening? = null
    private val prefs by lazy { getSharedPreferences("theme", MODE_PRIVATE) }

    private val player = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val json = r.data?.getStringExtra(PlayerActivity.RESULT) ?: return@registerForActivityResult
        js("window.__playerClosed && window.__playerClosed(${JSONObject.quote(json)})")
    }

    // telas do Android que o backup abre (escolher arquivo, permissão): quem pediu espera a resposta em [ask]
    private val answers = LinkedBlockingQueue<Result<Any?>>()
    private val openBackup = registerForActivityResult(OpenBackup()) { answers.offer(Result.success(it)) }
    private val storage = registerForActivityResult(ActivityResultContracts.RequestPermission()) { answers.offer(Result.success(it)) }

    /** Abre uma tela do Android e espera a resposta. Chamar fora da thread da tela. */
    private fun ask(launch: () -> Unit): Any? = synchronized(answers) {
        answers.clear()
        runOnUiThread { runCatching(launch).onFailure { answers.offer(Result.failure(Backup.Failure("Este aparelho não tem um seletor de arquivos."))) } }
        answers.poll(10, TimeUnit.MINUTES)?.getOrThrow()
    }

    fun pickBackup() = ask { openBackup.launch(arrayOf("*/*")) } as Uri?
    fun askStorage() { ask { storage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) } }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        Torrents.init(this)
        if (savedInstanceState == null) Updater.cleanup(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val base = prefs.getInt("base", Color.parseColor("#101013"))
        root = FrameLayout(this).apply { setBackgroundColor(base) }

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
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceErrorCompat) {
                    if (request.isForMainFrame) opening?.failed = true
                }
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
        val stage = FrameLayout(this).apply { addView(root, FrameLayout.LayoutParams(-1, -1)) }
        if (OpeningRule.shows(savedInstanceState != null, inMemory)) opening = openingOf()?.also { stage.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        setContentView(stage)
        bars()
        // a tela do sistema sai e a abertura continua do mesmo ponto; sem abertura, ela só sai
        splash.setOnExitAnimationListener { system ->
            val o = opening
            if (o == null) system.remove()
            else {
                val icon = runCatching { system.iconView }.getOrNull()?.takeIf { it.width > 0 }
                val at = IntArray(2).also { a -> icon?.getLocationInWindow(a) }
                o.begin(icon?.let { RectF(at[0].toFloat(), at[1].toFloat(), at[0] + it.width.toFloat(), at[1] + it.height.toFloat()) })
                o.postOnAnimation { system.remove(); bars() }
            }
            bars()
        }
        // aparelhos que não avisam da saída da tela do sistema
        opening?.let { it.postDelayed({ it.begin(null) }, 700) }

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
                    // como o Android faz desde a versão 12: o app fica na memória e volta na hora
                    if (handled != "true" && !moveTaskToBack(true)) finish()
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

    /** Ao sair do app, o app web manda os dados para a cópia automática (operação backup.auto). */
    override fun onStop() {
        super.onStop()
        js("window.__backup && window.__backup()")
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
        player.launch(Intent(this, PlayerActivity::class.java).putExtra(PlayerActivity.ARGS, json)
            .putExtra(PlayerActivity.PORTRAIT, resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT))
    }

    fun applyTheme(dark: Boolean, accent: Int, base: Int) = runOnUiThread {
        prefs.edit().putBoolean("dark", dark).putInt("accent", accent).putInt("base", base).apply()
        root.setBackgroundColor(base)
        web.setBackgroundColor(base)
        bars()
    }

    private fun openingOf(): Opening? {
        val name = packageManager.getActivityInfo(componentName, PackageManager.GET_META_DATA).metaData?.getString("opening")
        return Opening.of(name, this, prefs.getInt("accent", if (name == "filmes") 0xFFFFC14C.toInt() else 0xFF3AE1C1.toInt()))?.apply {
            onReveal = { js("window.__reveal && window.__reveal()") }
            onEnd = {
                (parent as? FrameLayout)?.removeView(this)
                opening = null
                inMemory = true
                bars()
                js("window.__opened && window.__opened()")
            }
        }
    }

    /** A primeira tela do app web está desenhada. Devolve se há uma abertura saindo da frente dela. */
    fun screenReady(): Boolean { val o = opening ?: return false; o.ready = true; return true }
    fun loading(text: String) = runOnUiThread { opening?.label = text }

    /** As barras do sistema: transparentes sobre a abertura, depois na cor do app. */
    private fun bars() {
        if (opening == null) applyBars(prefs.getBoolean("dark", true), prefs.getInt("base", Color.parseColor("#101013")))
        else applyBars(true, Color.TRANSPARENT)
    }

    companion object {
        /** a abertura já passou neste processo */
        private var inMemory = false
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

/** Abre o seletor de arquivos já em Documentos/StreamHub, onde fica a cópia automática. */
private class OpenBackup : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent = super.createIntent(context, input).putExtra(
        DocumentsContract.EXTRA_INITIAL_URI,
        DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents/${Backup.FOLDER}"),
    )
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
                    "image" -> true to Net.image(args).toString()
                    "speed" -> true to Net.speed(args).toString()
                    "speed.progress" -> true to Net.speedProgress(args).toString()
                    "torrent.start" -> true to Torrents.start(args).toString()
                    "torrent.status" -> true to Torrents.status().toString()
                    // com hash, só aquele torrent (um pedido antigo não derruba o novo)
                    "torrent.stop" -> { if (args.isNull("hash") || args.optString("hash").isBlank()) Torrents.cancel() else Torrents.stopHash(args.optString("hash").lowercase()); true to "{}" }
                    "update.download" -> true to Updater.download(a, args).toString()
                    "update.status" -> true to Updater.status().toString()
                    "update.install" -> true to Updater.install(a).toString()
                    "backup.auto" -> { Backup.autoSave(a, args.getJSONObject("data")); true to "{}" }
                    // pergunta só uma vez por instalação
                    "backup.permission" -> { if (Backup.takePermissionPrompt(a)) a.askStorage(); true to "{}" }
                    // a pessoa pode fechar o seletor sem escolher: a resposta vem sem "data"
                    "backup.open" -> true to (a.pickBackup()?.let { uri -> Backup.read(a, uri).also { Backup.adopt(a, uri) } } ?: JSONObject()).toString()
                    // dando certo, o Android fecha o app antes da resposta
                    "data.wipe" -> { Backup.wipe(a); true to "{}" }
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

    /** Primeira tela desenhada; true: a abertura começa a sair (window.__reveal e, no fim, window.__opened). */
    @JavascriptInterface
    fun ready(): Boolean = a.screenReady()

    /** O que o app está carregando, para a espera longa da abertura. */
    @JavascriptInterface
    fun loading(text: String) = a.loading(text)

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
