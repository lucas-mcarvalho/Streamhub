package com.streamhub.hub

import androidx.compose.runtime.Immutable
import org.json.JSONObject

private val BTIH = Regex("btih:([0-9a-fA-F]{40})")

@Immutable
data class Source(
    val key: String, val addon: String, val addonUrl: String, val kind: String,
    val name: String, val description: String, val url: String?, val headers: Map<String, String>, val filename: String?,
    val resolution: Int, val sizeBytes: Long?, val seeders: Int?, val ptbr: Boolean, val dub: Boolean, val noPtbr: Boolean,
    val hdr: String?, val codec: String?, val subtitles: List<Pair<String, String>>,
    val infoHash: String? = null, val fileIdx: Int? = null, val trackers: List<String> = emptyList(), val magnet: String? = null,
) {
    val torrent get() = kind == "TORRENT"
    val hash: String? = (infoHash ?: magnet?.let { BTIH.find(it)?.groupValues?.get(1) })?.lowercase()
    /** A mesma fonte entre uma consulta e outra (ver [SourceMatch.ident]). */
    val ident: String by lazy { SourceMatch.identOf(this) }
    val resLabel get() = when { resolution >= 2160 -> "4K"; resolution > 0 -> "${resolution}p"; else -> "?" }
}

/** Leitura das fontes dos addons e a ordem recomendada. Mesmas regras dos apps de celular. */
object Streams {
    private val I = RegexOption.IGNORE_CASE
    private val SIZE = Regex("(?:💾|📦)?\\s*(\\d+(?:[.,]\\d+)?)\\s*(TB|GB|MB|TiB|GiB|MiB)\\b(?!\\s*/\\s*s)", I)
    private val SEEDERS = Regex("(?:👤|🌱|⬆️?|👥)\\s*(\\d+)|\\bseed(?:er)?s?\\s*[:=]?\\s*(\\d+)", I)
    // 🇵🇹: bandeira que o Torrentio usa para português (nos animes da Crunchyroll, a legenda PT-BR embutida)
    private val PT_BR = Regex("pt[-_. ]?br|por[-_. ]?br|portugu[eê]s|portuguese|brazil|brasil|🇧🇷|🇵🇹|\\blegendado\\b|\\bdublado\\b|\\bpob\\b|\\bleg\\b|\\bdub\\b", I)
    /** Bandeiras de idioma (o Torrentio lista as do lançamento: áudio e legendas embutidas). */
    private val FLAGS = Regex("[\\x{1F1E6}-\\x{1F1FF}]{2}")
    private const val PT_FLAG = "🇵🇹"

    // Áudio em português, igual ao StreamHub da web: "dublado", "nacional"; o "DUAL" dos sites brasileiros é
    // português + inglês; o de outros lugares costuma ser outro par de idiomas.
    private val PT_AUDIO = Regex("dublad[oa]|dublagem|\\bnacional\\b|[áa]udio:?\\s*(pt|portugu)|🌎\\s*portugu", I)
    private val BR_SITE = Regex("\\bcomando\\b|\\bbludv\\b|mico.?le[aã]o|🇧🇷", I)
    private val OTHER_DUAL = Regex("hindi|tamil|telugu|turk|\\bita\\b|\\brus\\b|\\bukr\\b|\\bjap(anese)?\\b|\\bjpn\\b|\\bkor(ean)?\\b|\\blat(ino|am)?\\b|castellano|espa[ñn]ol|spanish|\\bcr\\b|crunchyroll|funimation|hidive|(eng(lish)?|ger(man)?|spa(nish)?|fre(nch)?).?dub|(^|\\s)\\[[^\\]]+\\]\\s+\\S", I)
    private val MULTI_SUB = Regex("multi.?subs?|multiple.?sub(title)?s?|\\bm-?subs?\\b", I)
    private val ANIME_DUB = Regex("\\bdub(lado)?\\b|dual[- ]?audio|áudio pt", I)

    /** O lançamento tem áudio em português? */
    fun portugueseAudio(t: String): Boolean {
        if (PT_AUDIO.containsMatchIn(t)) return true
        val multiSub = MULTI_SUB.containsMatchIn(t)
        val subOnly = Regex("legendad|\\bleg\\b", I).containsMatchIn(t) && !Regex("\\bdual\\b", I).containsMatchIn(t)
        if (!multiSub && !subOnly && Regex("pt-?br(?!.?(sub|leg))|portuguese(?!.?sub)", I).containsMatchIn(t)) return true
        if (!Regex("\\bdual\\b", I).containsMatchIn(t)) return false
        if (BR_SITE.containsMatchIn(t)) return true
        // o Torrentio ("⚙️ Site") sempre marca 🇵🇹 quando o lançamento é em português
        val otherFlags = (FLAGS.containsMatchIn(t) || t.contains("⚙️")) && !t.contains(PT_FLAG)
        return !multiSub && !otherFlags && !OTHER_DUAL.containsMatchIn(t)
    }

    fun resolutionOf(t: String) = when {
        Regex("2160p|\\b4k\\b|\\buhd\\b", I).containsMatchIn(t) -> 2160
        Regex("1440p|\\b2k\\b", I).containsMatchIn(t) -> 1440
        Regex("1080[pi]|\\bfhd\\b|full\\s?hd", I).containsMatchIn(t) -> 1080
        Regex("720p|\\bhd\\b", I).containsMatchIn(t) -> 720
        Regex("576p|540p|480p|\\bsd\\b", I).containsMatchIn(t) -> 480
        Regex("360p|240p", I).containsMatchIn(t) -> 360
        else -> 0
    }

    private fun sizeOf(t: String): Long? {
        for (m in SIZE.findAll(t)) {
            val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: continue
            val mult = when (m.groupValues[2][0].uppercaseChar()) { 'T' -> 1024.0 * 1024 * 1024 * 1024; 'G' -> 1024.0 * 1024 * 1024; else -> 1024.0 * 1024 }
            val bytes = n * mult
            if (bytes >= 5 * 1024 * 1024) return bytes.toLong()   // "5 MB/s" e bitrates não contam
        }
        return null
    }

    /** Nome do arquivo no texto da fonte ("🎬 [SubsPlease] Show - 01 (1080p).mkv"). */
    private fun torrentFilename(text: String): String? {
        val line = text.lineSequence().firstOrNull()?.replace(Regex("^[^\\p{L}\\p{N}\\[(]+"), "")?.trim() ?: return null
        return line.takeIf { Regex("\\.(mkv|mp4|avi|webm)$", I).containsMatchIn(it) }
    }

    private val FILE = Regex("\\.(mkv|mp4|avi|webm|m4v)$", I)

    /** O magnet dentro de um link "…/resolve/torbox/…?magnet=…"; null nos outros links. */
    fun relayedMagnet(url: String?): String? {
        if (url == null || !url.contains("/resolve/torbox/", true)) return null
        val raw = Regex("[?&]magnet=([^&#]+)").find(url)?.groupValues?.get(1) ?: return null
        val m = runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrNull() ?: return null
        return m.takeIf { Regex("^magnet:\\?.*btih:[0-9a-f]{40}", I).containsMatchIn(it) }
    }

    fun parse(s: JSONObject, a: Addon, kind: Kind, torBox: Boolean = false): Source? {
        if (s.str("ytId") != null) return null
        val hints = s.obj("behaviorHints")
        val text = listOfNotNull(s.str("name"), s.str("title"), s.str("description"), hints?.str("filename")).joinToString("\n")
        // links do Brasil RD (e parecidos) que passam pelo servidor deles e, com o pacote ainda não pronto, tocam um vídeo de
        // aviso: com o magnet que vem no link, o TorBox da pessoa acha o episódio certo. Sem TorBox, o link fica como está
        val magnet = if (torBox) relayedMagnet(s.str("url")) else null
        val url = magnet ?: s.str("url")
        val k = when {
            url != null && Regex("^https?://", I).containsMatchIn(url) -> "HTTP"
            s.str("infoHash") != null || url?.startsWith("magnet:") == true -> "TORRENT"
            else -> return null   // links que só abrem no navegador não servem na TV
        }
        val seed = SEEDERS.find(text)
        val codec = when {
            Regex("\\b(x265|h\\.?265|hevc)\\b", I).containsMatchIn(text) -> "HEVC"
            Regex("\\bav1\\b", I).containsMatchIn(text) -> "AV1"
            Regex("\\b(x264|h\\.?264|avc)\\b", I).containsMatchIn(text) -> "H.264"
            else -> null
        }
        val hdr = when {
            Regex("\\b(DV|DoVi|Dolby[ .]?Vision)\\b", I).containsMatchIn(text) -> "Dolby Vision"
            Regex("\\bHDR10\\+?|\\bHDR\\b", I).containsMatchIn(text) -> "HDR"
            else -> null
        }
        val pt = PT_BR.containsMatchIn(text)
        val dub = if (kind == Kind.ANIME) ANIME_DUB.containsMatchIn(text) else portugueseAudio(text)
        val headers = HashMap<String, String>()
        hints?.obj("proxyHeaders")?.obj("request")?.let { h -> h.keys().forEach { key -> headers[key] = h.optString(key) } }
        val desc = (s.str("title") ?: s.str("description") ?: "").trim()
        val idx = if (magnet == null) s.int("fileIdx") else null   // no pacote de temporada, o deles é sempre o primeiro
        val torrent = k == "TORRENT"
        return Source(
            key = a.url + "|" + (url ?: s.str("infoHash")) + "|" + (idx ?: ""),
            addon = a.name, addonUrl = a.url, kind = k, name = (s.str("name") ?: a.name).replace('\n', ' '), description = desc,
            url = if (k == "HTTP") url else null, headers = headers,
            filename = hints?.str("filename")?.takeIf { magnet == null || FILE.containsMatchIn(it) } ?: if (torrent) torrentFilename(desc) else null,
            resolution = resolutionOf(text), sizeBytes = hints?.long("videoSize")?.takeIf { it > 0 } ?: sizeOf(text),
            seeders = seed?.let { (it.groupValues[1].ifEmpty { it.groupValues[2] }).toIntOrNull() },
            ptbr = pt || (kind != Kind.ANIME && dub), dub = dub, noPtbr = !pt && FLAGS.containsMatchIn(text) && !(kind != Kind.ANIME && dub),
            hdr = hdr, codec = codec,
            subtitles = s.arr("subtitles").objects().mapNotNull { x -> x.str("url")?.let { it to x.optString("lang") } },
            infoHash = if (torrent) s.str("infoHash")?.lowercase() else null, fileIdx = if (torrent) idx else null,
            trackers = if (torrent) s.arr("sources").strings().filter { it.startsWith("tracker:") }.map { it.substring(8).trim() } else emptyList(),
            magnet = if (torrent && url?.startsWith("magnet:") == true) url else null,
        )
    }

    /**
     * Nota para a ordem recomendada. {@code instant}: torrent pronto no TorBox (toca por link direto). Na TV, a
     * resolução conta até o que o aparelho e a tela mostram; o que ele não decodifica (HEVC 10-bit, Dolby Vision) vai
     * para trás.
     */
    fun score(s: Source, instant: Boolean, preferDub: Boolean, anime: Boolean): Double {
        val torrent = s.torrent
        val max = Device.maxResolution
        var v = minOf(s.resolution, max) / 10.0
        if (s.resolution > max) v -= 8
        if (s.hdr == "Dolby Vision" && !Device.dolbyVision) v -= 15
        if (s.codec == "HEVC" && !Device.hevc) v -= 60
        if (s.codec == "AV1" && !Device.av1) v -= 60
        if ((s.sizeBytes ?: 0L) > 40L * 1024 * 1024 * 1024) v -= 5
        if (s.ptbr) v += if (torrent && !instant) 70 else 40
        if (anime) {
            if (preferDub) { if (s.dub) v += 60 } else if (s.ptbr && !s.dub) v += 5
        } else {
            if (s.dub) v += if (preferDub) 60 else 0
            else if (s.ptbr) v += if (preferDub) 0 else 10
        }
        if (s.kind == "HTTP") v += 300
        if (torrent && instant) v += 310
        else if (torrent) v += when (val n = s.seeders) { null -> 150; in 50..Int.MAX_VALUE -> 280; in 15..49 -> 250; in 5..14 -> 180; else -> 20 }
        if (s.noPtbr) v -= 30
        return v
    }

    private val EP_MARKS = listOf(
        Regex("S\\d{1,2}[ ._-]?E(\\d{1,4})(?:\\.(\\d))?(?![0-9])", I),
        Regex("(?:^|[^a-z0-9])E(?:p(?:is[oó]dio|isode)?)?[ ._]?(\\d{1,4})(?:\\.(\\d))?(?![0-9p])", I),
        Regex(" - (\\d{1,4})(?:\\.(\\d))?(?:v\\d)?(?=[ ._\\[(]|$)"),
        Regex("(?:^|\\s)(\\d{2,4})(?:\\.(\\d))?(?:v\\d)?(?=\\s*[\\[(]|\\s*$)"),
    )
    private val RANGE = Regex("\\d\\s*[-~]\\s*\\d")

    /**
     * Anime: o nome do arquivo da fonte diz claramente outro episódio ("One Piece - 1099" quando se quer o 1100) ou um
     * especial ("1100.5")? Essas saem da lista. Pacotes (intervalos de episódios) e nomes sem número ficam.
     */
    fun otherEpisode(s: Source, wanted: Set<Int>): Boolean {
        if (wanted.isEmpty()) return false
        val name = s.filename?.substringAfterLast('/')?.replace(Regex("\\.(mkv|mp4|avi|webm|m4v)$", I), "") ?: return false
        val clean = name.replace(Regex("\\[[^\\]]*]|\\([^)]*\\)"), " ").replace('_', ' ').trim()
        if (RANGE.containsMatchIn(clean.replace(Regex(" - \\d"), " "))) return false
        val found = EP_MARKS.flatMap { r -> r.findAll(clean).map { it.groupValues[1].toInt() to it.groupValues[2].isNotEmpty() }.toList() }
            .filter { (n, _) -> n !in 1900..2099 || n in wanted }
        if (found.isEmpty()) return false
        return found.none { (n, special) -> n in wanted && !special }
    }

    private val SPECIAL = Regex("\\bSP ?\\d{1,3}\\b|\\bOne ?Pace\\b", I)

    /**
     * Anime: a fonte não é o episódio pedido? Além de [otherEpisode]: especiais ("SP 01"), o One Pace (edição de fãs,
     * por arco) e pacotes cujo arquivo indicado é de outro programa (o "One Piece 0892~1089" que aponta para "Barto no
     * Himitsu no Heya - 01").
     */
    fun notThisEpisode(s: Source, wanted: Set<Int>, titles: List<String>): Boolean {
        if (wanted.isEmpty()) return false
        if (otherEpisode(s, wanted)) return true
        val first = s.description.lineSequence().firstOrNull { it.isNotBlank() } ?: s.name
        if (SPECIAL.containsMatchIn(first)) return true
        val file = s.filename ?: return false
        val names = titles.map { Addons.norm(it) }.filter { it.length >= 3 }
        if (names.isEmpty()) return false
        val inTitle = names.any { Addons.norm(first).contains(it) }
        return inTitle && names.none { Addons.norm(file).contains(it) }
    }

    /** Torrent com vários episódios: o nome que importa é o do arquivo que vai tocar, não o do pacote. */
    fun packFile(s: Source): String? {
        if (!s.torrent) return null
        val file = s.filename?.substringAfterLast('/') ?: return null
        val first = s.description.lineSequence().firstOrNull { it.isNotBlank() } ?: return null
        return file.takeIf { !first.contains(it.substringBeforeLast('.').take(24)) }
    }

    /** Legenda PT-BR na imagem: só os links "Legendado" dos addons brasileiros (em torrent, é uma faixa a ligar). */
    fun hardsub(s: Source) = s.ptbr && !s.dub && s.kind == "HTTP" && s.infoHash == null
}
