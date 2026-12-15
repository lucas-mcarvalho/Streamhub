package com.streamhub.hub

import androidx.compose.runtime.Immutable

/** Uma fileira de cartazes: título e como buscar cada página. */
@Immutable
class RowDef(val key: String, val title: String, val pageSize: Int = 20, val subtitle: String? = null, val load: suspend (page: Int) -> List<Item>)

/** As fileiras de cada aba. Filmes e séries vêm do TMDB (addon instalado com o app); animes, da AniList. */
object Rows {
    private fun tmdb(key: String, title: String, type: String, catalog: String, genre: String? = null) = RowDef(key, title) { page ->
        // primeira abertura: o addon do TMDB ainda está sendo instalado
        if (Addons.findCatalog(type, catalog) == null) kotlinx.coroutines.withTimeoutOrNull(60_000) { Addons.ready.await() }
        val (a, c) = Addons.findCatalog(type, catalog) ?: throw Http.Failure("Instale o addon The Movie Database (Ajustes → Addons) para ver o catálogo")
        Addons.catalog(a, c, genre = genre, skip = page * 20).mapNotNull { Item.fromMeta(it, type) }
    }

    private fun anime(key: String, title: String, sort: String, season: Pair<String, Int>? = null, genre: String? = null) = RowDef(key, title, 24) { page ->
        AniList.list(sort, season = season?.first, year = season?.second, genre = genre, page = page + 1).map { it.item() }
    }

    val trendingMovies = tmdb("filmes-alta", "Filmes em alta", "movie", "tmdb.trending")
    val trendingSeries = tmdb("series-alta", "Séries em alta", "series", "tmdb.trending")
    val trendingAnime = anime("animes-alta", "Animes em alta", "TRENDING_DESC")
    val seasonAnime = anime("animes-temporada", "Animes da temporada", "POPULARITY_DESC", AniList.currentSeason())

    val home = listOf(
        trendingMovies, trendingSeries, trendingAnime,
        tmdb("filmes-novos", "Lançamentos", "movie", "tmdb.latest"),
        seasonAnime,
        tmdb("nacionais", "Filmes em português", "movie", "tmdb.language", "Portuguese"),
    )

    val movies = listOf(
        trendingMovies,
        tmdb("filmes-novos", "Lançamentos", "movie", "tmdb.latest"),
        tmdb("filmes-pop", "Populares", "movie", "tmdb.top"),
        tmdb("nacionais", "Filmes em português", "movie", "tmdb.language", "Portuguese"),
        tmdb("acao", "Ação", "movie", "tmdb.top", "Ação"),
        tmdb("comedia", "Comédia", "movie", "tmdb.top", "Comédia"),
        tmdb("animacao", "Animação", "movie", "tmdb.top", "Animação"),
        tmdb("terror", "Terror", "movie", "tmdb.top", "Terror"),
        tmdb("ficcao", "Ficção científica", "movie", "tmdb.top", "Ficção científica"),
        tmdb("romance", "Romance", "movie", "tmdb.top", "Romance"),
        tmdb("familia", "Família", "movie", "tmdb.top", "Família"),
        tmdb("documentario", "Documentários", "movie", "tmdb.top", "Documentário"),
    )

    val series = listOf(
        trendingSeries,
        tmdb("series-novas", "Séries novas", "series", "tmdb.latest"),
        tmdb("series-pop", "Populares", "series", "tmdb.top"),
        tmdb("series-drama", "Drama", "series", "tmdb.top", "Drama"),
        tmdb("series-comedia", "Comédia", "series", "tmdb.top", "Comédia"),
        tmdb("series-crime", "Crime", "series", "tmdb.top", "Crime"),
        tmdb("series-acao", "Ação e aventura", "series", "tmdb.top", "Action & Adventure"),
        tmdb("series-scifi", "Ficção científica e fantasia", "series", "tmdb.top", "Sci-Fi & Fantasy"),
        tmdb("series-animacao", "Animação", "series", "tmdb.top", "Animação"),
        tmdb("series-reality", "Reality", "series", "tmdb.top", "Reality"),
    )

    val animes = listOf(
        trendingAnime,
        seasonAnime,
        anime("animes-pop", "Mais populares", "POPULARITY_DESC"),
        anime("animes-top", "Mais bem avaliados", "SCORE_DESC"),
    ) + listOf("Action", "Romance", "Comedy", "Fantasy", "Sci-Fi", "Slice of Life", "Sports", "Mystery", "Horror").map {
        anime("anime-$it", AniList.genrePt(it), "POPULARITY_DESC", genre = it)
    }

    // ------------------------------------------------------------------ categorias (filtro do catálogo)

    private val GENRE_PT = mapOf(
        "Action & Adventure" to "Ação e aventura", "Sci-Fi & Fantasy" to "Ficção científica e fantasia", "Kids" to "Infantil",
        "News" to "Notícias", "Soap" to "Novelas", "Talk" to "Talk show", "War & Politics" to "Guerra e política",
    )
    private val MOVIE_GENRES = listOf("Ação", "Aventura", "Animação", "Comédia", "Crime", "Documentário", "Drama", "Família", "Fantasia", "Faroeste",
        "Ficção científica", "Guerra", "História", "Mistério", "Música", "Romance", "Terror", "Thriller")
    private val SERIES_GENRES = listOf("Action & Adventure", "Animação", "Comédia", "Crime", "Documentário", "Drama", "Família", "Kids", "Mistério",
        "Reality", "Sci-Fi & Fantasy", "War & Politics", "Faroeste")

    /** As categorias de cada tipo: (texto na tela, valor que o catálogo aceita). Filmes e séries vêm do próprio addon do TMDB. */
    fun genreOptions(kind: Kind): List<Pair<String, String>> = when (kind) {
        Kind.ANIME -> AniList.GENRES.map { AniList.genrePt(it) to it }
        else -> {
            val type = if (kind == Kind.MOVIE) "movie" else "series"
            val live = Addons.findCatalog(type, "tmdb.top")?.second?.genres.orEmpty()
            live.ifEmpty { if (kind == Kind.MOVIE) MOVIE_GENRES else SERIES_GENRES }.map { (GENRE_PT[it] ?: it) to it }
        }
    }

    /** Como ordenar uma categoria. */
    fun sortOptions(kind: Kind): List<String> = if (kind == Kind.ANIME) listOf("Populares", "Mais bem avaliados", "Em alta") else listOf("Populares", "Lançamentos")

    /** Todos os títulos de uma categoria, na ordem escolhida (página a página). */
    fun category(kind: Kind, genre: String, sort: Int): RowDef {
        val key = "cat:${kind.name}:$genre:$sort"
        return when (kind) {
            Kind.ANIME -> anime(key, genre, listOf("POPULARITY_DESC", "SCORE_DESC", "TRENDING_DESC")[sort.coerceIn(0, 2)], genre = genre)
            Kind.MOVIE -> tmdb(key, genre, "movie", if (sort == 1) "tmdb.latest" else "tmdb.top", genre)
            Kind.SERIES -> tmdb(key, genre, "series", if (sort == 1) "tmdb.latest" else "tmdb.top", genre)
        }
    }

    /** Busca: filmes e séries nos catálogos do TMDB que aceitam busca; animes na AniList. */
    suspend fun search(q: String, kind: Kind): List<Item> = when (kind) {
        Kind.ANIME -> AniList.list("SEARCH_MATCH", search = q, per = 30).map { it.item() }
        else -> {
            val type = if (kind == Kind.MOVIE) "movie" else "series"
            val cats = Addons.active(Kind.MOVIE).flatMap { a -> a.catalogs.filter { it.type == type && it.searchable }.map { a to it } }
            // o TMDB primeiro (é o que tem os detalhes em português)
            val (a, c) = cats.firstOrNull { it.first.url == Addons.TMDB_URL } ?: cats.firstOrNull() ?: return emptyList()
            Addons.catalog(a, c, search = q).mapNotNull { Item.fromMeta(it, type) }
        }
    }
}
