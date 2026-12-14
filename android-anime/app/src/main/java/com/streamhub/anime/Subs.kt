package com.streamhub.anime

import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/**
 * Legendas externas, como no StreamHub do servidor: baixa, tira de zip/gzip, acerta a codificação (Windows-1252 e
 * texto convertido duas vezes, como "tambÃ©m") e converte SRT, VTT ou ASS para WebVTT, que o player lê sempre igual.
 */
object Subs {
    private const val MAX_BYTES = 8 shl 20
    data class Cue(val start: Long, val end: Long, val text: String)

    private val cache = ConcurrentHashMap<String, String>()

    /** WebVTT da legenda em {@code url} ({@code shiftMs}: atraso a aplicar, positivo mostra depois). */
    fun vtt(url: String, shiftMs: Long = 0): String {
        val base = cache[url] ?: run {
            val call = Net.client.newCall(Request.Builder().url(url).header("User-Agent", Net.USER_AGENT).build())
            call.timeout().timeout(30, TimeUnit.SECONDS)
            val raw = call.execute().use { r ->
                if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
                readLimited(r.body!!.byteStream())
            }
            val cues = parse(decode(unpack(raw)))
            if (cues.size < 3) throw IllegalStateException("legenda vazia ou em formato desconhecido")
            toVtt(cues).also { if (cache.size > 40) cache.clear(); cache[url] = it }
        }
        return if (shiftMs == 0L) base else toVtt(parse(base).map { Cue(it.start + shiftMs, it.end + shiftMs, it.text) }.filter { it.end > 0 })
    }

    private fun readLimited(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16384)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_BYTES) throw IllegalStateException("legenda grande demais")
        }
        return out.toByteArray()
    }

    fun unpack(raw: ByteArray): ByteArray {
        if (raw.size >= 2 && (raw[0].toInt() and 0xff) == 0x1f && (raw[1].toInt() and 0xff) == 0x8b) {
            return GZIPInputStream(ByteArrayInputStream(raw)).use { readLimited(it) }
        }
        if (raw.size >= 4 && raw[0] == 'P'.code.toByte() && raw[1] == 'K'.code.toByte() && raw[2].toInt() == 3 && raw[3].toInt() == 4) {
            ZipInputStream(ByteArrayInputStream(raw)).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (!e.isDirectory && Regex("(?i).*\\.(srt|ass|ssa|vtt)$").matches(e.name)) return readLimited(zip)
                }
            }
            throw IllegalStateException("o arquivo compactado não tem legenda")
        }
        return raw
    }

    fun decode(b: ByteArray): String = fixMojibake(decodeRaw(b))

    private fun decodeRaw(b: ByteArray): String {
        if (b.size >= 3 && (b[0].toInt() and 0xff) == 0xEF && (b[1].toInt() and 0xff) == 0xBB && (b[2].toInt() and 0xff) == 0xBF) return String(b, 3, b.size - 3, Charsets.UTF_8)
        if (b.size >= 2 && (b[0].toInt() and 0xff) == 0xFF && (b[1].toInt() and 0xff) == 0xFE) return String(b, 2, b.size - 2, Charsets.UTF_16LE)
        if (b.size >= 2 && (b[0].toInt() and 0xff) == 0xFE && (b[1].toInt() and 0xff) == 0xFF) return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        return try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(b)).toString()
        } catch (_: CharacterCodingException) {
            String(b, Charset.forName("windows-1252"))
        }
    }

    private val MOJIBAKE = Regex("[ÃÂ][\u0080-¿ŒœŠšŸŽžƒˆ˜–-™]")

    /** Desfaz "tambÃ©m" → "também", linha a linha, só quando o resultado é UTF-8 válido e melhor. */
    fun fixMojibake(text: String): String {
        if (!MOJIBAKE.containsMatchIn(text)) return text
        val cp1252 = Charset.forName("windows-1252")
        return text.split("\n").joinToString("\n") { line ->
            val before = MOJIBAKE.findAll(line).count()
            if (before == 0) return@joinToString line
            val bytes = ByteArrayOutputStream()
            for (c in line) {
                if (c.code <= 0xFF) { bytes.write(c.code); continue }
                val e = c.toString().toByteArray(cp1252)
                if (e.size != 1 || e[0] == '?'.code.toByte()) return@joinToString line
                bytes.write(e[0].toInt())
            }
            val fixed = try {
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
            } catch (_: CharacterCodingException) { null }
            if (fixed != null && MOJIBAKE.findAll(fixed).count() < before) fixed else line
        }
    }

    // ------------------------------------------------------------------ formatos

    fun parse(text: String): List<Cue> {
        val t = text.replace("\r\n", "\n").replace('\r', '\n')
        val cues = if (t.contains("[Events]") || t.contains("\nDialogue:")) parseAss(t) else parseSrtVtt(t)
        return cues.filter { it.end > it.start && it.text.isNotBlank() }.sortedBy { it.start }
    }

    private val TIME = Regex("(?:(\\d+):)?(\\d{1,2}):(\\d{2})[,.](\\d{1,3})")

    private fun ms(m: MatchResult): Long {
        val h = m.groupValues[1].ifEmpty { "0" }.toLong()
        val frac = m.groupValues[4].padEnd(3, '0').take(3).toLong()
        return ((h * 60 + m.groupValues[2].toLong()) * 60 + m.groupValues[3].toLong()) * 1000 + frac
    }

    private fun parseSrtVtt(t: String): List<Cue> {
        val out = ArrayList<Cue>()
        for (block in t.split(Regex("\n[ \t]*\n"))) {
            val lines = block.split("\n")
            val i = lines.indexOfFirst { it.contains("-->") }
            if (i < 0) continue
            val parts = lines[i].split("-->")
            val a = TIME.find(parts[0]) ?: continue
            val b = TIME.find(parts.getOrElse(1) { "" }) ?: continue
            val body = clean(lines.drop(i + 1).joinToString("\n"))
            out += Cue(ms(a), ms(b), body)
        }
        return out
    }

    private fun parseAss(t: String): List<Cue> {
        var format = listOf("layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text")
        val out = ArrayList<Cue>()
        var inEvents = false
        for (line in t.split("\n")) {
            val l = line.trim()
            if (l.startsWith("[")) { inEvents = l.equals("[Events]", true); continue }
            if (!inEvents) continue
            if (l.startsWith("Format:", true)) { format = l.substring(7).split(",").map { it.trim().lowercase() }; continue }
            if (!l.startsWith("Dialogue:", true)) continue
            val fields = l.substring(9).split(",", limit = format.size).map { it.trim() }
            if (fields.size < format.size) continue
            val f = format.zip(fields).toMap()
            val a = TIME.find(f["start"] ?: "") ?: continue
            val b = TIME.find(f["end"] ?: "") ?: continue
            val text = (f["text"] ?: "").replace(Regex("\\{[^}]*\\}"), "").replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")
            out += Cue(ms(a), ms(b), clean(text))
        }
        return out
    }

    /** Tira o que o player não entende ({\an8}, <font>) e mantém itálico e negrito. */
    private fun clean(t: String) = t.replace(Regex("\\{\\\\[^}]*\\}"), "").replace(Regex("(?i)</?font[^>]*>"), "")
        .replace(Regex("(?i)<(?!/?[ibu]>)[^>]+>"), "").trim()

    private fun stamp(ms: Long): String {
        val v = ms.coerceAtLeast(0)
        return String.format("%02d:%02d:%02d.%03d", v / 3_600_000, v / 60_000 % 60, v / 1000 % 60, v % 1000)
    }

    fun toVtt(cues: List<Cue>): String {
        val sb = StringBuilder("WEBVTT\n\n")
        for (c in cues) sb.append(stamp(c.start)).append(" --> ").append(stamp(c.end)).append('\n').append(c.text.replace("-->", "→")).append("\n\n")
        return sb.toString()
    }
}
