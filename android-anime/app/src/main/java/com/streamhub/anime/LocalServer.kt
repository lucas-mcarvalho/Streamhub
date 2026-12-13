package com.streamhub.anime

import android.net.Uri
import java.io.BufferedOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Servidor HTTP só deste aparelho (127.0.0.1), para o player:
 *  - /t/{hash}/{nome}: o vídeo do torrent, com Range, entregue conforme as peças chegam;
 *  - /sub?u={url}&s={ms}: a legenda externa já convertida para WebVTT (codificação corrigida, atraso aplicado).
 */
object LocalServer {
    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "local-http").apply { isDaemon = true } }
    private val ids = AtomicInteger()

    val port: Int get() = ensure().localPort

    @Synchronized
    private fun ensure(): ServerSocket {
        server?.takeIf { !it.isClosed }?.let { return it }
        val s = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        server = s
        Thread({
            while (!s.isClosed) {
                val c = try { s.accept() } catch (_: Exception) { break }
                pool.execute { handle(c) }
            }
        }, "local-http-accept").apply { isDaemon = true }.start()
        return s
    }

    fun torrentUrl(a: Torrents.Active) = "http://127.0.0.1:$port/t/${a.hash}/${Uri.encode(a.name)}"

    fun subtitleUrl(url: String, shiftMs: Long = 0) = "http://127.0.0.1:$port/sub?u=${Uri.encode(url)}" + (if (shiftMs != 0L) "&s=$shiftMs" else "")

    private fun handle(c: Socket) {
        c.use { sock ->
            try {
                sock.soTimeout = 60_000
                val input = sock.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                val requestLine = input.readLine() ?: return
                val headers = HashMap<String, String>()
                while (true) {
                    val l = input.readLine() ?: break
                    if (l.isEmpty()) break
                    val i = l.indexOf(':')
                    if (i > 0) headers[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
                }
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0]
                val uri = Uri.parse("http://x" + parts[1])
                val out = BufferedOutputStream(sock.getOutputStream(), 64 * 1024)
                val path = uri.path ?: ""
                when {
                    path.startsWith("/t/") -> torrent(path, method, headers["range"], out)
                    path == "/sub" -> subtitle(uri, out)
                    else -> respond(out, 404, "text/plain", "não encontrado".toByteArray())
                }
                out.flush()
            } catch (_: SocketException) {
            } catch (_: Exception) {
            }
        }
    }

    private fun respond(out: OutputStream, code: Int, type: String, body: ByteArray) {
        val reason = when (code) { 200 -> "OK"; 404 -> "Not Found"; 416 -> "Range Not Satisfiable"; else -> "Error" }
        out.write("HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(body)
    }

    private fun subtitle(uri: Uri, out: OutputStream) {
        val url = uri.getQueryParameter("u") ?: return respond(out, 404, "text/plain", ByteArray(0))
        val shift = uri.getQueryParameter("s")?.toLongOrNull() ?: 0
        val body = try { Subs.vtt(url, shift) } catch (e: Exception) {
            // legenda que não abre: um WebVTT vazio (com o motivo num comentário) não derruba o vídeo
            "WEBVTT\n\nNOTE não deu para abrir a legenda: ${(e.message ?: e.javaClass.simpleName).replace("-->", "->").replace("\n", " ")}\n\n"
        }
        respond(out, 200, "text/vtt; charset=utf-8", body.toByteArray(Charsets.UTF_8))
    }

    private fun mime(name: String) = when (name.substringAfterLast('.').lowercase()) {
        "mkv" -> "video/x-matroska"; "mp4", "m4v" -> "video/mp4"; "webm" -> "video/webm"; "avi" -> "video/x-msvideo"
        "mov" -> "video/quicktime"; "ts" -> "video/mp2t"; else -> "application/octet-stream"
    }

    private fun torrent(path: String, method: String, range: String?, out: OutputStream) {
        val hash = path.removePrefix("/t/").substringBefore('/')
        val a = Torrents.active?.takeIf { it.hash == hash && !it.closed } ?: return respond(out, 404, "text/plain", ByteArray(0))
        var start = 0L
        var end = a.size - 1
        val partial = range != null && range.startsWith("bytes=")
        if (partial) {
            val r = range!!.removePrefix("bytes=").substringBefore(',')
            val s = r.substringBefore('-').trim()
            val e = r.substringAfter('-').trim()
            if (s.isEmpty()) { start = (a.size - (e.toLongOrNull() ?: 0)).coerceAtLeast(0) }
            else { start = s.toLong(); if (e.isNotEmpty()) end = minOf(e.toLong(), a.size - 1) }
            if (start >= a.size) {
                out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */${a.size}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                return
            }
        }
        val len = end - start + 1
        val head = StringBuilder()
            .append(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            .append("Content-Type: ").append(mime(a.name)).append("\r\n")
            .append("Accept-Ranges: bytes\r\n")
            .append("Content-Length: ").append(len).append("\r\n")
        if (partial) head.append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(a.size).append("\r\n")
        head.append("Connection: close\r\n\r\n")
        out.write(head.toString().toByteArray())
        if (method == "HEAD") return

        val reader = ids.incrementAndGet()
        try {
            var pos = start
            val buf = ByteArray(256 * 1024)
            var file: RandomAccessFile? = null
            try {
                while (pos <= end) {
                    if (!Torrents.waitFor(a, reader, pos)) return
                    if (file == null) {
                        // o arquivo só aparece no disco quando a primeira peça dele é gravada
                        var tries = 0
                        while (!a.path.exists() && tries++ < 100) Thread.sleep(50)
                        file = RandomAccessFile(a.path, "r")
                    }
                    val until = minOf(Torrents.readableUntil(a, pos) - 1, end)
                    file.seek(pos)
                    var left = until - pos + 1
                    while (left > 0) {
                        val n = file.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n <= 0) { if (a.closed) return; Thread.sleep(30); continue }
                        out.write(buf, 0, n)
                        left -= n
                        pos += n
                        a.readers[reader] = pos
                    }
                }
                out.flush()
            } finally {
                file?.close()
            }
        } finally {
            Torrents.readerDone(a, reader)
        }
    }
}
