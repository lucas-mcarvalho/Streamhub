package com.streamhub.hub

import com.streamhub.anime.Net
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Requisições dos catálogos e addons. Com {@code ttl}, a resposta fica na memória (e no disco com {@code persist},
 * para a tela inicial abrir na hora mesmo com a internet lenta); pedidos iguais ao mesmo tempo viram um só.
 */
object Http {
    class Failure(message: String) : IOException(message)

    private class Entry(val until: Long, val data: Deferred<String>)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val memory = ConcurrentHashMap<String, Entry>()
    private lateinit var dir: File

    fun init(cacheDir: File) {
        dir = File(cacheDir, "http").apply { mkdirs() }
    }

    suspend fun text(
        url: String, method: String = "GET", body: String? = null, headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 15_000, ttlMs: Long = 0, persist: Boolean = false,
    ): String {
        val key = "$method $url${body ?: ""}"
        val now = System.currentTimeMillis()
        if (ttlMs > 0) {
            memory[key]?.let { if (it.until > now) return it.data.await() }
        }
        val d = scope.async {
            if (persist && ttlMs > 0) readDisk(key)?.let { return@async it }
            val t = fetch(url, method, body, headers, timeoutMs)
            if (persist && ttlMs > 0) writeDisk(key, t, System.currentTimeMillis() + ttlMs)
            t
        }
        if (ttlMs > 0) {
            memory[key] = Entry(now + ttlMs, d)
            d.invokeOnCompletion { e -> if (e != null) memory.remove(key) }
            if (memory.size > 600) memory.entries.removeIf { it.value.until < now }
        }
        return d.await()
    }

    suspend fun json(url: String, timeoutMs: Long = 15_000, ttlMs: Long = 0, persist: Boolean = false, headers: Map<String, String> = emptyMap()): JSONObject {
        val t = text(url, timeoutMs = timeoutMs, ttlMs = ttlMs, persist = persist, headers = headers)
        return try { JSONObject(t) } catch (_: Exception) { throw Failure("Resposta inválida (não é JSON)") }
    }

    suspend fun jsonArray(url: String, timeoutMs: Long = 15_000, ttlMs: Long = 0, headers: Map<String, String> = emptyMap()): JSONArray {
        val t = text(url, timeoutMs = timeoutMs, ttlMs = ttlMs, headers = headers)
        return try { JSONArray(t) } catch (_: Exception) { throw Failure("Resposta inválida (não é JSON)") }
    }

    suspend fun postJson(url: String, body: JSONObject, ttlMs: Long = 0, persist: Boolean = false, timeoutMs: Long = 20_000): JSONObject {
        val t = text(url, "POST", body.toString(), mapOf("Content-Type" to "application/json", "Accept" to "application/json"), timeoutMs, ttlMs, persist)
        return try { JSONObject(t) } catch (_: Exception) { throw Failure("Resposta inválida (não é JSON)") }
    }

    /** Requisição crua (TorBox: o código HTTP importa). Devolve código e corpo. */
    suspend fun raw(url: String, method: String = "GET", body: String? = null, headers: Map<String, String> = emptyMap(), timeoutMs: Long = 20_000): Pair<Int, String> {
        val req = request(url, method, body, headers)
        return call(req, timeoutMs) { r -> r.code to (r.body?.string() ?: "") }
    }

    private suspend fun fetch(url: String, method: String, body: String?, headers: Map<String, String>, timeoutMs: Long): String {
        val req = request(url, method, body, headers)
        return call(req, timeoutMs) { r ->
            if (!r.isSuccessful) throw Failure(error(r.code))
            r.body?.string() ?: ""
        }
    }

    private fun request(url: String, method: String, body: String?, headers: Map<String, String>): Request {
        val b = Request.Builder().url(url).header("User-Agent", Net.USER_AGENT)
        headers.forEach { (k, v) -> b.header(k, v) }
        val type = headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value ?: "application/json"
        b.method(method, if (method == "GET") null else (body ?: "").toRequestBody(type.toMediaTypeOrNull()))
        return b.build()
    }

    /** Chamada que se cancela junto com a tela que pediu. */
    private suspend fun <T> call(req: Request, timeoutMs: Long, read: (Response) -> T): T = suspendCancellableCoroutine { cont ->
        val c = Net.client.newCall(req)
        c.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
        cont.invokeOnCancellation { c.cancel() }
        c.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                cont.resumeWithException(Failure(friendly(e)))
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val v = response.use(read)
                    cont.resume(v)
                } catch (e: Exception) {
                    cont.resumeWithException(if (e is Failure) e else Failure(friendly(e)))
                }
            }
        })
    }

    fun friendly(e: Throwable): String = when (e) {
        is Failure -> e.message ?: "Falha"
        is java.net.UnknownHostException -> "Sem internet (ou o site não existe)"
        is java.net.SocketTimeoutException, is java.io.InterruptedIOException -> "Tempo esgotado"
        is javax.net.ssl.SSLException -> "Falha de conexão segura"
        is java.net.ConnectException -> "O servidor recusou a conexão"
        else -> e.message ?: e.javaClass.simpleName
    }

    private fun error(status: Int) = when {
        status == 404 -> "Não encontrado (404)"
        status == 429 -> "Muitas consultas seguidas: tente daqui a pouco"
        status >= 500 -> "Servidor fora do ar ($status)"
        else -> "HTTP $status"
    }

    // ------------------------------------------------------------------ cache em disco

    private fun file(key: String): File {
        val h = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, h)
    }

    private fun readDisk(key: String): String? = try {
        val f = file(key)
        if (!f.exists()) null else {
            val text = f.readText()
            val nl = text.indexOf('\n')
            val until = text.substring(0, nl).toLong()
            if (until > System.currentTimeMillis()) text.substring(nl + 1) else { f.delete(); null }
        }
    } catch (_: Exception) { null }

    private fun writeDisk(key: String, text: String, until: Long) {
        try {
            if (text.length > 4_000_000) return
            val f = file(key)
            val tmp = File(f.path + ".tmp")
            tmp.writeText("$until\n$text")
            tmp.renameTo(f)
        } catch (_: Exception) { }
    }

    /** Apaga o cache em disco (Ajustes). */
    fun clearDisk() {
        memory.clear()
        dir.listFiles()?.forEach { it.delete() }
    }
}

/** Atalhos para o org.json. */
fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k).ifBlank { null }
fun JSONObject.int(k: String): Int? = if (isNull(k) || !has(k)) null else (opt(k) as? Number)?.toInt() ?: optString(k).toIntOrNull()
fun JSONObject.long(k: String): Long? = if (isNull(k) || !has(k)) null else (opt(k) as? Number)?.toLong() ?: optString(k).toLongOrNull()
fun JSONObject.dbl(k: String): Double? = if (isNull(k) || !has(k)) null else (opt(k) as? Number)?.toDouble() ?: optString(k).toDoubleOrNull()
fun JSONObject.obj(k: String): JSONObject? = optJSONObject(k)
fun JSONObject.arr(k: String): JSONArray? = optJSONArray(k)
fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).mapNotNull { opt(it) as? String }
