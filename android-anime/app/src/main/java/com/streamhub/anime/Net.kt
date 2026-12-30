package com.streamhub.anime

import android.media.MediaMetadataRetriever
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Rede do app: um cliente HTTP só (conexões reaproveitadas, HTTP/2), usado pelo app web e pelo player. */
object Net {
    const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    /** Para o servidor local (torrent): a leitura espera as peças chegarem, sem o limite de 30 s das fontes HTTP. */
    val local: OkHttpClient by lazy { client.newBuilder().readTimeout(5, TimeUnit.MINUTES).retryOnConnectionFailure(true).build() }

    private val running = ConcurrentHashMap<String, LongArray>()
    private val probes = Executors.newCachedThreadPool { r -> Thread(r, "probe").apply { isDaemon = true } }

    private fun request(url: String, headers: JSONObject?): Request.Builder {
        val b = Request.Builder().url(url).header("User-Agent", USER_AGENT)
        headers?.keys()?.forEach { k -> b.header(k, headers.getString(k)) }
        return b
    }

    /** Requisição do app web (sem as travas de CORS do navegador). Devolve {status, body}. */
    fun http(args: JSONObject): JSONObject {
        val method = args.optString("method", "GET")
        val headers = args.optJSONObject("headers")
        val body = if (args.isNull("body")) null else args.optString("body")
        val timeout = args.optLong("timeout", 15000)
        val type = headers?.optString("Content-Type")?.takeIf { it.isNotEmpty() } ?: "application/json"
        val req = request(args.getString("url"), headers)
            .method(method, if (method == "GET") null else (body ?: "").toRequestBody(type.toMediaTypeOrNull()))
            .build()
        val call = client.newCall(req)
        call.timeout().timeout(timeout, TimeUnit.MILLISECONDS)
        call.execute().use { r ->
            return JSONObject().put("status", r.code).put("body", r.body?.string() ?: "")
        }
    }

    /** Uma imagem inteira em base64, para o app web ler os pontos dela sem as travas de CORS. */
    fun image(args: JSONObject): JSONObject {
        client.newCall(request(args.getString("url"), null).build()).execute().use { r ->
            val body = r.body
            if (!r.isSuccessful || body == null) throw java.io.IOException("Imagem: ${r.code}")
            if (body.contentLength() > MAX_IMAGE) throw java.io.IOException("Imagem grande demais")
            return JSONObject().put("data", android.util.Base64.encodeToString(body.bytes(), android.util.Base64.NO_WRAP))
        }
    }
    private const val MAX_IMAGE = 8L shl 20

    /**
     * Teste da fonte: baixa o começo do vídeo por até {@code maxMs} (velocidade e tempo de resposta), tenta ler um
     * trecho do meio (dá para pular?) e lê o próprio vídeo (largura, altura, taxa de bits, duração).
     */
    fun speed(args: JSONObject): JSONObject {
        val id = args.optString("id")
        val url = args.getString("url")
        val headers = args.optJSONObject("headers")
        val maxBytes = args.optLong("maxBytes", 16L shl 20)
        val maxMs = args.optLong("maxMs", 4000)
        val out = JSONObject()
        val probe = if (args.optBoolean("probe", true)) probes.submit<JSONObject?> { probe(url, headers) } else null
        val t0 = System.nanoTime()
        try {
            val call = client.newCall(request(url, headers).header("Range", "bytes=0-").build())
            call.timeout().timeout(maxMs + 15000, TimeUnit.MILLISECONDS)
            call.execute().use { r ->
                val ttfb = (System.nanoTime() - t0) / 1_000_000
                out.put("status", r.code).put("ttfbMs", ttfb).put("ok", r.isSuccessful)
                if (!r.isSuccessful) return out.put("bytes", 0).put("ms", 0).put("ranged", false)
                val total = r.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
                    ?: r.body?.contentLength()?.takeIf { it > 0 && r.code == 200 }
                total?.let { out.put("total", it) }
                out.put("ranged", r.code == 206 || r.header("Accept-Ranges") == "bytes")
                r.header("Content-Type")?.let { out.put("mime", it) }
                val src = r.body!!.byteStream()
                val buf = ByteArray(64 * 1024)
                var bytes = 0L
                val start = System.nanoTime()
                while (bytes < maxBytes && (System.nanoTime() - start) / 1_000_000 < maxMs) {
                    val n = src.read(buf)
                    if (n < 0) break
                    bytes += n
                    if (id.isNotEmpty()) running[id] = longArrayOf(bytes, (System.nanoTime() - start) / 1_000_000)
                }
                out.put("bytes", bytes).put("ms", (System.nanoTime() - start) / 1_000_000)
                if (total != null && total > 8L shl 20 && out.getBoolean("ranged")) out.put("seekOk", seekTest(url, headers, total / 2))
            }
        } catch (e: Exception) {
            out.put("ok", false).put("status", 0).put("error", e.message ?: e.javaClass.simpleName)
                .put("ttfbMs", (System.nanoTime() - t0) / 1_000_000).put("bytes", 0).put("ms", 0).put("ranged", false)
        } finally {
            running.remove(id)
        }
        if (probe != null && out.optBoolean("ok")) {
            try {
                probe.get(8, TimeUnit.SECONDS)?.let { p -> p.keys().forEach { k -> out.put(k, p.get(k)) } }
            } catch (_: TimeoutException) {
                probe.cancel(true)
            } catch (_: Exception) {
            }
        }
        return out
    }

    /** Quanto o teste em andamento já baixou, para a barra da fonte andar com a medição. */
    fun speedProgress(args: JSONObject): JSONObject {
        val now = running[args.optString("id")] ?: return JSONObject()
        return JSONObject().put("bytes", now[0]).put("ms", now[1])
    }

    private fun seekTest(url: String, headers: JSONObject?, at: Long): Boolean = try {
        val call = client.newCall(request(url, headers).header("Range", "bytes=$at-${at + 65535}").build())
        call.timeout().timeout(10, TimeUnit.SECONDS)
        call.execute().use { r -> r.code == 206 && (r.body?.bytes()?.isNotEmpty() == true) }
    } catch (_: Exception) {
        false
    }

    /** Lê o vídeo (o Android baixa só o necessário): tamanho da imagem, taxa de bits e duração reais. */
    private fun probe(url: String, headers: JSONObject?): JSONObject? {
        val r = MediaMetadataRetriever()
        return try {
            val h = HashMap<String, String>()
            h["User-Agent"] = USER_AGENT
            headers?.keys()?.forEach { k -> h[k] = headers.getString(k) }
            r.setDataSource(url, h)
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            var hgt = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = w; w = hgt; hgt = t }
            val o = JSONObject()
            if (w != null && hgt != null && w > 0 && hgt > 0) o.put("width", w).put("height", hgt)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.takeIf { it > 0 }?.let { o.put("bitrate", it) }
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }?.let { o.put("durationMs", it) }
            o
        } catch (_: Exception) {
            null
        } finally {
            try { r.release() } catch (_: Exception) {}
        }
    }
}
