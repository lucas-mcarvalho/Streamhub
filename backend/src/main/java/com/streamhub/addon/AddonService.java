package com.streamhub.addon;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.streamhub.addon.StreamParser.AddonStream;
import com.streamhub.addon.StreamParser.ExtSub;
import com.streamhub.addon.StreamParser.Parsed;
import com.streamhub.catalog.CatalogService;
import com.streamhub.catalog.TitleDetails;
import com.streamhub.catalog.TmdbClient;
import com.streamhub.config.ApiException;
import com.streamhub.config.CryptoService;
import com.streamhub.config.J;

import tools.jackson.databind.json.JsonMapper;

/**
 * Addons no protocolo do Stremio (o mesmo do Nuvio): instalação pelo endereço do manifest, catálogos, metadados,
 * fontes de vídeo e legendas. Cada addon é consultado em paralelo; um addon lento ou fora do ar não derruba os outros.
 */
@Service
public class AddonService {
    private static final Logger log = LoggerFactory.getLogger(AddonService.class);
    /** Addon oficial de metadados do Stremio: também é a "loja" de addons (recurso addon_catalog). */
    public static final String CINEMETA = "https://v3-cinemeta.strem.io/manifest.json";
    private static final long STREAM_TIMEOUT_MS = 25_000;
    /** Fontes de um addon para um vídeo ficam guardadas por este tempo: reabrir o episódio (ou o próximo, pré-carregado) é imediato. */
    private static final long STREAM_RESULT_TTL_MS = 10 * 60_000L;

    private final AddonRepository repo;
    private final AddonClient client;
    private final CryptoService crypto;
    private final TmdbClient tmdb;
    private final CatalogService catalog;
    private final JsonMapper json = JsonMapper.builder().build();
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();

    private record Cached<T>(T value, long expires) {}

    private final Map<String, Cached<Parsed>> streamCache = new ConcurrentHashMap<>();
    /** Resposta de cada addon por vídeo ("addon|tipo|id"); só respostas bem-sucedidas. */
    private final Map<String, Cached<List<Parsed>>> resultCache = new ConcurrentHashMap<>();
    private final Map<String, Cached<Object>> cache = new ConcurrentHashMap<>();

    public AddonService(AddonRepository repo, AddonClient client, CryptoService crypto, TmdbClient tmdb, CatalogService catalog) {
        this.repo = repo;
        this.client = client;
        this.crypto = crypto;
        this.tmdb = tmdb;
        this.catalog = catalog;
    }

    // ---------------------------------------------------------------- instalados

    record Installed(Addon entity, String url, Manifest manifest) {
        long id() { return entity.getId(); }
        String name() { return manifest.name(); }
    }

    public record AddonView(long id, String manifestId, String name, String version, String description, String logo,
                            List<String> types, List<String> resources, int catalogs, boolean enabled, int position,
                            String host, boolean configurable) {}

    private Installed installed(Addon a) {
        String url = crypto.decrypt(a.getUrlEnc());
        return new Installed(a, url, Manifest.parse(J.map(json.readValue(a.getManifestJson(), Map.class))));
    }

    private List<Installed> all() {
        List<Installed> out = new ArrayList<>();
        for (Addon a : repo.findAllByOrderByPositionAscIdAsc()) {
            try {
                Installed i = installed(a);
                if (i.url() != null) out.add(i);
            } catch (Exception e) {
                log.warn("Addon {} ilegível: {}", a.getId(), e.toString());
            }
        }
        return out;
    }

    private List<Installed> enabled() { return all().stream().filter(i -> i.entity().isEnabled()).toList(); }

    private Installed one(long id) {
        Addon a = repo.findById(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NO_ADDON", "Addon não encontrado"));
        return installed(a);
    }

    private static String host(String url) {
        try { return java.net.URI.create(url).getHost(); } catch (Exception e) { return null; }
    }

    private static AddonView view(Installed i) {
        Manifest m = i.manifest();
        return new AddonView(i.id(), m.id(), m.name(), m.version(), m.description(), m.logo(), m.types(),
            m.resources().stream().map(Manifest.Resource::name).distinct().toList(), m.catalogs().size(),
            i.entity().isEnabled(), i.entity().getPosition(), host(i.url()), m.configurable());
    }

    public List<AddonView> list() { return all().stream().map(AddonService::view).toList(); }

    /** Addon com o endereço completo, para o app StreamHub TV copiar a mesma lista (só com login). */
    public record AddonExport(String name, String manifestId, String url, boolean enabled, int position) {}

    /**
     * Os addons instalados com o endereço completo do manifest: o app de TV importa a mesma lista pela rede de casa.
     * O endereço pode trazer a configuração do addon (chave de debrid, conta), por isso só sai para quem fez login, e
     * o app de TV guarda só no aparelho.
     */
    public List<AddonExport> export() {
        return all().stream().map(i -> new AddonExport(i.name(), i.manifest().id(), i.url(), i.entity().isEnabled(), i.entity().getPosition())).toList();
    }

    private static String hash(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional
    public AddonView install(String rawUrl) {
        String url = AddonClient.normalize(rawUrl);
        if (repo.findByUrlHash(hash(url)).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT, "ADDON_EXISTS", "Este addon já está instalado");
        }
        Map<String, Object> raw = client.manifest(url);
        Manifest m = Manifest.parse(raw);
        if (m.configurationRequired()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ADDON_NEEDS_CONFIG",
                "Este addon precisa ser configurado antes. Abra a página de configuração dele e cole aqui o endereço gerado no fim.");
        }
        if (m.resources().isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "ADDON_EMPTY", "O addon não oferece nenhum recurso");
        Addon a = new Addon();
        a.setManifestId(m.id());
        a.setUrlEnc(crypto.encrypt(url));
        a.setUrlHash(hash(url));
        a.setManifestJson(json.writeValueAsString(raw));
        a.setPosition(repo.findAll().stream().mapToInt(Addon::getPosition).max().orElse(-1) + 1);
        cache.clear();
        return view(installed(repo.save(a)));
    }

    @Transactional
    public AddonView refresh(long id) {
        Installed i = one(id);
        Map<String, Object> raw = client.manifest(i.url());
        Addon a = i.entity();
        a.setManifestJson(json.writeValueAsString(raw));
        a.setManifestId(J.str(raw.get("id")));
        cache.clear();
        return view(installed(repo.save(a)));
    }

    @Transactional
    public void remove(long id) {
        repo.deleteById(id);
        cache.clear();
    }

    @Transactional
    public AddonView setEnabled(long id, boolean on) {
        Addon a = one(id).entity();
        a.setEnabled(on);
        cache.clear();
        return view(installed(repo.save(a)));
    }

    /** Sobe ({@code -1}) ou desce ({@code 1}) na ordem: a ordem decide de quem vêm os metadados e como as fontes aparecem. */
    @Transactional
    public List<AddonView> move(long id, int dir) {
        List<Addon> list = new ArrayList<>(repo.findAllByOrderByPositionAscIdAsc());
        int i = -1;
        for (int k = 0; k < list.size(); k++) if (list.get(k).getId() == id) i = k;
        int j = i + Integer.signum(dir);
        if (i < 0 || j < 0 || j >= list.size()) return list();
        java.util.Collections.swap(list, i, j);
        for (int k = 0; k < list.size(); k++) list.get(k).setPosition(k);
        repo.saveAll(list);
        cache.clear();
        return list();
    }

    /** Página de configuração do addon (Torrentio, AIOStreams…): é o próprio endereço sem o manifest. */
    public String configureUrl(long id) {
        Installed i = one(id);
        if (!i.manifest().configurable()) throw new ApiException(HttpStatus.BAD_REQUEST, "NOT_CONFIGURABLE", "Este addon não tem configuração");
        return AddonClient.base(i.url()) + "/configure";
    }

    // ---------------------------------------------------------------- loja (addon_catalog)

    public record StoreAddon(String transportUrl, String name, String description, String logo, List<String> types,
                             List<String> resources, boolean configurationRequired, boolean installed) {}

    public record StoreSection(String id, String name, List<StoreAddon> addons) {}

    @SuppressWarnings("unchecked")
    private <T> T cached(String key, long ttlSeconds, java.util.function.Supplier<T> loader) {
        Cached<Object> c = cache.get(key);
        if (c != null && c.expires() > System.currentTimeMillis()) return (T) c.value();
        T v = loader.get();
        cache.put(key, new Cached<>(v, System.currentTimeMillis() + ttlSeconds * 1000));
        return v;
    }

    /** Addons sugeridos pelos addons instalados que têm "addon_catalog" (o Cinemeta oficial, se nenhum tiver). */
    public List<StoreSection> store() {
        java.util.Set<String> mine = new java.util.HashSet<>();
        for (Installed i : all()) mine.add(i.url());
        List<StoreSection> raw = cached("store", 3600, () -> {
            List<Installed> sources = enabled().stream().filter(i -> i.manifest().has("addon_catalog")).toList();
            List<Map.Entry<String, Manifest>> from = new ArrayList<>();
            for (Installed i : sources) from.add(Map.entry(i.url(), i.manifest()));
            if (from.isEmpty()) from.add(Map.entry(CINEMETA, Manifest.parse(client.manifest(CINEMETA))));
            List<StoreSection> out = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (var e : from) {
                for (Manifest.Catalog c : e.getValue().addonCatalogs()) {
                    if (!"all".equals(c.type())) continue;
                    try {
                        List<StoreAddon> items = new ArrayList<>();
                        for (Map<String, Object> a : J.maps(client.get(e.getKey(), "addon_catalog", c.type(), c.id(), null).get("addons"))) {
                            String url = J.str(a.get("transportUrl"));
                            if (url == null || !seen.add(url)) continue;
                            Manifest m = Manifest.parse(J.map(a.get("manifest")));
                            items.add(new StoreAddon(url, m.name(), m.description(), m.logo(), m.types(),
                                m.resources().stream().map(Manifest.Resource::name).distinct().toList(), m.configurationRequired(), false));
                        }
                        out.add(new StoreSection(c.id(), c.name(), items));
                    } catch (Exception ex) {
                        log.warn("Loja de addons indisponível ({}): {}", c.id(), ex.toString());
                    }
                }
            }
            return out;
        });
        return raw.stream().map(s -> new StoreSection(s.id(), s.name(), s.addons().stream()
            .map(a -> new StoreAddon(a.transportUrl(), a.name(), a.description(), a.logo(), a.types(), a.resources(),
                a.configurationRequired(), mine.contains(safeNormalize(a.transportUrl()))))
            .toList())).toList();
    }

    private static String safeNormalize(String u) {
        try { return AddonClient.normalize(u); } catch (Exception e) { return u; }
    }

    // ---------------------------------------------------------------- catálogos

    public record CatalogRef(long addonId, String addonName, String type, String id, String name, boolean searchable,
                             boolean browsable, List<String> genres) {}

    public record MetaPreview(String id, String type, String name, String poster, String posterShape, String background,
                              String description, String releaseInfo, Double rating, List<String> genres) {}

    public List<CatalogRef> catalogs() {
        List<CatalogRef> out = new ArrayList<>();
        for (Installed i : enabled()) {
            if (!i.manifest().has("catalog")) continue;
            for (Manifest.Catalog c : i.manifest().catalogs()) {
                out.add(new CatalogRef(i.id(), i.name(), c.type(), c.id(), c.name(), c.searchable(), c.browsable(), c.genres()));
            }
        }
        return out;
    }

    private static Double rating(Object o) {
        if (o instanceof Number n) return n.doubleValue();
        try { return o == null ? null : Double.valueOf(o.toString()); } catch (NumberFormatException e) { return null; }
    }

    private static List<String> strs(Object o) {
        List<String> out = new ArrayList<>();
        for (Object e : J.list(o)) if (e != null) out.add(e instanceof Map<?, ?> m ? String.valueOf(m.get("name")) : e.toString());
        return out;
    }

    static MetaPreview preview(Map<String, Object> m) {
        String id = J.str(m.get("id"));
        if (id == null) id = J.str(m.get("imdb_id"));
        List<String> genres = strs(m.get("genres"));
        if (genres.isEmpty()) genres = strs(m.get("genre"));
        String release = J.str(m.get("releaseInfo"));
        if (release == null && m.get("year") != null) release = J.str(m.get("year"));
        return new MetaPreview(id, J.str(m.get("type")), J.str(m.get("name")), J.str(m.get("poster")), J.str(m.get("posterShape")),
            J.str(m.get("background")), J.str(m.get("description")), release, rating(m.get("imdbRating")), genres);
    }

    public List<MetaPreview> catalog(long addonId, String type, String catalogId, String genre, String search, Integer skip) {
        Installed i = one(addonId);
        Map<String, String> extra = new LinkedHashMap<>();
        if (search != null && !search.isBlank()) extra.put("search", search.trim());
        if (genre != null && !genre.isBlank()) extra.put("genre", genre);
        if (skip != null && skip > 0) extra.put("skip", String.valueOf(skip));
        String key = "catalog:" + addonId + "|" + type + "|" + catalogId + "|" + extra;
        return cached(key, 900, () -> {
            try {
                List<MetaPreview> out = new ArrayList<>();
                for (Map<String, Object> m : J.maps(client.get(i.url(), "catalog", type, catalogId, extra).get("metas"))) {
                    MetaPreview p = preview(m);
                    if (p.id() != null && p.name() != null) out.add(p.type() == null ? withType(p, type) : p);
                }
                return out;
            } catch (Exception e) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "ADDON_FAILED", i.name() + ": " + AddonClient.shortError(e));
            }
        });
    }

    private static MetaPreview withType(MetaPreview p, String type) {
        return new MetaPreview(p.id(), type, p.name(), p.poster(), p.posterShape(), p.background(), p.description(), p.releaseInfo(),
            p.rating(), p.genres());
    }

    public record SearchSection(long addonId, String addonName, String type, String catalogName, List<MetaPreview> items, String error) {}

    /** Busca em todos os catálogos com pesquisa, em paralelo. */
    public List<SearchSection> search(String q) {
        List<CatalogRef> refs = catalogs().stream().filter(CatalogRef::searchable).toList();
        List<Future<SearchSection>> fs = new ArrayList<>();
        for (CatalogRef c : refs) {
            fs.add(pool.submit(() -> {
                try {
                    return new SearchSection(c.addonId(), c.addonName(), c.type(), c.name(), catalog(c.addonId(), c.type(), c.id(), null, q, null), null);
                } catch (Exception e) {
                    return new SearchSection(c.addonId(), c.addonName(), c.type(), c.name(), List.of(), e.getMessage());
                }
            }));
        }
        return collect(fs, 20_000).stream().filter(s -> !s.items().isEmpty() || s.error() != null).toList();
    }

    private static <T> List<T> collect(List<Future<T>> fs, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        List<T> out = new ArrayList<>();
        for (Future<T> f : fs) {
            try {
                out.add(f.get(Math.max(1, deadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS));
            } catch (Exception e) {
                f.cancel(true);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- metadados

    public record Video(String id, String title, Integer season, Integer episode, String released, String thumbnail, String overview) {}

    public record Meta(String id, String type, String name, String poster, String background, String logo, String description,
                       String releaseInfo, Double rating, List<String> genres, List<String> cast, List<String> director,
                       String runtime, List<Video> videos, String addonName) {}

    static Meta meta(Map<String, Object> m, String fallbackType, String addonName) {
        MetaPreview p = preview(m);
        List<Video> videos = new ArrayList<>();
        for (Map<String, Object> v : J.maps(m.get("videos"))) {
            String vid = J.str(v.get("id"));
            if (vid == null) continue;
            Integer ep = J.integer(v.get("episode"));
            if (ep == null) ep = J.integer(v.get("number"));
            String title = J.str(v.get("title"));
            if (title == null) title = J.str(v.get("name"));
            String released = J.str(v.get("released"));
            if (released == null) released = J.str(v.get("firstAired"));
            String overview = J.str(v.get("overview"));
            if (overview == null) overview = J.str(v.get("description"));
            videos.add(new Video(vid, title, J.integer(v.get("season")), ep, released, J.str(v.get("thumbnail")), overview));
        }
        return new Meta(p.id(), p.type() != null ? p.type() : fallbackType, p.name(), p.poster(), p.background(), J.str(m.get("logo")),
            p.description(), p.releaseInfo(), p.rating(), p.genres(), strs(m.get("cast")), strs(m.get("director")),
            J.str(m.get("runtime")), videos, addonName);
    }

    /** Metadados do primeiro addon (na ordem) que responde por esse tipo e id. */
    public Meta meta(String type, String id) {
        return cached("meta:" + type + "|" + id, 1800, () -> {
            String lastError = null;
            for (Installed i : enabled()) {
                if (!i.manifest().supports("meta", type, id)) continue;
                try {
                    Map<String, Object> m = J.map(client.get(i.url(), "meta", type, id, null).get("meta"));
                    if (!m.isEmpty() && m.get("name") != null) return meta(m, type, i.name());
                } catch (Exception e) {
                    lastError = i.name() + ": " + AddonClient.shortError(e);
                }
            }
            throw new ApiException(HttpStatus.NOT_FOUND, "NO_META", lastError != null ? lastError
                : "Nenhum addon instalado tem os dados deste título (instale o Cinemeta para filmes e séries).");
        });
    }

    // ---------------------------------------------------------------- fontes

    public record AddonError(String addon, String message) {}

    public record StreamsResult(String type, List<String> ids, List<AddonStream> streams, List<AddonError> errors, int addons) {}

    private record AddonResult(List<Parsed> parsed, AddonError error) {}

    /** Id que o addon aceita, na ordem de preferência dos candidatos; o tipo "anime" vale para addons que só o declaram. */
    static Map.Entry<String, String> pick(Manifest m, String resource, String type, List<String> ids) {
        for (String t : type.equals("movie") ? List.of(type) : List.of(type, "anime")) {
            for (String id : ids) if (m.supports(resource, t, id)) return Map.entry(t, id);
        }
        return null;
    }

    public StreamsResult streams(String type, List<String> ids) { return streams(type, ids, null); }

    /**
     * Fontes dos addons para o vídeo; com {@code addonId}, só as daquele addon (a interface pede um addon por vez para
     * mostrar as fontes assim que cada um responde, sem esperar o mais lento).
     */
    public StreamsResult streams(String type, List<String> ids, Long addonId) {
        if (ids.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "NO_ID", "Título sem identificação para os addons");
        List<Installed> targets = new ArrayList<>();
        List<Future<AddonResult>> fs = new ArrayList<>();
        for (Installed i : enabled()) {
            if (addonId != null && i.id() != addonId) continue;
            var chosen = pick(i.manifest(), "stream", type, ids);
            if (chosen == null) continue;
            targets.add(i);
            String cacheKey = i.id() + "|" + i.url().hashCode() + "|" + chosen.getKey() + "|" + chosen.getValue();
            fs.add(pool.submit(() -> {
                Cached<List<Parsed>> hit = resultCache.get(cacheKey);
                if (hit != null && hit.expires() > System.currentTimeMillis()) return new AddonResult(hit.value(), null);
                try {
                    List<Parsed> out = new ArrayList<>();
                    for (Map<String, Object> s : J.maps(client.get(i.url(), "stream", chosen.getKey(), chosen.getValue(), null).get("streams"))) {
                        Parsed p = StreamParser.parse(i.id(), i.name(), s);
                        if (p != null) out.add(p);
                    }
                    resultCache.put(cacheKey, new Cached<>(List.copyOf(out), System.currentTimeMillis() + STREAM_RESULT_TTL_MS));
                    return new AddonResult(out, null);
                } catch (Exception e) {
                    return new AddonResult(List.of(), new AddonError(i.name(), AddonClient.shortError(e)));
                }
            }));
        }
        List<AddonStream> streams = new ArrayList<>();
        List<AddonError> errors = new ArrayList<>();
        long deadline = System.currentTimeMillis() + STREAM_TIMEOUT_MS;
        long exp = System.currentTimeMillis() + 6 * 3600_000L;
        for (int k = 0; k < fs.size(); k++) {
            try {
                AddonResult r = fs.get(k).get(Math.max(1, deadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
                if (r.error() != null) errors.add(r.error());
                for (Parsed p : r.parsed()) {
                    streamCache.put(p.stream().key(), new Cached<>(p, exp));
                    streams.add(p.stream());
                }
            } catch (Exception e) {
                fs.get(k).cancel(true);
                errors.add(new AddonError(targets.get(k).name(), "não respondeu a tempo"));
            }
        }
        if (streamCache.size() > 20_000) streamCache.values().removeIf(c -> c.expires() < System.currentTimeMillis());
        if (resultCache.size() > 2_000) resultCache.values().removeIf(c -> c.expires() < System.currentTimeMillis());
        return new StreamsResult(type, ids, streams, errors, targets.size());
    }

    /** Fonte listada há pouco (as URLs ficam só no servidor). */
    public Parsed target(String key) {
        Cached<Parsed> c = streamCache.get(key);
        if (c == null || c.expires() < System.currentTimeMillis()) {
            throw new ApiException(HttpStatus.GONE, "STREAM_EXPIRED", "Esta fonte expirou. Atualize a lista de fontes e escolha de novo.");
        }
        return c.value();
    }

    /** Legendas dos addons com o recurso "subtitles" (OpenSubtitles etc.). */
    public List<ExtSub> subtitles(String type, String id, String filename) {
        if (type == null || id == null) return List.of();
        List<Future<List<ExtSub>>> fs = new ArrayList<>();
        for (Installed i : enabled()) {
            var chosen = pick(i.manifest(), "subtitles", type, List.of(id));
            if (chosen == null) continue;
            fs.add(pool.submit(() -> {
                List<ExtSub> out = new ArrayList<>();
                Map<String, String> extra = filename == null ? null : Map.of("filename", filename);
                for (Map<String, Object> s : J.maps(client.get(i.url(), "subtitles", chosen.getKey(), chosen.getValue(), extra).get("subtitles"))) {
                    String url = J.str(s.get("url"));
                    if (url != null && url.matches("(?i)^https?://.+")) out.add(new ExtSub(url, J.str(s.get("lang")), i.name()));
                }
                return out;
            }));
        }
        List<ExtSub> out = new ArrayList<>();
        for (List<ExtSub> l : collect(fs, 10_000)) out.addAll(l);
        return out;
    }

    /** Legenda achada por um addon: endereço do arquivo, idioma como o addon informa e nome do addon. */
    public record SubtitleHit(String url, String lang, String source, String release) {}

    /** {@code addons}: addons de legenda consultados; {@code failed}: os que não responderam. */
    public record SubtitleQuery(List<SubtitleHit> hits, List<String> addons, List<String> failed) {}

    /**
     * Busca legendas em todos os addons de legenda. Cada addon recebe o primeiro id que aceita; se ele não achar nada,
     * tenta o próximo (um anime pode estar no addon pelo Kitsu e não pelo IMDb, ou o contrário).
     */
    public SubtitleQuery findSubtitles(String type, List<String> ids, Map<String, String> extra) {
        List<Installed> targets = new ArrayList<>();
        List<Future<List<SubtitleHit>>> fs = new ArrayList<>();
        for (Installed i : enabled()) {
            List<Map.Entry<String, String>> choices = new ArrayList<>();
            for (String t : type.equals("movie") ? List.of(type) : List.of(type, "anime")) {
                for (String id : ids) {
                    if (i.manifest().supports("subtitles", t, id) && choices.stream().noneMatch(c -> c.getValue().equals(id))) {
                        choices.add(Map.entry(t, id));
                    }
                }
            }
            if (choices.isEmpty()) continue;
            targets.add(i);
            fs.add(pool.submit(() -> {
                RuntimeException last = null;
                for (var c : choices.subList(0, Math.min(3, choices.size()))) {
                    try {
                        List<SubtitleHit> out = new ArrayList<>();
                        for (Map<String, Object> s : J.maps(client.get(i.url(), "subtitles", c.getKey(), c.getValue(), extra).get("subtitles"))) {
                            String url = J.str(s.get("url"));
                            String release = J.str(s.get("subtitleFileName"));
                            if (release == null) release = J.str(s.get("movieReleaseName"));
                            if (release == null) release = J.str(s.get("releaseName"));
                            if (url != null && url.matches("(?i)^https?://.+")) out.add(new SubtitleHit(url, J.str(s.get("lang")), i.name(), release));
                        }
                        if (!out.isEmpty()) return out;
                    } catch (RuntimeException e) {
                        last = e;
                    }
                }
                if (last != null) throw last;
                return List.of();
            }));
        }
        long deadline = System.currentTimeMillis() + 15_000;
        List<SubtitleHit> hits = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (int k = 0; k < fs.size(); k++) {
            try {
                hits.addAll(fs.get(k).get(Math.max(1, deadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS));
            } catch (Exception e) {
                fs.get(k).cancel(true);
                failed.add(targets.get(k).name());
                log.info("Addon de legendas {} falhou: {}", targets.get(k).name(), AddonClient.shortError(e));
            }
        }
        return new SubtitleQuery(hits, targets.stream().map(Installed::name).toList(), failed);
    }

    // ---------------------------------------------------------------- títulos do catálogo do StreamHub

    /** Tipo do Stremio e ids candidatos (do mais aceito ao menos) para um título do TMDB/AniList. */
    public record VideoRef(String type, List<String> ids) {}

    private final Map<String, Optional<String>> kitsuCache = new ConcurrentHashMap<>();

    /** Id do anime no Kitsu (usado pelos addons de anime) a partir do id do AniList. */
    Optional<String> kitsuId(String anilistId) {
        Optional<String> known = kitsuCache.get(anilistId);
        if (known != null) return known;
        for (String host : List.of("https://kitsu.app", "https://kitsu.io")) {
            try {
                String url = host + "/api/edge/mappings?filter%5BexternalSite%5D=anilist/anime&filter%5BexternalId%5D="
                    + AddonClient.enc(anilistId) + "&include=item";
                Optional<String> found = Optional.empty();
                for (Map<String, Object> d : J.maps(json.readValue(client.getText(url), Map.class).get("data"))) {
                    String id = J.str(J.at(d, "relationships", "item", "data", "id"));
                    if (id != null) { found = Optional.of(id); break; }
                }
                kitsuCache.put(anilistId, found);
                return found;
            } catch (Exception e) {
                log.warn("Kitsu indisponível em {}: {}", host, e.toString());
            }
        }
        return Optional.empty();   // falha de rede: não guarda, tenta de novo na próxima
    }

    /** Mapeamento do ani.zip para um anime do AniList (ids em outros sites e temporada/episódio de cada episódio). */
    private Map<String, Object> aniZip(String anilistId) {
        if (!anilistId.matches("\\d+")) return Map.of();
        Map<String, Object> m = cached("anizip:" + anilistId, 6 * 3600, () -> {
            try {
                return J.map(json.readValue(client.getText("https://api.ani.zip/mappings?anilist_id=" + anilistId), Map.class));
            } catch (Exception e) {
                log.debug("ani.zip indisponível para {}: {}", anilistId, e.toString());
                return Map.<String, Object>of();
            }
        });
        if (m.isEmpty()) cache.remove("anizip:" + anilistId);   // falha: tenta de novo na próxima vez
        return m;
    }

    /** Onde esta entrada do AniList começa na numeração da série inteira: {temporada, episódio} do seu episódio 1. */
    public Optional<int[]> animeStart(String anilistId) {
        Map<String, Object> ep = J.map(J.map(aniZip(anilistId).get("episodes")).get("1"));
        Integer s = J.integer(ep.get("seasonNumber")), e = J.integer(ep.get("episodeNumber"));
        return s != null && s > 0 && e != null && e > 0 ? Optional.of(new int[] {s, e}) : Optional.empty();
    }

    /** Id do IMDb (com temporada:episódio nas séries) de um episódio de anime do AniList, pelo mapeamento do ani.zip. */
    Optional<String> aniZipImdb(String anilistId, boolean movie, Integer episode) {
        Map<String, Object> m = aniZip(anilistId);
        String imdb = J.str(J.map(m.get("mappings")).get("imdb_id"));
        if (imdb == null || !imdb.matches("tt\\d+")) return Optional.empty();
        if (movie) return Optional.of(imdb);
        if (episode == null) return Optional.empty();
        Map<String, Object> ep = J.map(J.map(m.get("episodes")).get(String.valueOf(episode)));
        Integer s = J.integer(ep.get("seasonNumber")), e = J.integer(ep.get("episodeNumber"));
        return s != null && s > 0 && e != null && e > 0 ? Optional.of(imdb + ":" + s + ":" + e) : Optional.empty();
    }

    /** Número do episódio contado do começo da série, pelas temporadas do TMDB (especiais, temporada 0, não contam). */
    static int seriesAbsolute(List<com.streamhub.catalog.Season> seasons, int season, int episode) {
        int abs = episode;
        for (var sn : seasons) if (sn.number() > 0 && sn.number() < season) abs += sn.episodeCount();
        return abs;
    }

    public VideoRef resolve(String source, String type, String id, Integer season, Integer episode) {
        // a interface pede um addon por vez: a conversão do id (TMDB, Kitsu, AniList) é feita uma vez só
        return cached("resolve:" + source + "|" + type + "|" + id + "|" + season + "|" + episode, 3600,
            () -> resolveNow(source, type, id, season, episode));
    }

    private VideoRef resolveNow(String source, String type, String id, Integer season, Integer episode) {
        if ("tmdb".equals(source)) {
            boolean movie = "movie".equals(type);
            if (!movie && (season == null || episode == null)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "NEED_EPISODE", "Escolha a temporada e o episódio");
            }
            String suffix = movie ? "" : ":" + season + ":" + episode;
            List<String> ids = new ArrayList<>();
            try {
                String imdb = tmdb.imdbId(movie ? "movie" : "tv", id);
                if (imdb != null) ids.add(imdb + suffix);
            } catch (Exception e) {
                log.warn("IMDb do TMDB {} indisponível: {}", id, e.toString());
            }
            ids.add("tmdb:" + id + suffix);
            return new VideoRef(movie ? "movie" : "series", ids);
        }
        if ("anilist".equals(source)) {
            TitleDetails d = catalog.details("anilist", "anime", id);
            boolean movie = "MOVIE".equals(d.item().format());
            if (!movie && episode == null) throw new ApiException(HttpStatus.BAD_REQUEST, "NEED_EPISODE", "Escolha o episódio");
            // com temporadas do TMDB, o episódio vem numerado dentro da temporada (da série inteira); Kitsu/AniList contam
            // do começo desta entrada, que pode ser uma continuação ("Season 2" começa no S02E01 da série)
            Integer absolute = episode;
            boolean inEntry = true;
            if (!movie && episode != null && season != null && d.tvId() != null) {
                int abs = seriesAbsolute(d.seasons(), season, episode);
                int[] start = animeStart(id).orElse(new int[] {1, 1});
                absolute = abs - seriesAbsolute(d.seasons(), start[0], start[1]) + 1;
                Integer total = d.item().episodes();
                // episódio de outra temporada (outra entrada do AniList): só o IMDb identifica certo
                inEntry = absolute >= 1 && (total == null || total <= 0 || absolute <= total);
            }
            String epSuffix = movie || absolute == null ? "" : ":" + absolute;
            List<String> ids = new ArrayList<>();
            if (inEntry) {
                kitsuId(id).ifPresent(k -> ids.add("kitsu:" + k + epSuffix));
                ids.add("anilist:" + id + epSuffix);
            }
            // séries com temporadas do TMDB: o id do IMDb com temporada/episódio também serve (Torrentio etc.)
            boolean hasImdb = false;
            if (!movie && d.tvId() != null && season != null && episode != null) {
                try {
                    String imdb = tmdb.imdbId("tv", d.tvId());
                    if (imdb != null) { ids.add(imdb + ":" + season + ":" + episode); hasImdb = true; }
                } catch (Exception ignored) { }
            }
            // sem o TMDB: o ani.zip diz o IMDb do anime e a temporada/episódio de cada episódio (addons que só aceitam "tt")
            if (!hasImdb && inEntry) aniZipImdb(id, movie, absolute).ifPresent(ids::add);
            if (ids.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "NO_EPISODE", "Episódio não encontrado nesta temporada");
            return new VideoRef(movie ? "movie" : "series", ids);
        }
        throw new ApiException(HttpStatus.BAD_REQUEST, "BAD_SOURCE", "Origem desconhecida: " + source);
    }
}
