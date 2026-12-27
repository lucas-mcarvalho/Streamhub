package com.streamhub.hub

import org.json.JSONObject
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/**
 * A fonte é mesmo do título escolhido? Os addons às vezes devolvem outro filme (o "Corra!" de 2017 que vinha como
 * "Corra, Querida, Corra", de 2022) ou outro episódio. Pelo nome do arquivo dá para conferir o ano e o SxxEyy; fontes sem
 * nome de arquivo (só "Corra! · Dublado") ficam sem veredito aqui e são conferidas pelo áudio no player.
 *
 * As mesmas regras de frontend/src/lib/sourceMatch.ts (web e app de filmes).
 */
object SourceMatch {
    class Expect(val titles: List<String>, val year: Int?, val season: Int?, val episode: Int?, val movie: Boolean) {
        internal val variants: List<String> by lazy { SourceMatch.variants(titles) }
        /** O nome de cada fonte é conferido uma vez só: são centenas delas, e a tela consulta isto a cada addon que responde. */
        internal val checked = ConcurrentHashMap<String, Check>()
    }

    enum class Verdict { OK, BAD, UNKNOWN }

    class Check(val verdict: Verdict, val reason: String? = null) {
        companion object { val UNKNOWN = Check(Verdict.UNKNOWN) }
    }

    private val I = RegexOption.IGNORE_CASE

    private val ACCENTS = Regex("[\\u0300-\\u036f]")
    private val SYMBOLS = Regex("[^\\p{L}\\p{N}]+")
    private val SPACES = Regex("\\s+")
    private val LEAD = Regex("^[^\\p{L}\\p{N}\\[(]+")
    private val ARTICLE = Regex("^(the|a|an|o|os|as) ")
    private val AND = Regex("\\band\\b")
    private val DOTS = Regex("[._]")
    private val DOWNLOAD = Regex("\\bdownload\\b|⬇", I)

    private fun fold(t: String) = Normalizer.normalize(t, Normalizer.Form.NFD).replace(ACCENTS, "").lowercase()

    /** Só letras e números, separados por um espaço. */
    fun words(t: String) = fold(t).replace("&", " and ").replace(SYMBOLS, " ").trim()

    private val TAGS = Regex("\\b(2160p|1440p|1080[pi]|720p|576p|540p|480p|360p|4k|uhd|fhd|hdr10|hdr|dv|web.?dl|webrip|web|bluray|blu.?ray|bdrip|brrip|remux|hdtv|x26[45]|h.?26[45]|hevc|avc|aac|ac3|dts|dual|dublado|legendado|nacional|multi|mkv|mp4|avi|m2ts)\\b", I)
    private val NUM = Regex("\\b\\d+\\b")

    /** Sobra um nome depois de tirar qualidade e extensão? ("2160p" sozinho não é nome de arquivo; "1917 2019" é.) */
    private fun named(t: String): Boolean {
        val w = words(t.replace(TAGS, " "))
        return w.replace(NUM, " ").replace(SPACES, "").length >= 2 || NUM.findAll(w).count() >= 2
    }

    /** O nome do lançamento que dá para conferir: o do arquivo ou, nos torrents, a primeira linha da descrição. */
    fun releaseName(s: Source): String? {
        val file = s.filename?.split('/', '\\')?.last()?.trim()
        if (!file.isNullOrEmpty() && named(file)) return file
        if (s.torrent) {
            val line = s.description.lineSequence().firstOrNull()?.replace(LEAD, "")?.trim()
            if (!line.isNullOrEmpty() && named(line)) return line
        }
        return null
    }

    private fun variants(titles: List<String>): List<String> {
        val out = LinkedHashSet<String>()
        for (t in titles) {
            val w = words(t)
            if (w.length < 2) continue
            out += w
            out += w.replace(ARTICLE, "")
            out += w.replace(AND, "e")
        }
        return out.filter { it.length >= 2 }
    }

    private val YEAR = Regex("^(19[2-9]\\d|20[0-4]\\d)$")
    private val SXE = Regex("\\bs(\\d{1,2})[ ._-]?e(\\d{1,3})(?:[ ._-]?-?[ ._-]?e?(\\d{1,3}))?\\b|\\b(\\d{1,2})x(\\d{2,3})\\b", I)

    /** Temporada e episódios (S01E05, S01E05-E06, 1x05) no nome; nulo se não houver. */
    fun episodeOf(name: String): Triple<Int, Int, Int>? {
        val m = SXE.find(fold(name).replace(DOTS, " ")) ?: return null
        val g = m.groupValues
        if (g[4].isNotEmpty()) return Triple(g[4].toInt(), g[5].toInt(), g[5].toInt())
        val from = g[2].toInt()
        val to = g[3].toIntOrNull()?.takeIf { it > from } ?: from
        return Triple(g[1].toInt(), from, to)
    }

    /** Confere o nome da fonte com o título, o ano (filme) e o episódio (série). */
    fun check(s: Source, e: Expect): Check = e.checked.getOrPut(s.key) { compare(s, e) }

    private fun compare(s: Source, e: Expect): Check {
        val release = releaseName(s) ?: return Check.UNKNOWN
        val titles = e.variants
        val w = " " + words(release) + " "
        val titled = titles.any { w.contains(" $it ") }
        if (!e.movie && e.season != null && e.episode != null) {
            val ep = episodeOf(release)
            if (ep != null && (ep.first != e.season || e.episode < ep.second || e.episode > ep.third)) {
                val n = if (ep.second == ep.third) "E${ep.second}" else "E${ep.second}–E${ep.third}"
                return Check(Verdict.BAD, "É o episódio T${ep.first} $n")
            }
            // pacote com vários episódios: o arquivo que toca é escolhido dentro dele, então fica sem veredito
            return if (titled && ep != null && ep.third - ep.second <= 3) Check(Verdict.OK) else Check.UNKNOWN
        }
        if (e.movie && e.year != null) {
            var rest = w
            for (t in titles) rest = rest.replace(" $t ", " ")
            val years = rest.trim().split(' ').filter { YEAR.matches(it) }.map { it.toInt() }
            if (years.isNotEmpty() && years.none { kotlin.math.abs(it - e.year) <= 1 }) {
                return Check(Verdict.BAD, "É de ${years.first()}; o filme é de ${e.year}")
            }
        }
        return if (titled) Check(Verdict.OK) else Check.UNKNOWN
    }

    // ------------------------------------------------------------------ fontes marcadas (erradas ou conferidas)

    /** Identidade da fonte entre uma consulta e outra (o link muda a cada vez): o torrent, ou o que o addon mostra. */
    fun ident(s: Source): String = s.ident

    internal fun identOf(s: Source): String = s.hash?.let { "${s.addon}|$it|${s.fileIdx ?: ""}" }
        ?: "${s.addon}|" + words(listOfNotNull(s.name, s.description, s.filename).joinToString(" "))

    private const val KEY = "sourceMarks"

    private fun all(): JSONObject = runCatching { JSONObject(Store.string(KEY) ?: "{}") }.getOrDefault(JSONObject())

    /** Marcas de um vídeo ({@code video}: o título e o episódio): fonte → "bad" ou "ok". */
    fun marks(video: String): Map<String, String> {
        val o = all().optJSONObject(video) ?: return emptyMap()
        return o.keys().asSequence().associateWith { o.getString(it) }
    }

    /** Marca (ou desmarca, com null) uma fonte; guarda os 400 vídeos mais recentes. */
    fun mark(video: String, id: String, mark: String?) {
        val all = all()
        val cur = all.optJSONObject(video) ?: JSONObject()
        if (mark == null) cur.remove(id) else cur.put(id, mark)
        all.remove(video)
        val out = JSONObject()
        val keys = all.keys().asSequence().toList()
        for (k in keys.drop((keys.size - 399).coerceAtLeast(0))) out.put(k, all.get(k))
        if (cur.length() > 0) out.put(video, cur)
        Store.putString(KEY, out.toString())
    }

    /** O que vale para a fonte: a marca (pela pessoa ou pela conferência do áudio) vem antes do nome. */
    fun verdict(s: Source, e: Expect?, marks: Map<String, String>): Check = when (marks[ident(s)]) {
        "bad" -> Check(Verdict.BAD, "Marcada como fonte errada")
        "ok" -> Check(Verdict.OK, "Conferida pelo áudio")
        else -> if (e == null) Check.UNKNOWN else check(s, e)
    }

    /**
     * Fontes para comparar o áudio de uma fonte sem nome conferido: as de link direto, prontas (o "[TB download]" faria o
     * TorBox começar a baixar), com o nome conferido; primeiro as do mesmo idioma (dublado com dublado) e as mais leves.
     */
    fun references(s: Source, all: List<Source>, e: Expect?, marks: Map<String, String>): List<com.streamhub.anime.SourceVerify.Ref> {
        if (e == null || verdict(s, e, marks).verdict == Verdict.OK) return emptyList()
        return all.filter { it.key != s.key && it.kind == "HTTP" && !it.url.isNullOrBlank() && !DOWNLOAD.containsMatchIn(it.name) &&
            verdict(it, e, marks).verdict == Verdict.OK }
            .sortedWith(compareBy<Source> { if (it.dub == s.dub) 0 else 1 }.thenBy { it.sizeBytes ?: Long.MAX_VALUE })
            .distinctBy { it.url }.take(2)
            .map { com.streamhub.anime.SourceVerify.Ref(it.url!!, it.headers, releaseName(it) ?: it.description.lineSequence().firstOrNull() ?: it.addon) }
    }
}
