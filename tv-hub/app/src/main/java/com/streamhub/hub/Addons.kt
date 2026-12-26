package com.streamhub.hub

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer

/** Onde o addon é consultado: só em animes, só em filmes e séries, ou em tudo (os que a pessoa adiciona). */
enum class Scope { ANIME, VIDEO, ALL }

@Immutable
data class Catalog(val type: String, val id: String, val name: String?, val searchable: Boolean, val required: Boolean, val genres: List<String>)

@Immutable
data class Resource(val name: String, val types: List<String>?, val idPrefixes: List<String>?)

/** Addon no protocolo do Stremio: um servidor com manifest.json dizendo o que oferece e para quais ids. */
@Immutable
class Addon(val url: String, val manifest: JSONObject, val enabled: Boolean, val scope: Scope, val sid: String?) {
    val id: String = manifest.optString("id")
    val name: String = manifest.optString("name")
    val types: List<String> = manifest.arr("types").strings()
    val idPrefixes: List<String>? = manifest.arr("idPrefixes")?.strings()
    val resources: List<Resource> = (0 until (manifest.optJSONArray("resources")?.length() ?: 0)).mapNotNull { i ->
        when (val r = manifest.getJSONArray("resources").opt(i)) {
            is String -> Resource(r, null, null)
            is JSONObject -> Resource(r.optString("name"), r.arr("types")?.strings(), r.arr("idPrefixes")?.strings())
            else -> null
        }
    }
    val catalogs: List<Catalog> = manifest.arr("catalogs").objects().map { c ->
        val extra = c.arr("extra").objects()
        Catalog(
            c.optString("type"), c.optString("id"), c.str("name"),
            extra.any { it.optString("name") == "search" } || c.arr("extraSupported").strings().contains("search"),
            extra.any { it.optBoolean("isRequired") },
            extra.firstOrNull { it.optString("name") == "genre" }?.arr("options").strings(),
        )
    }
    val base: String = url.removeSuffix("/manifest.json")

    fun has(resource: String) = resources.any { it.name == resource }
    fun usedFor(kind: Kind) = scope == Scope.ALL || (scope == Scope.ANIME) == (kind == Kind.ANIME)

    fun copy(enabled: Boolean = this.enabled) = Addon(url, manifest, enabled, scope, sid)

    fun toJson(): JSONObject = JSONObject().put("url", url).put("manifest", manifest).put("enabled", enabled).put("scope", scope.name).put("sid", sid ?: JSONObject.NULL)

    companion object {
        fun from(o: JSONObject) = Addon(o.getString("url"), o.getJSONObject("manifest"), o.optBoolean("enabled", true),
            runCatching { Scope.valueOf(o.optString("scope")) }.getOrDefault(Scope.ALL), o.str("sid"))
    }
}

data class Suggestion(val sid: String, val url: String, val name: String, val why: String, val scope: Scope, val token: String? = null)

object Addons {
    const val TMDB_URL = "https://tmdb.elfhosted.com/%7B%22language%22%3A%22pt-BR%22%7D/manifest.json"
    private const val TORRENTIO_VIDEO = "https://torrentio.strem.fun/providers=yts,eztv,rarbg,1337x,thepiratebay,kickasstorrents,torrentgalaxy,magnetdl,comando,bludv,micoleaodublado%7Clanguage=portuguese%7Csort=qualitysize%7Cqualityfilter=480p,other,scr,cam,unknown/manifest.json"
    private const val TORRENTIO_ANIME = "https://torrentio.strem.fun/providers=nyaasi,animetosho,tokyotosho,anidex%7Csort=qualitysize%7Cqualityfilter=480p,other,scr,cam,unknown/manifest.json"

    /** Os addons que vêm instalados: os mesmos dos apps de celular (anime e filmes), cada um na sua seção. */
    val SUGGESTED = listOf(
        Suggestion("tmdb", TMDB_URL, "The Movie Database", "Catálogo de filmes e séries em português: em alta, lançamentos, gêneros, temporadas e episódios.", Scope.VIDEO),
        Suggestion("torrentio-video", TORRENTIO_VIDEO, "Torrentio", "Filmes e séries em até 4K, inclusive dublados dos sites brasileiros (Comando, BluDV, Mico-Leão).", Scope.VIDEO),
        Suggestion("animesfhd", "https://animesfhd.net/stremio/manifest.json", "AnimesFHD", "Animes legendados e dublados em PT-BR, com links diretos.", Scope.ANIME),
        Suggestion("nika", "https://b4b91c1c2864-nika.baby-beamup.club/manifest.json", "Nika", "Links diretos de animes em português, legendados e dublados.", Scope.ANIME),
        Suggestion("animesbr", "https://animes-br-self.vercel.app/manifest.json", "Animes BR", "Episódios dublados e legendados em PT-BR.", Scope.ANIME),
        Suggestion("nyaa-br", "https://stremio-br-anime.onrender.com/manifest.json", "Nyaa Anime BR", "Torrents do Nyaa com legenda em português (Erai-raws e afins).", Scope.ANIME,
            token = "https://stremio-br-anime.onrender.com/generate-token"),
        Suggestion("aniscraper", "https://c5541ffce7d3-aniscraper.baby-beamup.club/manifest.json", "AniScraper (Nyaa)", "Pesquisa no Nyaa na hora: episódios recém-lançados em 1080p.", Scope.ANIME),
        Suggestion("torrentio-anime", TORRENTIO_ANIME, "Torrentio (anime)", "Nyaa, AnimeTosho e afins pelo índice do Torrentio.", Scope.ANIME),
        Suggestion("opensubtitles", "https://opensubtitles-v3.strem.io/manifest.json", "OpenSubtitles", "Legendas em português para quase tudo: o player escolhe PT-BR sozinho.", Scope.ALL),
    )

    const val KEY = "addons"
    const val OFFERED = "addons.offered"

    var list by mutableStateOf<List<Addon>>(emptyList())
        private set

    private var appContext: android.content.Context? = null

    fun init(ctx: android.content.Context) {
        appContext = ctx.applicationContext
        list = Store.arr(KEY).objects().mapNotNull { runCatching { Addon.from(it) }.getOrNull() }
    }

    fun save(l: List<Addon>) {
        list = l
        Store.putString(KEY, JSONArray(l.map { it.toJson() }).toString())
    }

    fun active(kind: Kind? = null) = list.filter { it.enabled && (kind == null || it.usedFor(kind)) }

    fun installedSuggestion(s: Suggestion) = list.any { it.sid == s.sid || it.url == s.url }

    /** Completa quando a instalação da abertura termina (as fileiras do catálogo esperam por ela na primeira vez). */
    val ready = kotlinx.coroutines.CompletableDeferred<Unit>()

    /** Na abertura: instala as sugestões ainda não oferecidas a este aparelho (as removidas não voltam). */
    suspend fun installDefaults() = try { runInstallDefaults() } finally { ready.complete(Unit) }

    private suspend fun runInstallDefaults() = coroutineScope {
        val first = Store.string(KEY) == null
        val offered = Store.arr(OFFERED).strings().toMutableSet()
        if (first) save(emptyList())
        SUGGESTED.filter { installedSuggestion(it) }.forEach { offered += it.sid }
        val todo = SUGGESTED.filter { it.sid !in offered }
        // primeiro os que respondem na hora (o catálogo já aparece); depois os que geram token (servidor que dorme)
        for (batch in listOf(todo.filter { it.token == null }, todo.filter { it.token != null })) {
            if (batch.isEmpty()) continue
            val got = batch.map { s -> async { runCatching { install(s) }.getOrNull()?.let { s to it } } }.awaitAll().filterNotNull()
            got.forEach { offered += it.first.sid }
            // na ordem das sugestões
            val add = got.map { it.second }.filter { a -> list.none { it.url == a.url || it.sid == a.sid } }
            if (add.isNotEmpty()) save(list + add)
            Store.putString(OFFERED, JSONArray(offered.toList()).toString())
            ready.complete(Unit)
        }
        Store.putString(OFFERED, JSONArray(offered.toList()).toString())
        installBundled(offered)
    }

    /**
     * Os addons do StreamHub do PC que vieram dentro deste APK (assets/personal-addons.json, gerado por
     * scripts/export-personal-addons.sh e fora do git), com os links pessoais. Entram uma vez; os removidos não voltam.
     */
    private suspend fun installBundled(offered: MutableSet<String>) = coroutineScope {
        val text = runCatching { appContext?.assets?.open("personal-addons.json")?.bufferedReader()?.use { it.readText() } }.getOrNull() ?: return@coroutineScope
        val all = runCatching { JSONArray(text).objects() }.getOrNull() ?: return@coroutineScope
        val todo = all.filter { it.optBoolean("enabled", true) }.sortedBy { it.optInt("position") }.filter { o ->
            val sid = "web:" + o.optString("manifestId")
            val url = runCatching { normalize(o.optString("url")) }.getOrNull()
            val dup = list.any { it.url == url || it.sid == sid || (it.id == o.optString("manifestId") && it.name == o.optString("name")) }
            if (dup) offered += sid
            !dup && sid !in offered && url != null
        }
        if (todo.isEmpty()) { Store.putString(OFFERED, JSONArray(offered.toList()).toString()); return@coroutineScope }
        val got = todo.map { o ->
            async { runCatching { WebImport.scopeFor(verify(o.optString("url"), Scope.ALL, "web:" + o.optString("manifestId"))) }.getOrNull()?.let { o to it } }
        }.awaitAll().filterNotNull()
        // os que responderam entram; os que falharam (servidor fora do ar) ficam para a próxima abertura
        got.forEach { offered += "web:" + it.first.optString("manifestId") }
        val add = got.map { it.second }.filter { a -> list.none { it.url == a.url } }
        if (add.isNotEmpty()) save(list + add)
        Store.putString(OFFERED, JSONArray(offered.toList()).toString())
    }

    /** Os addons que este APK traz embutidos, pela marca deles em [OFFERED]. */
    fun bundledSids(): Set<String> = runCatching {
        JSONArray(appContext!!.assets.open("personal-addons.json").bufferedReader().use { it.readText() }).objects().map { "web:" + it.optString("manifestId") }.toSet()
    }.getOrDefault(emptySet())

    suspend fun install(s: Suggestion): Addon {
        var url = s.url
        if (s.token != null) {
            val r = Http.postJson(s.token, JSONObject(), timeoutMs = 90_000)
            val t = r.str("token")
            if (t == null || !Regex("^[\\w-]{8,}$").matches(t)) throw Http.Failure("O addon não gerou o token: tente de novo")
            url = url.removeSuffix("/manifest.json") + "/$t/manifest.json"
        }
        return verify(url, s.scope, s.sid)
    }

    fun normalize(raw: String): String {
        var u = raw.trim().replace(Regex("^stremio://", RegexOption.IGNORE_CASE), "https://")
        if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(u)) throw Http.Failure("Digite o link do addon (https://… ou stremio://…)")
        u = u.replace(Regex("[?#].*$"), "")
        if (!u.endsWith("/manifest.json")) u = u.trimEnd('/') + "/manifest.json"
        return u
    }

    suspend fun verify(raw: String, scope: Scope = Scope.ALL, sid: String? = null): Addon {
        val url = normalize(raw)
        val m = Http.json(url, timeoutMs = 20_000)
        if (m.str("id") == null || m.str("name") == null || m.optJSONArray("resources") == null) throw Http.Failure("Isso não é o manifest de um addon")
        if (m.optJSONObject("behaviorHints")?.optBoolean("configurationRequired") == true)
            throw Http.Failure("Este addon precisa ser configurado no site dele: gere o link lá e digite aqui")
        if (!m.has("types")) m.put("types", JSONArray())
        return Addon(url, m, true, scope, sid)
    }

    fun add(a: Addon) = save(list.filter { it.url != a.url } + a)
    fun remove(a: Addon) = save(list.filter { it.url != a.url })
    fun toggle(a: Addon) = save(list.map { if (it.url == a.url) it.copy(enabled = !it.enabled) else it })

    // ------------------------------------------------------------------ ids e endereços

    private fun supports(a: Addon, resource: String, types: List<String>, id: String): String? {
        for (r in a.resources) {
            if (r.name != resource) continue
            val rTypes = r.types ?: a.types
            val prefixes = r.idPrefixes ?: a.idPrefixes
            if (!prefixes.isNullOrEmpty() && prefixes.none { id.startsWith(it) }) continue
            types.firstOrNull { it in rTypes }?.let { return it }
        }
        return null
    }

    /** O primeiro id da lista que o addon aceita (cada addon entende uns: Kitsu, IMDb, AniList…). */
    fun pick(a: Addon, resource: String, types: List<String>, ids: List<String>): Pair<String, String>? {
        for (id in ids) supports(a, resource, types, id)?.let { return it to id }
        return null
    }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun resourceUrl(a: Addon, resource: String, type: String, id: String, extra: String? = null): String {
        // ids com ":" (kitsu:123:4) vão sem codificar os dois-pontos, como os addons esperam
        val safe = enc(id).replace("%3A", ":").replace("%3a", ":")
        return "${a.base}/$resource/$type/$safe${if (extra != null) "/$extra" else ""}.json"
    }

    // ------------------------------------------------------------------ catálogos e detalhes

    /** O catálogo {@code id} do tipo pedido, no primeiro addon ativo que o tenha. */
    fun findCatalog(type: String, id: String): Pair<Addon, Catalog>? {
        for (a in active(Kind.MOVIE)) a.catalogs.firstOrNull { it.type == type && it.id == id }?.let { return a to it }
        return null
    }

    suspend fun catalog(a: Addon, c: Catalog, search: String? = null, genre: String? = null, skip: Int = 0): List<JSONObject> {
        val parts = listOfNotNull(search?.let { "search=" + enc(it) }, genre?.let { "genre=" + enc(it) }, if (skip > 0) "skip=$skip" else null)
        val extra = parts.takeIf { it.isNotEmpty() }?.joinToString("&")
        val d = Http.json(resourceUrl(a, "catalog", c.type, c.id, extra), timeoutMs = if (search != null) 10_000 else 20_000, ttlMs = 30 * 60_000L, persist = search == null)
        return d.arr("metas").objects().filter { it.str("id") != null && it.str("name") != null }
    }

    suspend fun meta(type: String, id: String): JSONObject {
        var last: Exception? = null
        for (a in active(Kind.MOVIE)) {
            val chosen = pick(a, "meta", listOf(type), listOf(id)) ?: continue
            try {
                val d = Http.json(resourceUrl(a, "meta", chosen.first, id), timeoutMs = 20_000, ttlMs = 60 * 60_000L, persist = true)
                d.obj("meta")?.let { return it }
            } catch (e: Exception) { last = e }
        }
        throw last ?: Http.Failure("Nenhum addon instalado tem os detalhes deste título")
    }

    // ------------------------------------------------------------------ fontes

    @Immutable
    data class Result(val addon: Addon, val sources: List<Source>, val error: String? = null, val skipped: Boolean = false)

    suspend fun streamsFrom(a: Addon, types: List<String>, ids: List<String>, kind: Kind): Result {
        val chosen = pick(a, "stream", types, ids) ?: return Result(a, emptyList(), skipped = true)
        return try {
            // 15 s: um addon lento não segura a lista (os outros já aparecem antes)
            val d = Http.json(resourceUrl(a, "stream", chosen.first, chosen.second), timeoutMs = 15_000, ttlMs = 10 * 60_000L)
            Result(a, d.arr("streams").objects().mapNotNull { Streams.parse(it, a, kind, TorBox.on) })
        } catch (e: Exception) {
            Result(a, emptyList(), error = Http.friendly(e))
        }
    }

    /** Fontes de um addon: pelos ids que ele entende ou, se não entender nenhum, pela ponte de nome. */
    suspend fun streamsFor(a: Addon, q: Lookup): Result {
        if (!a.has("stream") || pick(a, "stream", q.types, q.ids) != null || q.titles.isEmpty()) return streamsFrom(a, q.types, q.ids, q.kind)
        val ids = try { bridge(a, q) } catch (e: Exception) { return Result(a, emptyList(), error = Http.friendly(e)) }
        if (ids.isEmpty()) return Result(a, emptyList(), skipped = true)
        val results = coroutineScope { ids.map { (t, id) -> async { streamsFrom(a, listOf(t), listOf(id), q.kind) } }.awaitAll() }
        val sources = results.flatMap { it.sources }
        return Result(a, sources, error = if (sources.isEmpty()) results.firstOrNull { it.error != null }?.error else null)
    }

    // ------------------------------------------------------------------ ponte por nome (addons com ids próprios)

    fun norm(t: String): String = Normalizer.normalize(t.lowercase(), Normalizer.Form.NFD).replace(Regex("[\\u0300-\\u036f]"), "")
        .replace(Regex("\\((dublado|legendado|dub|leg)\\)"), "").replace(Regex("[^a-z0-9]+"), " ").trim()

    fun baseTitle(t: String): String = norm(t)
        .replace(Regex("\\b(season|temporada|part|parte|cour)\\s*\\d+\\b"), "")
        .replace(Regex("\\b\\d+(st|nd|rd|th)\\s*(season|part|cour)\\b"), "")
        .replace(Regex("\\b(ii|iii|iv)\\b$"), "").replace(Regex("\\s+"), " ").trim()

    /**
     * Procura o título no catálogo do addon pelo nome e, numa série, o episódio. Aceita o título exato (com o ano
     * perto) ou o nome-base da série, quando o site guarda todas as temporadas num título só.
     */
    private suspend fun bridge(a: Addon, q: Lookup): List<Pair<String, String>> = coroutineScope {
        val movie = q.episode == null
        // "tv" e "channel" são canais ao vivo (King Cine): nunca têm o episódio procurado
        val cats = a.catalogs.filter { it.searchable && (if (movie) it.type == "movie" else it.type !in setOf("movie", "tv", "channel")) }
        val titles = q.titles.filter { it.isNotBlank() }.distinct()
        val exact = titles.map { norm(it) }.filter { it.length >= 2 }.toSet()
        val bases = if (movie) emptySet() else titles.map { baseTitle(it) }.filter { it.length >= 2 && it !in exact }.toSet()
        if (cats.isEmpty() || exact.isEmpty()) return@coroutineScope emptyList()
        val found = LinkedHashMap<String, Pair<JSONObject, Boolean>>()
        val queries = (titles.take(2) + bases.take(1)).distinct()
        // todos os nomes ao mesmo tempo (um depois do outro, a busca levava o triplo)
        val byTitle = queries.map { title -> cats.map { c -> async { runCatching { catalog(a, c, title) }.getOrDefault(emptyList()) } } }
            .map { it.awaitAll() }
        for (lists in byTitle) {
            for (m in lists.flatten()) {
                val n = norm(m.optString("name"))
                val year = m.optString("releaseInfo").take(4).toIntOrNull()
                val id = m.optString("id")
                if (n in exact && (q.year == null || year == null || kotlin.math.abs(year - q.year) <= 1)) found[id] = m to true
                else if (n in bases && id !in found) found[id] = m to false
            }
            if (found.values.any { it.second }) break
        }
        val all = found.values.toList()
        val matches = (if (all.any { it.second }) all.filter { it.second } else all).take(3)
        if (movie) return@coroutineScope matches.map { it.first.optString("type") to it.first.optString("id") }
        matches.map { (m, isExact) ->
            async {
                runCatching {
                    val d = Http.json(resourceUrl(a, "meta", m.optString("type"), m.optString("id")), timeoutMs = 10_000, ttlMs = 6 * 3600_000L, persist = true)
                    episodeIn(d.obj("meta")?.arr("videos").objects(), q, isExact)?.let { m.optString("type") to it }
                }.getOrNull()
            }
        }.awaitAll().filterNotNull()
    }

    /** O episódio certo na lista do addon (id do vídeo). */
    fun episodeIn(videos: List<JSONObject>, q: Lookup, exact: Boolean): String? {
        val vids = videos.filter { (it.int("season") ?: 1) > 0 }.sortedWith(compareBy({ it.int("season") ?: 1 }, { it.int("episode") ?: 0 }))
        val seasons = vids.map { it.int("season") ?: 1 }.toSet()
        // mesmo título: o episódio pela posição na lista inteira. Cada site divide as temporadas do seu jeito (no One
        // Piece, a "temporada 22, episódio 15" do TVDB é outro episódio no AnimesFHD), mas a sequência é a mesma.
        if (exact) return (if (seasons.size <= 1) vids.firstOrNull { it.int("episode") == q.episode } ?: vids.getOrNull(q.episode!! - 1)
            else vids.getOrNull(q.episode!! - 1))?.str("id")
        // título-base (o site junta as temporadas num título só): pela temporada e episódio da série
        if (q.season != null && q.seasonEpisode != null && seasons.size > 1) {
            vids.firstOrNull { (it.int("season") ?: 1) == q.season && it.int("episode") == q.seasonEpisode }?.let { return it.str("id") }
        }
        if (q.absolute != null && seasons.size <= 1) return vids.firstOrNull { it.int("episode") == q.absolute }?.str("id")
        return null
    }

    // ------------------------------------------------------------------ legendas

    @Immutable
    data class Subtitle(val url: String, val lang: String, val label: String)

    private val LANG = mapOf("pob" to "Português (Brasil)", "pt-br" to "Português (Brasil)", "ptbr" to "Português (Brasil)", "pb" to "Português (Brasil)",
        "por" to "Português", "pt" to "Português", "eng" to "Inglês", "en" to "Inglês")
    private fun isBr(l: String) = Regex("^(pob|pt-br|pt_br|ptbr|pb)$", RegexOption.IGNORE_CASE).matches(l)
    private fun isPt(l: String) = isBr(l) || Regex("^(por|pt)$", RegexOption.IGNORE_CASE).matches(l)
    private val RELEASE_TOKEN = Regex("^(2160p|1080p|720p|480p|webdl|webrip|web|hdtv|bluray|bdrip|brrip|remux|x264|x265|h264|h265|hevc|avc|amzn|nf|cr|dsnp|hmax|atvp)$")

    private fun stripExt(n: String) = n.lowercase().replace(Regex("\\.(mkv|mp4|avi|m4v|webm|srt|ass|ssa|vtt|sub)$"), "").replace(Regex("\\.(hi|pb|pt|br|por|pt-br)$"), "")

    private fun releaseGroup(name: String): String? {
        val n = stripExt(name)
        Regex("^\\[([^\\]]+)\\]").find(n)?.let { return it.groupValues[1] }
        val dash = n.lastIndexOf('-')
        if (dash > 0 && dash < n.length - 1) {
            val g = n.substring(dash + 1).replace(Regex("[\\[\\]() ].*$"), "")
            if (Regex("^[a-z0-9]{2,15}$").matches(g)) return g
        }
        return null
    }

    private fun tokens(s: String) = s.replace("web-dl", "webdl").replace(Regex("h\\.26"), "h26").split(Regex("[^a-z0-9]+")).toSet()

    /** Quanto o release da legenda combina com o do vídeo: mesmo grupo vale 3; resolução, fonte e codec, 1 cada. */
    private fun similarity(video: String, release: String?): Int {
        if (release == null) return 0
        val v = stripExt(video)
        val r = stripExt(release)
        var score = 0
        val gv = releaseGroup(v)
        if (gv != null && gv == releaseGroup(r)) score += 3
        val vt = tokens(v)
        for (t in tokens(r)) if (RELEASE_TOKEN.matches(t) && t in vt) score++
        return score
    }

    private data class Found(val url: String, val lang: String, val from: String, val release: String?, val order: Int)

    /**
     * Legendas em português (PT-BR primeiro) e algumas em inglês, dos addons de legenda e da própria fonte. Com o
     * arquivo conhecido (nome e hash do OpenSubtitles), os addons acham a legenda feita para ele.
     */
    suspend fun subtitles(kind: Kind, types: List<String>, ids: List<String>, source: Source? = null, filename: String? = null, videoHash: String? = null, videoSize: Long? = null): List<Subtitle> = coroutineScope {
        var order = 0
        val found = ArrayList<Found>()
        source?.subtitles?.forEach { found += Found(it.first, it.second, source.addon, null, order++) }
        val file = filename ?: source?.filename
        val extra = listOfNotNull(
            videoHash?.let { "videoHash=" + enc(it) }, if (videoHash != null && videoSize != null) "videoSize=$videoSize" else null,
            file?.let { "filename=" + enc(it) },
        ).takeIf { it.isNotEmpty() }?.joinToString("&")
        val lists = active(kind).map { a ->
            async {
                val chosen = pick(a, "subtitles", types, ids) ?: return@async emptyList<Found>()
                runCatching {
                    Http.json(resourceUrl(a, "subtitles", chosen.first, chosen.second, extra), timeoutMs = 12_000, ttlMs = 30 * 60_000L)
                        .arr("subtitles").objects().mapNotNull { s -> s.str("url")?.let { Found(it, s.optString("lang"), a.name, s.str("release") ?: s.str("SubFileName"), 0) } }
                }.getOrDefault(emptyList())
            }
        }.awaitAll()
        for (l in lists) for (f in l) found += f.copy(order = order++)
        rank(found, file)
    }

    private fun rank(found: List<Found>, filename: String?): List<Subtitle> {
        fun r(l: String) = if (isBr(l)) 0 else if (isPt(l)) 1 else if (Regex("^(eng|en)$", RegexOption.IGNORE_CASE).matches(l)) 2 else 3
        val seen = HashSet<String>()
        val counts = HashMap<String, Int>()
        return found.filter { r(it.lang) < 3 && seen.add(it.url) }
            .map { it to (if (filename != null) similarity(filename, it.release) else 0) }
            .sortedWith(compareBy<Pair<Found, Int>>({ r(it.first.lang) }, { -it.second }, { it.first.order }))
            .filter { (s, _) -> val n = (counts[s.lang] ?: 0) + 1; counts[s.lang] = n; if (r(s.lang) < 2) n <= 12 else n <= 3 }
            .map { (s, sim) ->
                val same = filename != null && sim >= 3
                Subtitle(s.url, if (isBr(s.lang)) "pt-BR" else if (isPt(s.lang)) "pt" else "en",
                    "${LANG[s.lang.lowercase()] ?: s.lang} · ${s.from}${if (same) " · mesma versão" else ""}")
            }
    }
}

/**
 * O que se sabe do vídeo para achar as fontes: ids (em ordem de preferência) e, para a ponte por nome, títulos, ano e
 * a posição do episódio (temporada/episódio na série e número absoluto).
 */
@Immutable
data class Lookup(
    val kind: Kind, val types: List<String>, val ids: List<String>, val titles: List<String> = emptyList(), val year: Int? = null,
    val episode: Int? = null, val season: Int? = null, val seasonEpisode: Int? = null, val absolute: Int? = null,
)

/** Espera no máximo {@code ms}; sem resposta, segue com {@code fallback}. */
suspend fun <T> within(ms: Long, fallback: T, block: suspend () -> T): T = withTimeoutOrNull(ms) { runCatching { block() }.getOrNull() } ?: fallback
