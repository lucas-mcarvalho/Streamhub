package com.streamhub.anime

import android.content.Context
import android.os.StatFs
import org.json.JSONObject
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.swig.settings_pack
import java.io.File
import java.io.RandomAccessFile
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Torrent no próprio celular (libtorrent): baixa só o arquivo do episódio, na ordem em que o vídeo é lido, e o entrega
 * ao player pelo servidor local ({@link LocalServer}) enquanto baixa. Um torrent por vez; ao fechar o player, ele é
 * removido e o arquivo apagado.
 */
object Torrents {
    /** Trackers públicos (o do Nyaa primeiro): sem eles, achar quem compartilha depende só da DHT e demora mais. */
    /** Nome com temporada e episódio ("S02E05", "2x05"). */
    private val SEASON_EP = Regex("(?:S\\d{1,2}[ ._-]?E\\d{1,3}|\\b\\d{1,2}x\\d{2})(?![0-9])", RegexOption.IGNORE_CASE)

    val DEFAULT_TRACKERS = listOf(
        "http://nyaa.tracker.wf:7777/announce",
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://open.demonii.com:1337/announce",
    )
    private val VIDEO = Regex("(?i)\\.(mkv|mp4|m4v|avi|webm|mov|ts)$")

    /** Começo do vídeo que precisa estar baixado antes de abrir o player (e o fim, onde o MKV/MP4 guarda o índice). */
    private const val HEAD_BYTES = 6L shl 20
    private const val TAIL_BYTES = 2L shl 20
    /** Quanto baixar à frente de onde o player está lendo. */
    private const val AHEAD_BYTES = 40L shl 20
    private const val HASH_CHUNK = 64 * 1024

    class Active(
        val hash: String, val th: TorrentHandle, val file: Int, val name: String, val path: File,
        val size: Long, val offset: Long, val pieceLen: Int, val first: Int, val last: Int,
    ) {
        @Volatile var closed = false
        /** Onde cada conexão do player está lendo (posição no arquivo). */
        val readers = ConcurrentHashMap<Int, Long>()
        val deadlined = HashSet<Int>()
        var osHash: String? = null
        fun pieceAt(pos: Long) = ((offset + pos.coerceIn(0, size - 1)) / pieceLen).toInt()
    }

    private lateinit var dir: File
    private var session: SessionManager? = null
    @Volatile var active: Active? = null
        private set
    /** Pedido em andamento: um novo cancela o anterior. */
    private val generation = AtomicInteger()
    @Volatile private var pendingHash: String? = null
    @Volatile private var lastError: String? = null

    fun init(ctx: Context) {
        if (::dir.isInitialized) return
        dir = File(ctx.cacheDir, "torrents")
        // sobras de uma sessão que terminou sem limpar (app fechado à força)
        dir.deleteRecursively()
        dir.mkdirs()
    }

    @Synchronized
    private fun session(): SessionManager {
        session?.let { return it }
        val sp = SettingsPack()
            .connectionsLimit(200)
            .activeDownloads(2)
            .activeSeeds(1)
            .uploadRateLimit(256 * 1024)
            .setBoolean(settings_pack.bool_types.enable_dht.swigValue(), true)
            .setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), true)
            .setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), false)
            .setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), false)
            .setBoolean(settings_pack.bool_types.strict_end_game_mode.swigValue(), false)
            .setInteger(settings_pack.int_types.request_timeout.swigValue(), 10)
            .setInteger(settings_pack.int_types.piece_timeout.swigValue(), 10)
            // quem caiu pode ser chamado de novo logo (o padrão espera 1 min): no streaming, cada participante conta
            .setInteger(settings_pack.int_types.min_reconnect_time.swigValue(), 5)
        val s = SessionManager(false)
        s.start(SessionParams(sp))
        session = s
        Thread(::prioritizer, "torrent-prioridade").apply { isDaemon = true }.start()
        return s
    }

    fun magnet(infoHash: String, trackers: List<String>, name: String?): String {
        val sb = StringBuilder("magnet:?xt=urn:btih:").append(infoHash.lowercase())
        if (!name.isNullOrBlank()) sb.append("&dn=").append(URLEncoder.encode(name, "UTF-8"))
        for (t in LinkedHashSet(trackers + DEFAULT_TRACKERS)) sb.append("&tr=").append(URLEncoder.encode(t, "UTF-8"))
        return sb.toString()
    }

    /** O nome do arquivo é deste episódio? "S01E05", "E05", "Episódio 5", " - 05 ", "[05]", "05v2" (5 não vira 15 nem 1080p). */
    fun isEpisode(name: String, n: Int, season: Int = 0): Boolean {
        // série com temporada conhecida (pacotes "S01-S05"): se o nome diz a temporada, ela tem de bater
        if (season > 0 && SEASON_EP.containsMatchIn(name))
            return Regex("(?:S0*$season[ ._-]?E0*$n(?![0-9])|\\b0*${season}x0*$n(?![0-9]))", RegexOption.IGNORE_CASE).containsMatchIn(name)
        val e = "0*$n(?:v\\d)?"
        return Regex("(?:\\bS\\d{1,2}[ ._-]?E$e(?![0-9])|\\bE(?:p(?:is[oó]dio|isode)?)?[ ._-]*$e(?![0-9])|(?:^|[ ._])-[ ._]*$e(?![0-9])|\\[$e\\]|#$e(?![0-9]))", RegexOption.IGNORE_CASE).containsMatchIn(name)
    }

    /**
     * Começa o torrent e espera os dados dele (lista de arquivos), escolhe o arquivo do episódio e devolve o endereço
     * local para o player. {@code fileIdx}: o arquivo que o addon indicou; senão, pelo nome ou o maior vídeo.
     */
    fun start(args: JSONObject): JSONObject {
        val gen = generation.incrementAndGet()
        stop()
        lastError = null
        // JSON null chega como o texto "null" no optString
        fun str(k: String) = if (args.isNull(k)) null else args.optString(k).ifBlank { null }
        val raw = str("infoHash")?.takeIf { Regex("(?i)^[0-9a-f]{40}$").matches(it) }
        val magnetIn = str("magnet")?.takeIf { it.startsWith("magnet:") }
        val hash = (raw ?: magnetIn?.let { Regex("(?i)btih:([0-9a-f]{40})").find(it)?.groupValues?.get(1) })?.lowercase()
            ?: throw IllegalArgumentException("Fonte de torrent sem identificação")
        val trackers = args.optJSONArray("trackers")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        val magnet = magnetIn?.let { m -> m + trackers.plus(DEFAULT_TRACKERS).joinToString("") { "&tr=" + URLEncoder.encode(it, "UTF-8") } }
            ?: magnet(hash, trackers, str("name"))
        val s = session()
        pendingHash = hash
        // sem "não baixar nada" de início: com tudo desmarcado o libtorrent se dá por terminado e larga os seeders
        // logo que chega a lista de arquivos; o arquivo certo é marcado assim que ela chega
        s.download(magnet, dir, TorrentFlags.SEQUENTIAL_DOWNLOAD)

        // espera a lista de arquivos (vem dos outros participantes)
        val t0 = System.currentTimeMillis()
        val timeout = args.optLong("timeoutMs", 90_000)
        var th: TorrentHandle? = null
        var ti: TorrentInfo? = null
        while (true) {
            if (gen != generation.get()) throw InterruptedException("Cancelado")
            if (th == null) {
                // entra pausado na fila automática do libtorrent: fora dela e já rodando
                th = s.find(Sha1Hash.parseHex(hash))?.takeIf { it.isValid }?.also { it.unsetFlags(TorrentFlags.AUTO_MANAGED); it.resume() }
            }
            if (th != null && th.isValid) {
                val st = th.status()
                if (st.hasMetadata()) { ti = th.torrentFile(); if (ti != null && ti.isValid) break }
            }
            if (System.currentTimeMillis() - t0 > timeout) {
                th?.let { s.remove(it, org.libtorrent4j.SessionHandle.DELETE_FILES) }
                pendingHash = null
                throw IllegalStateException("Ninguém está compartilhando este torrent agora (sem resposta em ${timeout / 1000} s). Escolha outra fonte.")
            }
            Thread.sleep(100)
        }
        val handle = th!!
        val info = ti!!
        val fs = info.files()
        val wantIdx = args.optInt("fileIdx", -1)
        val wantName = (str("filename") ?: "").lowercase()
        val videos = (0 until fs.numFiles()).filter { VIDEO.containsMatchIn(fs.fileName(it)) }
        // números do episódio: nos pacotes de temporada, o "arquivo 0" que o addon manda pode ser outro episódio
        val eps = args.optJSONArray("episodes")?.let { a -> (0 until a.length()).map { a.optInt(it) } }?.filter { it > 0 }.orEmpty()
        val season = args.optInt("season", 0)
        fun isEp(i: Int) = eps.any { isEpisode(fs.fileName(i), it, season) }
        val checkEp = eps.isNotEmpty() && videos.size > 1
        val byName = if (wantName.isBlank()) null else videos.firstOrNull { fs.fileName(it).lowercase() == wantName }
        val file = when {
            byName != null -> byName
            checkEp && wantIdx in videos && isEp(wantIdx) -> wantIdx
            checkEp && videos.any { isEp(it) } -> videos.filter { isEp(it) }.maxBy { fs.fileSize(it) }
            wantIdx in 0 until fs.numFiles() -> wantIdx
            videos.isNotEmpty() -> videos.maxBy { fs.fileSize(it) }
            else -> (0 until fs.numFiles()).maxBy { fs.fileSize(it) }
        }
        val size = fs.fileSize(file)
        val free = StatFs(dir.path).availableBytes
        if (size + (64L shl 20) > free) {
            s.remove(handle, org.libtorrent4j.SessionHandle.DELETE_FILES)
            pendingHash = null
            throw IllegalStateException("Espaço insuficiente: o episódio tem ${gb(size)} e o celular tem ${gb(free)} livres.")
        }
        val prio = Array(fs.numFiles()) { Priority.IGNORE }
        prio[file] = Priority.DEFAULT
        handle.prioritizeFiles(prio)
        handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        val offset = fs.fileOffset(file)
        val pl = info.pieceLength()
        val first = (offset / pl).toInt()
        val last = ((offset + size - 1) / pl).toInt()
        val a = Active(hash, handle, file, fs.fileName(file), File(dir, fs.filePath(file)), size, offset, pl, first, last)
        // começo e fim primeiro: o player lê os dois antes de mostrar a imagem
        var i = 0
        for (p in a.pieceAt(0)..a.pieceAt(HEAD_BYTES)) handle.setPieceDeadline(p, 500 + 200 * i++)
        for (p in a.pieceAt(size - TAIL_BYTES)..last) handle.setPieceDeadline(p, 800)
        synchronized(a.deadlined) { a.deadlined.addAll(a.pieceAt(0)..a.pieceAt(HEAD_BYTES)); a.deadlined.addAll(a.pieceAt(size - TAIL_BYTES)..last) }
        if (gen != generation.get()) { s.remove(handle, org.libtorrent4j.SessionHandle.DELETE_FILES); throw InterruptedException("Cancelado") }
        active = a
        pendingHash = null
        return JSONObject().put("hash", hash).put("name", a.name).put("size", size).put("url", LocalServer.torrentUrl(a))
            .put("files", fs.numFiles())
    }

    /** Situação para a tela: participantes, velocidade, quanto do começo já chegou e se já dá para abrir o player. */
    fun status(): JSONObject {
        val o = JSONObject()
        lastError?.let { o.put("error", it) }
        val a = active
        if (a == null) {
            val h = pendingHash ?: return o.put("state", "idle")
            val th = session?.find(Sha1Hash.parseHex(h))
            val st = th?.takeIf { it.isValid }?.status()
            o.put("state", "metadata").put("peers", st?.numPeers() ?: 0).put("seeds", st?.numSeeds() ?: 0)
                .put("rate", st?.downloadPayloadRate() ?: 0)
            // detalhes para diagnóstico (não aparecem na tela)
            if (st != null) {
                o.put("phase", st.state().name).put("paused", st.flags().and_(TorrentFlags.PAUSED).non_zero())
                st.errorCode()?.takeIf { it.isError }?.let { o.put("lt", it.message) }
            }
            return o
        }
        if (!a.th.isValid) return o.put("state", "idle")
        val st = a.th.status()
        val headPieces = a.pieceAt(0)..a.pieceAt(HEAD_BYTES)
        val tailPieces = a.pieceAt(a.size - TAIL_BYTES)..a.last
        val all = headPieces.toList() + tailPieces.toList()
        val have = all.count { a.th.havePiece(it) }
        val ready = have == all.size
        if (ready && a.osHash == null) a.osHash = runCatching { openSubtitlesHash(a) }.getOrNull()
        val done = a.th.fileProgress(TorrentHandle.PIECE_GRANULARITY).getOrNull(a.file) ?: 0L
        o.put("state", if (ready) "ready" else "buffering").put("peers", st.numPeers()).put("seeds", st.numSeeds())
            .put("rate", st.downloadPayloadRate()).put("buffer", have.toDouble() / all.size)
            .put("done", done).put("size", a.size).put("name", a.name).put("url", LocalServer.torrentUrl(a))
        a.osHash?.let { o.put("videoHash", it).put("videoSize", a.size) }
        return o
    }

    /** Para o torrent e apaga o que foi baixado. */
    @Synchronized
    fun stop() {
        val a = active
        active = null
        pendingHash?.let { h -> session?.find(Sha1Hash.parseHex(h))?.let { if (it.isValid) session?.remove(it, org.libtorrent4j.SessionHandle.DELETE_FILES) } }
        pendingHash = null
        if (a != null) {
            a.closed = true
            try { if (a.th.isValid) session?.remove(a.th, org.libtorrent4j.SessionHandle.DELETE_FILES) } catch (_: Exception) {}
            Thread { Thread.sleep(1500); a.path.parentFile?.takeIf { it != dir && it.startsWith(dir) }?.deleteRecursively(); a.path.delete() }.start()
        }
    }

    /** Fecha só se ainda for este torrent (o player fechando não pode derrubar o do próximo episódio). */
    fun stopHash(hash: String?) {
        if (hash.isNullOrBlank()) return
        if (active?.hash == hash || pendingHash == hash) cancel()
    }

    /** Botão Cancelar: o start() que está esperando desiste e o torrent sai. */
    fun cancel() {
        generation.incrementAndGet()
        stop()
    }

    // ------------------------------------------------------------------ leitura pelo player

    /** Espera a peça que contém {@code pos} chegar. Falso se o torrent foi fechado. */
    fun waitFor(a: Active, reader: Int, pos: Long): Boolean {
        a.readers[reader] = pos
        val piece = a.pieceAt(pos)
        if (a.th.havePiece(piece)) return true
        synchronized(a.deadlined) {
            if (piece !in a.deadlined) { a.th.setPieceDeadline(piece, 0); a.deadlined += piece }
        }
        while (!a.closed) {
            if (a.th.havePiece(piece)) return true
            Thread.sleep(40)
        }
        return false
    }

    /** Bytes disponíveis a partir de {@code pos} até o fim da peça (para ler em blocos sem passar do que já chegou). */
    fun readableUntil(a: Active, pos: Long): Long {
        val piece = a.pieceAt(pos)
        val pieceEnd = (piece + 1L) * a.pieceLen - a.offset
        return minOf(pieceEnd, a.size)
    }

    fun readerDone(a: Active, reader: Int) { a.readers.remove(reader) }

    /**
     * A cada meio segundo, pede com prazo as peças logo à frente de cada leitura do player (o resto segue na ordem do
     * arquivo). Num salto para longe, os prazos antigos são descartados.
     */
    private fun prioritizer() {
        while (true) {
            try {
                Thread.sleep(500)
                val a = active ?: continue
                if (a.closed || !a.th.isValid) continue
                val positions = a.readers.values.toList()
                if (positions.isEmpty()) continue
                val wanted = HashSet<Int>()
                for (pos in positions) {
                    val p0 = a.pieceAt(pos)
                    val p1 = a.pieceAt(pos + AHEAD_BYTES)
                    for (p in p0..p1) wanted += p
                }
                synchronized(a.deadlined) {
                    // salto para longe: os prazos que ficaram para trás (fora do começo e do fim do arquivo) saem
                    val keep = a.pieceAt(0)..a.pieceAt(HEAD_BYTES)
                    val tail = a.pieceAt(a.size - TAIL_BYTES)..a.last
                    val stale = a.deadlined.filter { it !in wanted && it !in keep && it !in tail && !a.th.havePiece(it) }
                    if (stale.size > 8) { for (p in stale) a.th.resetPieceDeadline(p); a.deadlined.removeAll(stale.toSet()) }
                    for (pos in positions) {
                        var i = 0
                        for (p in a.pieceAt(pos)..a.pieceAt(pos + AHEAD_BYTES)) {
                            if (p !in a.deadlined && !a.th.havePiece(p)) { a.th.setPieceDeadline(p, 300 + 150 * i); a.deadlined += p }
                            i++
                        }
                    }
                }
            } catch (_: InterruptedException) {
                return
            } catch (_: Exception) {
            }
        }
    }

    /** Hash do OpenSubtitles (tamanho + soma dos primeiros e últimos 64 KB): acha a legenda feita para este arquivo. */
    private fun openSubtitlesHash(a: Active): String? {
        if (a.size < HASH_CHUNK * 2L) return null
        RandomAccessFile(a.path, "r").use { f ->
            fun sum(at: Long): Long {
                val buf = ByteArray(HASH_CHUNK)
                f.seek(at); f.readFully(buf)
                val b = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
                var s = 0L
                while (b.hasRemaining()) s += b.long
                return s
            }
            return String.format("%016x", a.size + sum(0) + sum(a.size - HASH_CHUNK))
        }
    }

    private fun gb(b: Long) = String.format("%.1f GB", b / 1024.0 / 1024 / 1024).replace('.', ',')
}
