package com.streamhub.hub

import androidx.compose.runtime.Immutable
import org.json.JSONObject
import java.util.Calendar

/** Catálogo de anime: AniList (API pública), episódios e ids pelo ani.zip, aberturas pelo AniSkip. */
object AniList {
    @Immutable
    data class Anime(
        val id: Int, val idMal: Int?, val title: String, val romaji: String?, val cover: String?, val banner: String?,
        val description: String?, val episodes: Int?, val duration: Int?, val format: String?, val status: String?,
        val year: Int?, val score: Double?, val genres: List<String>, val studio: String?, val nextEpisode: Int?,
        val relations: List<Pair<String, Anime>> = emptyList(),
    ) {
        val movie get() = format == "MOVIE"
        /** Episódios já lançados. */
        val released get() = nextEpisode?.let { it - 1 } ?: if (status == "NOT_YET_RELEASED") 0 else episodes ?: 0

        fun item() = Item(
            Kind.ANIME, id.toString(), title, cover, banner ?: cover, year?.toString(), score?.let { Fmt.decimal(it) },
            description, genres.map { genrePt(it) }, listOfNotNull(formatPt(format), statusPt(status)).filter { it.isNotBlank() }.joinToString(" · "),
        )
    }

    private const val FIELDS = "id idMal title{romaji english native} coverImage{extraLarge large} bannerImage episodes duration format status " +
        "seasonYear averageScore genres nextAiringEpisode{episode} studios(isMain:true){nodes{name}}"

    private fun map(m: JSONObject): Anime {
        val t = m.optJSONObject("title")
        return Anime(
            m.optInt("id"), m.int("idMal"), t?.str("english") ?: t?.str("romaji") ?: t?.str("native") ?: "?", t?.str("romaji"),
            m.obj("coverImage")?.let { it.str("extraLarge") ?: it.str("large") }, m.str("bannerImage"),
            m.str("description")?.let { clean(it) }, m.int("episodes"), m.int("duration"), m.str("format"), m.str("status"),
            m.int("seasonYear"), m.int("averageScore")?.let { it / 10.0 }, m.arr("genres").strings(),
            m.obj("studios")?.arr("nodes").objects().firstOrNull()?.str("name"), m.obj("nextAiringEpisode")?.int("episode"),
            m.obj("relations")?.arr("edges").objects()
                .filter { e -> e.obj("node")?.str("type") == "ANIME" && e.optString("relationType") in RELATION_PT }
                .map { e -> e.optString("relationType") to map(e.getJSONObject("node")) },
        )
    }

    /** A AniList manda HTML simples na sinopse. */
    private fun clean(html: String) = html.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n").replace(Regex("<[^>]+>"), "")
        .replace("&quot;", "\"").replace("&amp;", "&").replace("&#039;", "'").replace(Regex("\n{3,}"), "\n\n")
        .replace(Regex("\\(Source:[^)]*\\)\\s*$", RegexOption.IGNORE_CASE), "").trim()

    private suspend fun query(q: String, vars: JSONObject, ttl: Long = 30 * 60_000L): JSONObject {
        val r = Http.postJson("https://graphql.anilist.co", JSONObject().put("query", q).put("variables", vars), ttl, persist = true)
        r.arr("errors").objects().firstOrNull()?.let { throw Http.Failure("AniList: " + it.optString("message")) }
        return r.getJSONObject("data")
    }

    /** Lista (página de {@code per}): em alta, populares, da temporada, por gênero ou busca. */
    suspend fun list(sort: String, search: String? = null, season: String? = null, year: Int? = null, genre: String? = null, page: Int = 1, per: Int = 24): List<Anime> {
        val args = mutableListOf("type:ANIME", "isAdult:false", "sort:[\$sort]")
        val decl = mutableListOf("\$page:Int", "\$per:Int", "\$sort:MediaSort")
        val vars = JSONObject().put("page", page).put("per", per).put("sort", sort)
        if (search != null) { args += "search:\$q"; decl += "\$q:String"; vars.put("q", search) }
        if (season != null) { args += "season:\$season"; decl += "\$season:MediaSeason"; vars.put("season", season) }
        if (year != null) { args += "seasonYear:\$year"; decl += "\$year:Int"; vars.put("year", year) }
        if (genre != null) { args += "genre:\$genre"; decl += "\$genre:String"; vars.put("genre", genre) }
        val q = "query(${decl.joinToString(",")}){Page(page:\$page,perPage:\$per){media(${args.joinToString(",")}){$FIELDS description(asHtml:false)}}}"
        return query(q, vars, if (search != null) 10 * 60_000L else 60 * 60_000L).obj("Page")?.arr("media").objects().map { map(it) }
    }

    fun currentSeason(): Pair<String, Int> {
        val c = Calendar.getInstance()
        val m = c.get(Calendar.MONTH)
        return (if (m < 3) "WINTER" else if (m < 6) "SPRING" else if (m < 9) "SUMMER" else "FALL") to c.get(Calendar.YEAR)
    }

    suspend fun details(id: Int): Anime {
        val q = "query(\$id:Int){Media(id:\$id,type:ANIME){$FIELDS description(asHtml:false) relations{edges{relationType node{$FIELDS type}}}}}"
        return map(query(q, JSONObject().put("id", id)).getJSONObject("Media"))
    }

    /** "Quem gostou deste também gostou": as recomendações da comunidade da AniList, as mais votadas primeiro. */
    suspend fun recommendations(id: Int): List<Anime> {
        val q = "query(\$id:Int){Media(id:\$id,type:ANIME){recommendations(sort:RATING_DESC,perPage:20){nodes{rating mediaRecommendation{$FIELDS isAdult description(asHtml:false)}}}}}"
        val nodes = query(q, JSONObject().put("id", id), 6 * 3600_000L).obj("Media")?.obj("recommendations")?.arr("nodes").objects()
        return nodes.filter { it.optInt("rating") > 0 }
            .mapNotNull { it.obj("mediaRecommendation") }
            .filter { !it.optBoolean("isAdult") }
            .map { map(it) }
    }

    val GENRES = listOf("Action", "Adventure", "Comedy", "Drama", "Fantasy", "Horror", "Mecha", "Mystery", "Psychological", "Romance",
        "Sci-Fi", "Slice of Life", "Sports", "Supernatural", "Thriller")
    private val GENRE_PT = mapOf("Action" to "Ação", "Adventure" to "Aventura", "Comedy" to "Comédia", "Drama" to "Drama", "Fantasy" to "Fantasia",
        "Horror" to "Terror", "Mahou Shoujo" to "Garotas mágicas", "Mecha" to "Mecha", "Music" to "Música", "Mystery" to "Mistério",
        "Psychological" to "Psicológico", "Romance" to "Romance", "Sci-Fi" to "Ficção científica", "Slice of Life" to "Cotidiano",
        "Sports" to "Esportes", "Supernatural" to "Sobrenatural", "Thriller" to "Suspense", "Ecchi" to "Ecchi")
    fun genrePt(g: String) = GENRE_PT[g] ?: g
    private val FORMAT_PT = mapOf("TV" to "Série", "TV_SHORT" to "Curta", "MOVIE" to "Filme", "SPECIAL" to "Especial", "OVA" to "OVA", "ONA" to "ONA", "MUSIC" to "Clipe")
    fun formatPt(f: String?) = f?.let { FORMAT_PT[it] ?: it } ?: ""
    private val STATUS_PT = mapOf("FINISHED" to "Completo", "RELEASING" to "Em exibição", "NOT_YET_RELEASED" to "Em breve", "CANCELLED" to "Cancelado", "HIATUS" to "Em pausa")
    fun statusPt(s: String?) = s?.let { STATUS_PT[it] ?: it } ?: ""
    val RELATION_PT = mapOf("SEQUEL" to "Continuação", "PREQUEL" to "Anterior", "SIDE_STORY" to "História paralela", "PARENT" to "Principal",
        "SPIN_OFF" to "Derivado", "ALTERNATIVE" to "Versão alternativa")

    // ------------------------------------------------------------------ ani.zip: ids e episódios

    @Immutable
    data class Episode(val number: Int, val title: String?, val image: String?, val overview: String?, val airDate: String?, val runtime: Int?,
                       val season: Int?, val episode: Int?, val absolute: Int?)

    @Immutable
    data class Mapping(val kitsu: Int?, val imdb: String?, val mal: Int?, val episodes: Map<Int, Episode>, val tmdb: String? = null)

    suspend fun mapping(anilistId: Int): Mapping {
        val d = runCatching { Http.json("https://api.ani.zip/mappings?anilist_id=$anilistId", ttlMs = 6 * 3600_000L, persist = true) }.getOrDefault(JSONObject())
        val eps = HashMap<Int, Episode>()
        d.obj("episodes")?.let { all ->
            for (k in all.keys()) {
                val n = k.toIntOrNull() ?: continue   // especiais vêm como "S1", "S2"
                if (n < 1) continue
                val e = all.getJSONObject(k)
                eps[n] = Episode(n, e.obj("title")?.let { it.str("en") ?: it.str("x-jat") }, e.str("image"), e.str("overview") ?: e.str("summary"),
                    e.str("airDate") ?: e.str("airdate"), e.int("runtime") ?: e.int("length"), e.int("seasonNumber"), e.int("episodeNumber"), e.int("absoluteEpisodeNumber"))
            }
        }
        val m = d.obj("mappings")
        return Mapping(m?.int("kitsu_id"), m?.str("imdb_id")?.takeIf { Regex("^tt\\d+$").matches(it) }, m?.int("mal_id"), eps,
            m?.str("themoviedb_id")?.takeIf { Regex("^\\d+$").matches(it) })
    }

    /** Ids que os addons entendem: Kitsu e AniList contam desta entrada; o IMDb usa a temporada da série inteira. */
    fun videoIds(a: Anime, m: Mapping, ep: Int?): List<String> {
        val ids = ArrayList<String>()
        if (a.movie || ep == null) {
            m.kitsu?.let { ids += "kitsu:$it" }
            m.imdb?.let { ids += it }
            ids += "anilist:${a.id}"
            m.mal?.let { ids += "mal:$it" }
            return ids
        }
        m.kitsu?.let { ids += "kitsu:$it:$ep" }
        val e = m.episodes[ep]
        if (m.imdb != null && (e?.season ?: 0) > 0 && (e?.episode ?: 0) > 0) ids += "${m.imdb}:${e!!.season}:${e.episode}"
        ids += "anilist:${a.id}:$ep"
        m.mal?.let { ids += "mal:$it:$ep" }
        return ids
    }

    // ------------------------------------------------------------------ AniSkip

    suspend fun skips(mal: Int?, ep: Int): org.json.JSONArray {
        val out = org.json.JSONArray()
        if (mal == null) return out
        val d = within(6000, null) {
            Http.json("https://api.aniskip.com/v2/skip-times/$mal/$ep?types[]=op&types[]=ed&types[]=recap&episodeLength=0", timeoutMs = 6000, ttlMs = 24 * 3600_000L, persist = true)
        } ?: return out
        for (r in d.arr("results").objects()) {
            val i = r.obj("interval") ?: continue
            val start = i.optDouble("startTime")
            val end = i.optDouble("endTime")
            if (end <= start) continue
            val kind = when (r.optString("skipType")) { "ed" -> "ed"; "recap" -> "recap"; else -> "op" }
            out.put(JSONObject().put("kind", kind).put("start", start).put("end", end))
        }
        return out
    }

    // ------------------------------------------------------------------ sinopse em português

    private val memory = HashMap<String, String>()

    /** Chave da tradução: o anime e o próprio texto (outro texto, outra tradução). */
    fun ptKey(id: String, text: String) = "anilist:$id:${text.hashCode()}"

    /** Sinopse já traduzida (na memória ou guardada na TV), sem esperar. */
    fun cachedPt(key: String): String? = memory[key] ?: Store.string("pt:$key")?.also { memory[key] = it }

    /**
     * A AniList só tem sinopse em inglês. Traduz pelo Google (sem cota diária) e, se ele falhar, pelo MyMemory;
     * guarda na TV. Devolve null quando nenhum dos dois responde.
     */
    suspend fun translate(key: String, text: String): String? {
        cachedPt(key)?.let { return it }
        val result = runCatching { google(text) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: runCatching { myMemory(text) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return null
        memory[key] = result
        Store.putString("pt:$key", result)
        return result
    }

    /** Em pedaços de até [max] letras, cortados no fim das frases. */
    private fun chunks(text: String, max: Int): List<String> {
        val parts = ArrayList<String>()
        var cur = ""
        for (sentence in text.split(Regex("(?<=[.!?\\n])\\s+"))) {
            if ((cur + " " + sentence).length > max && cur.isNotEmpty()) { parts += cur; cur = sentence } else cur = if (cur.isEmpty()) sentence else "$cur $sentence"
        }
        if (cur.isNotEmpty()) parts += cur
        return parts
    }

    private suspend fun google(text: String): String = chunks(text, 1800).take(4).map { p ->
        val body = Http.text("https://translate.googleapis.com/translate_a/single?client=gtx&sl=en&tl=pt&dt=t&q=" + Addons.enc(p), timeoutMs = 10_000)
        val sentences = org.json.JSONArray(body).getJSONArray(0)
        (0 until sentences.length()).joinToString("") { sentences.getJSONArray(it).optString(0) }.trim()
    }.joinToString(" ")

    private suspend fun myMemory(text: String): String = chunks(text, 450).take(6).map { p ->
        val body = Http.text("https://api.mymemory.translated.net/get?langpair=en%7Cpt-BR&q=" + Addons.enc(p), timeoutMs = 10_000)
        val t = JSONObject(body).obj("responseData")?.str("translatedText")
        if (t == null || Regex("MYMEMORY WARNING|QUERY LENGTH LIMIT").containsMatchIn(t)) throw Http.Failure("Tradução indisponível agora")
        t
    }.joinToString(" ")

    /** Sinopse oficial em português do TMDB (o ani.zip liga o anime a ele): a última opção, sem tradução. */
    suspend fun tmdbSynopsis(a: Anime, m: Mapping): String? {
        val id = m.tmdb ?: return null
        return runCatching { Addons.meta(if (a.movie) "movie" else "series", "tmdb:$id").str("description") }.getOrNull()?.takeIf { it.isNotBlank() }
    }
}
