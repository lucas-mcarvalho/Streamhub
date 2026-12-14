package com.streamhub.anime

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Atualização do app: baixa o APK da release do GitHub (conferindo o SHA-256 quando a release informa) e abre o
 * instalador do Android, que instala por cima mantendo os dados (mesma chave de assinatura).
 */
object Updater {
    @Volatile private var state = JSONObject().put("state", "idle")
    @Volatile private var running = false

    fun status(): JSONObject = state

    private fun file(a: Activity) = File(File(a.cacheDir, "update").apply { mkdirs() }, "StreamHub-Anime.apk")

    /** Baixa em segundo plano; o andamento sai em {@link status}. */
    fun download(a: Activity, args: JSONObject): JSONObject {
        if (running) return state
        running = true
        val url = args.getString("url")
        val sha = args.optString("sha256").lowercase().removePrefix("sha256:").ifBlank { null }
        state = JSONObject().put("state", "downloading").put("done", 0).put("total", args.optLong("size", 0))
        Thread {
            val out = file(a)
            try {
                val call = Net.client.newCall(Request.Builder().url(url).header("User-Agent", Net.USER_AGENT).build())
                call.timeout().timeout(15, TimeUnit.MINUTES)
                val digest = MessageDigest.getInstance("SHA-256")
                call.execute().use { r ->
                    if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
                    val body = r.body!!
                    val total = body.contentLength().takeIf { it > 0 } ?: args.optLong("size", 0)
                    out.outputStream().use { o ->
                        val input = body.byteStream()
                        val buf = ByteArray(128 * 1024)
                        var done = 0L
                        var last = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            o.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            done += n
                            if (done - last > 256 * 1024) { last = done; state = JSONObject().put("state", "downloading").put("done", done).put("total", total) }
                        }
                    }
                }
                val got = digest.digest().joinToString("") { "%02x".format(it) }
                if (sha != null && got != sha) {
                    out.delete()
                    throw IllegalStateException("o arquivo baixado não confere com a release (SHA-256 diferente). Tente de novo.")
                }
                state = JSONObject().put("state", "ready").put("sha256", got)
            } catch (e: Exception) {
                out.delete()
                state = JSONObject().put("state", "error").put("error", e.message ?: e.javaClass.simpleName)
            } finally {
                running = false
            }
        }.start()
        return state
    }

    /**
     * Abre o instalador. No Android 8+, sem a permissão de instalar apps desta origem, abre antes a tela de
     * configuração dela (a pessoa volta e toca em Instalar de novo).
     */
    fun install(a: Activity): JSONObject {
        val f = file(a)
        if (!f.exists()) return JSONObject().put("ok", false).put("error", "Baixe a atualização primeiro")
        if (Build.VERSION.SDK_INT >= 26 && !a.packageManager.canRequestPackageInstalls()) {
            a.runOnUiThread {
                a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.packageName)))
            }
            return JSONObject().put("ok", false).put("permission", true)
        }
        val uri = FileProvider.getUriForFile(a, a.packageName + ".files", f)
        a.runOnUiThread {
            a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        return JSONObject().put("ok", true)
    }

    /** APK de uma atualização já instalada: não precisa ficar ocupando espaço. */
    fun cleanup(a: Activity) {
        File(a.cacheDir, "update").deleteRecursively()
    }
}
