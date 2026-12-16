package com.streamhub.catalog;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.streamhub.config.ApiException;

@Service
public class CatalogService {
    private static final Pattern YEAR = Pattern.compile("\\((\\d{4})\\)");
    private static final Pattern NOISE = Pattern.compile(
        "(?i)\\b(1080p|720p|2160p|4k|web-?dl|web-?rip|blu-?ray|dual|multi|legendado|dublado|hevc|x26[45]|h\\.?26[45]|aac\\d?(\\.\\d)?|complete|completo|batch)\\b.*|\\[[^\\]]*\\]|\\([^)]*\\)|[-_.]+");

    private final TmdbClient tmdb;
    private final AniListClient anilist;
    private final OverviewLocalizer localizer;
    private record Entry(Object value, long expires) {}

    private final ConcurrentHashMap<String, Entry> cache = new ConcurrentHashMap<>();

    /** Cache em memória com validade: evita estourar o limite de requisições do AniList/TMDB. Falhas não são guardadas. */
    @SuppressWarnings("unchecked")
    private <T> T cached(String key, long ttlSeconds, Supplier<T> loader) {
        Entry e = cache.get(key);
        if (e != null && e.expires() > System.currentTimeMillis()) return (T) e.value();
        T v = loader.get();
        cache.put(key, new Entry(v, System.currentTimeMillis() + ttlSeconds * 1000));
        return v;
    }

    private final ConcurrentHashMap<String, Optional<CatalogItem>> matchCache = new ConcurrentHashMap<>();

    public CatalogService(TmdbClient tmdb, AniListClient anilist, OverviewLocalizer localizer) {
        this.tmdb = tmdb;
        this.anilist = anilist;
        this.localizer = localizer;
    }

    private Section section(String key, String title, Supplier<List<CatalogItem>> s) {
        return section("section:" + key + ":" + title, key, title, s);
    }

    private Section section(String cacheKey, String key, String title, Supplier<List<CatalogItem>> s) {
        try {
            return new Section(key, title, cached(cacheKey, 600, () -> localizer.localize(s.get(), 8)), null);
        } catch (Exception e) {
            return new Section(key, title, List.of(), e.getMessage());
        }
    }

    /** mode: cinema (filmes e séries), anime, ou vazio (uma amostra de cada, para a tela inicial). */
    public List<Section> home(String mode) {
        if ("anime".equals(mode)) {
            return List.of(
                section("trending", "Em alta agora", anilist::trending),
                section("airing", "Em exibição", anilist::airing),
                section("top", "Mais bem avaliados", anilist::topRated),
                section("popular", "Populares de todos os tempos", () -> anilist.popular(1)));
        }
        if ("cinema".equals(mode)) {
            return List.of(
                section("movies", "Filmes em alta", () -> tmdb.trending("movie")),
                section("series", "Séries em alta", () -> tmdb.trending("tv")),
                section("topMovies", "Filmes mais bem avaliados", () -> tmdb.topRated("movie", 1)),
                section("topSeries", "Séries mais bem avaliadas", () -> tmdb.topRated("tv", 1)));
        }
        return List.of(
            section("movies", "Filmes em alta", () -> tmdb.trending("movie")),
            section("series", "Séries em alta", () -> tmdb.trending("tv")),
            section("anime", "Animes em alta", anilist::trending));
    }

    public List<Section> search(String q) {
        return List.of(
            section("search:m:" + q, "movies", "Filmes", () -> tmdb.search("movie", q, 1)),
            section("search:s:" + q, "series", "Séries", () -> tmdb.search("tv", q, 1)),
            section("search:a:" + q, "anime", "Animes", () -> anilist.search(q, 1)));
    }

    public List<CatalogItem> discover(String kind, String q, String sort, String genre, int page) {
        return cached("discover:" + kind + "|" + q + "|" + sort + "|" + genre + "|" + page, 600, () -> localizer.localize(doDiscover(kind, q, sort, genre, page), 8));
    }

    private List<CatalogItem> doDiscover(String kind, String q, String sort, String genre, int page) {
        boolean hasQ = q != null && !q.isBlank();
        String g = genre == null || genre.isBlank() ? null : genre;
        return switch (kind.toUpperCase()) {
            case "MOVIE" -> hasQ ? tmdb.search("movie", q, page) : tmdb.discover("movie", sort, g, page);
            case "SERIES" -> hasQ ? tmdb.search("tv", q, page) : tmdb.discover("tv", sort, g, page);
            case "ANIME" -> hasQ ? anilist.search(q, page) : anilist.discover(sort, g, page);
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "BAD_KIND", "Tipo inválido: " + kind);
        };
    }

    public List<Genre> genres(String kind) {
        return cached("genres:" + kind, 86400, () -> doGenres(kind));
    }

    private List<Genre> doGenres(String kind) {
        return switch (kind.toUpperCase()) {
            case "MOVIE" -> tmdb.genreList("movie");
            case "SERIES" -> tmdb.genreList("tv");
            case "ANIME" -> anilist.genres();
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "BAD_KIND", "Tipo inválido: " + kind);
        };
    }

    public TitleDetails details(String source, String type, String id) {
        return cached("details:" + source + type + id, 1800, () -> doDetails(source, type, id));
    }

    private TitleDetails doDetails(String source, String type, String id) {
        if (source.equals("anilist")) {
            CatalogItem anime = localizer.localize(anilist.details(id));
            String tvId = animeTvId(anime);
            List<Season> seasons = List.of();
            if (tvId != null) {
                try { seasons = new ArrayList<>(tmdb.seasons(tvId)); } catch (Exception ignored) { tvId = null; }
            }
            // o TMDB costuma juntar as temporadas de anime numa só; a cadeia de sequências do AniList mostra todas
            if (anime.format() == null || List.of("TV", "TV_SHORT", "ONA").contains(anime.format())) {
                try {
                    List<Season> chain = anilist.seasonChain(Integer.parseInt(id));
                    if (chain.size() > seasons.size()) { seasons = chain; tvId = null; }
                } catch (Exception e) {
                    org.slf4j.LoggerFactory.getLogger(CatalogService.class).warn("Temporadas do AniList indisponíveis para {}: {}", id, e.toString());
                }
            }
            return new TitleDetails(anime, seasons, List.of(), List.of(), tvId, searchTitles(anime.title(), anime.originalTitle()));
        }
        CatalogItem item = tmdb.details(type, id);
        List<Person> directors = List.of(), cast = List.of();
        try {
            var credits = tmdb.credits(type, id);
            directors = credits.getKey();
            cast = credits.getValue();
        } catch (Exception ignored) {
            // elenco é complementar: a página abre mesmo sem ele
        }
        boolean tv = type.equals("tv");
        String english = null;
        try { english = tmdb.englishTitle(type, id); } catch (Exception ignored) { }
        return new TitleDetails(item, tv ? new ArrayList<>(tmdb.seasons(id)) : List.of(), directors, cast, tv ? id : null,
            searchTitles(english, item.originalTitle(), item.title()));
    }

    private static final Pattern LATIN = Pattern.compile("[\\p{IsLatin}\\p{N}\\p{P}\\p{Zs}\\p{S}]+");

    /** Nomes distintos para a busca de downloads; títulos em outra escrita (japonês, coreano…) ficam de fora. */
    static List<String> searchTitles(String... names) {
        List<String> out = new ArrayList<>();
        for (String n : names) {
            if (n == null || n.isBlank() || !LATIN.matcher(n).matches()) continue;
            String t = n.trim();
            if (out.stream().noneMatch(o -> o.equalsIgnoreCase(t))) out.add(t);
        }
        return out;
    }

    /** Série do TMDB que corresponde a um anime do AniList (só formatos de série); nulo sem TMDB ou sem resultado. */
    private String animeTvId(CatalogItem anime) {
        if (anime.format() != null && !List.of("TV", "TV_SHORT", "ONA").contains(anime.format())) return null;
        List<String> names = new ArrayList<>();
        if (anime.originalTitle() != null) names.add(anime.originalTitle());
        if (anime.title() != null && !anime.title().equals(anime.originalTitle())) names.add(anime.title());
        for (String n : names) {
            try {
                Optional<String> found = tmdb.findTvId(n, anime.year());
                if (found.isPresent()) return found.get();
            } catch (Exception e) {
                return null;   // TMDB não configurado: a página segue sem temporadas
            }
        }
        return null;
    }

    public List<Episode> episodes(String id, int season) { return tmdb.episodes(id, season); }

    /** Guia de episódios (título, descrição, imagem e duração) da série que corresponde a uma pasta da biblioteca. */
    public List<GuideEpisode> episodeGuide(String folderName, String kind) {
        return cached("guide:" + folderName.toLowerCase() + "|" + kind, 6 * 3600, () -> doGuide(folderName, kind));
    }

    /** Série do TMDB de uma pasta da biblioteca (a mesma usada pelo guia de episódios); vazio se não achar. */
    public Optional<String> folderTvId(String folderName, String kind) {
        Optional<CatalogItem> m = match(folderName, kind);
        if (m.isPresent() && "tmdb".equals(m.get().source()) && "tv".equals(m.get().type())) return Optional.of(m.get().id());
        // animes vêm do AniList: procura a mesma série no TMDB pelo título
        List<String> names = new ArrayList<>();
        m.ifPresent(i -> { if (i.title() != null) names.add(i.title()); if (i.originalTitle() != null) names.add(i.originalTitle()); });
        names.add(NOISE.matcher(folderName).replaceAll(" ").replaceAll("\\s+", " ").trim());
        Integer year = m.map(CatalogItem::year).orElse(null);
        for (String n : names) {
            Optional<String> tvId = tmdb.findTvId(n, year);
            if (tvId.isPresent()) return tvId;
        }
        return Optional.empty();
    }

    private List<GuideEpisode> doGuide(String folderName, String kind) {
        try {
            String tvId = folderTvId(folderName, kind).orElse(null);
            if (tvId == null) return List.of();
            List<GuideEpisode> out = new ArrayList<>();
            int absolute = 0;
            for (Season sn : tmdb.seasons(tvId)) {
                for (Episode e : tmdb.episodes(tvId, sn.number())) {
                    out.add(new GuideEpisode(sn.number(), e.number(), ++absolute, e.name(), e.overview(), e.stillUrl(), e.runtime()));
                }
            }
            return out;
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(CatalogService.class).warn("Guia de episódios indisponível para '{}': {}", folderName, e.toString());
            return List.of();   // sem TMDB configurado ou série não encontrada: a biblioteca segue sem o guia
        }
    }

    /** Encontra o título do catálogo que corresponde ao nome de uma pasta da biblioteca (ex.: "ONE PIECE (1999)"). */
    public Optional<CatalogItem> match(String folderName, String kind) {
        String key = (folderName + "|" + kind).toLowerCase();
        Optional<CatalogItem> cached = matchCache.get(key);
        if (cached != null) return cached;
        Matcher ym = YEAR.matcher(folderName);
        Integer year = ym.find() ? Integer.valueOf(ym.group(1)) : null;
        String name = NOISE.matcher(folderName).replaceAll(" ").replaceAll("\\s+", " ").trim();
        if (name.isBlank()) return Optional.empty();
        List<CatalogItem> candidates = new ArrayList<>();
        boolean anyOk = false;
        String k = kind == null ? "GENERAL" : kind.toUpperCase();
        if (k.equals("ANIME") || k.equals("GENERAL")) {
            try { candidates.addAll(anilist.search(name, 1)); anyOk = true; } catch (Exception ignored) { }
        }
        if (k.equals("SERIES") || k.equals("GENERAL")) {
            try { candidates.addAll(tmdb.search("tv", name, 1)); anyOk = true; } catch (Exception ignored) { }
        }
        if (k.equals("MOVIE") || k.equals("GENERAL")) {
            try { candidates.addAll(tmdb.search("movie", name, 1)); anyOk = true; } catch (Exception ignored) { }
        }
        Optional<CatalogItem> best = Optional.empty();
        String norm = name.toLowerCase();
        if (year != null) {
            final Integer y = year;
            best = candidates.stream().filter(c -> y.equals(c.year()) && titleMatches(c, norm)).findFirst();
        }
        if (best.isEmpty()) best = candidates.stream().filter(c -> titleMatches(c, norm)).findFirst();
        if (best.isEmpty()) best = candidates.stream().findFirst();
        best = best.map(localizer::localize);
        if (anyOk) matchCache.put(key, best);
        return best;
    }

    private static boolean titleMatches(CatalogItem c, String norm) {
        return (c.title() != null && c.title().toLowerCase().contains(norm))
            || (c.originalTitle() != null && c.originalTitle().toLowerCase().contains(norm));
    }
}
