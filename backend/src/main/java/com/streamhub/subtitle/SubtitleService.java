package com.streamhub.subtitle;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.streamhub.addon.AddonClient;
import com.streamhub.addon.AddonService;
import com.streamhub.catalog.CatalogItem;
import com.streamhub.catalog.CatalogService;
import com.streamhub.catalog.GuideEpisode;
import com.streamhub.config.ApiException;
import com.streamhub.download.Download;
import com.streamhub.download.DownloadRepository;
import com.streamhub.library.LibraryService;
import com.streamhub.library.LibraryService.MediaInfo;
import com.streamhub.library.LibraryService.SubTrack;
import com.streamhub.storage.StorageLocation;
import com.streamhub.storage.StorageService;

/**
 * Legendas em português para vídeos da biblioteca, pelos addons de legenda (OpenSubtitles, SubDL, SubSource…):
 * identifica o título e o episódio, busca, baixa, converte para WebVTT e sincroniza com a legenda embutida no vídeo.
 */
@Service
public class SubtitleService {
    private static final Logger log = LoggerFactory.getLogger(SubtitleService.class);
    private static final long SEARCH_TTL_MS = 6 * 3600_000L;

    private final LibraryService library;
    private final AddonService addons;
    private final AddonClient client;
    private final CatalogService catalog;
    private final com.streamhub.catalog.TmdbClient tmdb;
    private final DownloadRepository downloads;
    private final StorageService storage;
    private final DownloadedSubtitleRepository repo;

    public SubtitleService(LibraryService library, AddonService addons, AddonClient client, CatalogService catalog,
                           DownloadRepository downloads, StorageService storage, DownloadedSubtitleRepository repo,
                           com.streamhub.catalog.TmdbClient tmdb) {
        this.tmdb = tmdb;
        this.library = library;
        this.addons = addons;
        this.client = client;
        this.catalog = catalog;
        this.downloads = downloads;
        this.storage = storage;
        this.repo = repo;
    }

    /** Legenda encontrada, como o player mostra; {@code key} serve para baixá-la. */
    /** {@code release}: versão do vídeo para a qual a legenda foi feita; {@code sameRelease}: bate com este arquivo. */
    public record Candidate(String key, String lang, String language, String source, String release, boolean sameRelease) {}

    /** {@code addons}: addons de legenda consultados; {@code note}: explicação quando não há resultado. */
    public record SearchResult(String title, String episode, List<Candidate> candidates, List<String> addons,
                               List<String> failed, String note) {}

    /** Legenda baixada: {@code index} é a posição dela na lista de legendas do player. */
    public record Applied(int index, String label, boolean synced, long shiftMs, String message) {}

    private record Hit(String fileId, String url, String lang, String source) {}

    private record CachedSearch(SearchResult result, long expires) {}

    private final Map<String, Hit> hits = new ConcurrentHashMap<>();
    private final Map<String, CachedSearch> searches = new ConcurrentHashMap<>();

    // ---------------------------------------------------------------- idioma

    /** "pt-BR", "pt-PT" ou nulo quando não é português. */
    static String portuguese(String lang) {
        if (lang == null) return null;
        String l = lang.toLowerCase(Locale.ROOT).trim();
        if (l.matches("pob|pb|pt[-_ ]?br|ptbr|por[-_ ]?br|.*brazil.*|.*brasil.*")) return "pt-BR";
        if (l.matches("pt|por|pt[-_ ]?pt|portuguese|portugu[eê]s|.*portugal.*")) return "pt-PT";
        return null;
    }

    static String languageName(String code) {
        return "pt-BR".equals(code) ? "Português (Brasil)" : "Português (Portugal)";
    }

    // ---------------------------------------------------------------- identificação do vídeo

    record Target(String title, String episode, String type, List<String> ids) {}

    private static String[] decodeId(String fileId) {
        String raw = new String(Base64.getUrlDecoder().decode(fileId), StandardCharsets.UTF_8);
        int i = raw.indexOf('|');
        return new String[] { raw.substring(0, i), raw.substring(i + 1).replace('\\', '/') };
    }

    /** Título do catálogo de quem baixou o arquivo pelo StreamHub (mesmo local e mesmo nome de arquivo ou pasta). */
    private String refFromDownloads(String fileId) {
        String[] id = decodeId(fileId);
        long loc = Long.parseLong(id[0]);
        Set<String> names = new HashSet<>(List.of(id[1].split("/")));
        for (Download d : downloads.findAllByOrderByCreatedAtDesc()) {
            if (d.getCatalogRef() == null || d.getLocationId() == null || d.getLocationId() != loc || d.getContentPath() == null) continue;
            String cp = d.getContentPath().replace('\\', '/').replaceAll("/+$", "");
            if (names.contains(cp.substring(cp.lastIndexOf('/') + 1))) return d.getCatalogRef();
        }
        return null;
    }

    private List<GuideEpisode> guide(String group, String kind) {
        try { return catalog.episodeGuide(group, kind); } catch (RuntimeException e) { return List.of(); }
    }

    Target identify(String fileId) {
        var d = library.describe(fileId);
        String kind = d.getKey();
        LibraryService.EpisodeRef ref = d.getValue();
        String catalogRef = refFromDownloads(fileId);
        String title = null;
        if (catalogRef == null) {
            CatalogItem item = catalog.match(ref.group(), kind).orElse(null);
            if (item == null) {
                throw new ApiException(HttpStatus.NOT_FOUND, "NO_MATCH",
                    "Não encontrei este título no catálogo (TMDB/AniList) pelo nome da pasta \"" + ref.group() + "\".");
            }
            catalogRef = item.ref();
            title = item.title();
        }
        String[] parts = catalogRef.split(":", 3);
        String source = parts[0], type = parts[1], id = parts[2];
        if (title == null) {
            try { title = catalog.details(source, type, id).item().title(); } catch (RuntimeException e) { title = ref.group(); }
        }
        Integer season = ref.season(), episode = ref.episode();
        boolean movie = "movie".equals(type);
        if ("tmdb".equals(source) && !movie) {
            if (episode == null) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "NO_EPISODE", "Não consegui identificar o episódio pelo nome do arquivo.");
            }
            if (season == null) {   // numeração contínua ("Show - 64.mkv"): converte pelo guia de episódios
                for (GuideEpisode g : guide(ref.group(), kind)) {
                    if (g.absolute() == episode) { season = g.season(); episode = g.number(); break; }
                }
                if (season == null) season = 1;
            }
        }
        AddonService.VideoRef v;
        try {
            v = addons.resolve(source, type, id, movie ? null : season, movie ? null : episode);
        } catch (ApiException e) {
            if ("NEED_EPISODE".equals(e.code())) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "NO_EPISODE", "Não consegui identificar o episódio pelo nome do arquivo.");
            }
            throw e;
        }
        List<String> ids = new ArrayList<>(v.ids());
        // anime com numeração contínua ("Show - 64.mkv"): o guia de episódios da biblioteca diz a temporada/episódio no
        // TMDB, o que dá o id do IMDb (OpenSubtitles e a maioria dos addons de legenda só aceitam esse)
        if ("anilist".equals(source) && !"movie".equals(v.type()) && episode != null) {
            for (GuideEpisode g : guide(ref.group(), kind)) {
                boolean hit = season == null ? g.absolute() == episode : g.season() == season && g.number() == episode;
                if (!hit) continue;
                catalog.folderTvId(ref.group(), kind).ifPresent(tv -> {
                    try {
                        String imdb = tmdb.imdbId("tv", tv);
                        if (imdb != null && ids.stream().noneMatch(x -> x.startsWith(imdb + ":"))) ids.add(imdb + ":" + g.season() + ":" + g.number());
                    } catch (RuntimeException e) {
                        log.debug("IMDb indisponível: {}", e.toString());
                    }
                    ids.add("tmdb:" + tv + ":" + g.season() + ":" + g.number());
                });
                break;
            }
        }
        String label = "movie".equals(v.type()) || episode == null ? null
            : season != null ? "T" + season + " · Episódio " + episode : "Episódio " + episode;
        return new Target(title, label, v.type(), ids);
    }

    // ---------------------------------------------------------------- busca

    public SearchResult search(String fileId, boolean refresh) {
        CachedSearch c = searches.get(fileId);
        if (!refresh && c != null && c.expires() > System.currentTimeMillis()) return c.result();
        Target t = identify(fileId);
        Path p = library.resolve(fileId);
        Map<String, String> extra = new LinkedHashMap<>();
        try {
            String hash = OpenSubtitlesHash.of(p);
            if (hash != null) {
                extra.put("videoHash", hash);
                extra.put("videoSize", String.valueOf(Files.size(p)));
            }
        } catch (Exception e) {
            log.debug("Hash do vídeo indisponível: {}", e.toString());
        }
        extra.put("filename", p.getFileName().toString());
        AddonService.SubtitleQuery q = addons.findSubtitles(t.type(), t.ids(), extra);

        List<Candidate> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<AddonService.SubtitleHit> sorted = new ArrayList<>(q.hits());
        // PT-BR antes de PT-PT; dentro de cada um, a ordem dos addons e a de cada addon (o OpenSubtitles põe primeiro
        // as feitas para este arquivo, pelo hash)
        String fileName = p.getFileName().toString();
        sorted.sort(Comparator.<AddonService.SubtitleHit>comparingInt(h -> "pt-BR".equals(portuguese(h.lang())) ? 0 : 1)
            .thenComparingInt(h -> -similarity(fileName, h.release())));
        for (AddonService.SubtitleHit h : sorted) {
            String code = portuguese(h.lang());
            if (code == null || !seen.add(h.url())) continue;
            String key = key(fileId, h.url());
            hits.put(key, new Hit(fileId, h.url(), code, h.source()));
            out.add(new Candidate(key, code, languageName(code), h.source(), h.release(), sameGroup(fileName, h.release())));
            if (out.size() >= 40) break;
        }
        String note = null;
        if (q.addons().isEmpty()) {
            note = "Nenhum addon de legendas instalado. Em Addons > Descobrir, instale o OpenSubtitles v3 e, para anime, o SubDL ou o SubSource.";
        } else if (out.isEmpty()) {
            note = "Nenhuma legenda em português encontrada em " + String.join(", ", q.addons()) + ".";
        }
        SearchResult r = new SearchResult(t.title(), t.episode(), out, q.addons(), q.failed(), note);
        searches.put(fileId, new CachedSearch(r, System.currentTimeMillis() + SEARCH_TTL_MS));
        return r;
    }

    private static final java.util.regex.Pattern RELEASE_TOKEN = java.util.regex.Pattern.compile(
        "(?i)^(2160p|1080p|720p|480p|webdl|webrip|web|hdtv|bluray|bdrip|brrip|remux|x264|x265|h\\.?264|h\\.?265|hevc|avc|amzn|nf|cr|dsnp|hmax|atvp)$");

    /** Quanto o nome do release da legenda combina com o do vídeo: mesmo grupo vale 3; resolução, fonte e codec, 1 cada. */
    static int similarity(String videoName, String release) {
        if (release == null || release.isBlank()) return 0;
        String v = videoName.toLowerCase(Locale.ROOT).replaceAll("\\.(mkv|mp4|avi|m4v|webm|srt|ass|sub)$", "");
        String r = release.toLowerCase(Locale.ROOT).replaceAll("\\.(mkv|mp4|avi|m4v|webm|srt|ass|sub)$", "").replaceAll("\\.hi$", "");
        int score = 0;
        String gv = group(v), gr = group(r);
        if (gv != null && gv.equals(gr)) score += 3;
        Set<String> vt = new HashSet<>(List.of(v.replace("web-dl", "webdl").split("[^a-z0-9]+")));
        for (String t : new HashSet<>(List.of(r.replace("web-dl", "webdl").split("[^a-z0-9]+")))) {
            if (RELEASE_TOKEN.matcher(t).matches() && vt.contains(t)) score++;
        }
        return score;
    }

    /** Legenda feita para o mesmo grupo de release do vídeo (costuma vir no tempo certo). */
    static boolean sameGroup(String videoName, String release) {
        if (release == null) return false;
        String gv = group(videoName.toLowerCase(Locale.ROOT).replaceAll("\\.(mkv|mp4|avi|m4v|webm)$", ""));
        String gr = group(release.toLowerCase(Locale.ROOT).replaceAll("\\.(srt|ass|ssa|vtt|sub)$", "").replaceAll("\\.(hi|pb|pt|br|por|pt-br)$", ""));
        return gv != null && gv.equals(gr);
    }

    /** Grupo do release: "[SubsPlease] Show - 01" ou "Show.S01E01.1080p-GROUP". */
    private static String group(String name) {
        var m = java.util.regex.Pattern.compile("^\\[([^\\]]+)]").matcher(name);
        if (m.find()) return m.group(1);
        int dash = name.lastIndexOf('-');
        if (dash > 0 && dash < name.length() - 1) {
            String g = name.substring(dash + 1).replaceAll("[\\[\\]() ].*$", "");
            if (g.matches("[a-z0-9]{2,15}")) return g;
        }
        return null;
    }

    private static String key(String fileId, String url) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest((fileId + "|" + url).getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(d).substring(0, 20);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ---------------------------------------------------------------- baixar e sincronizar

    /** Falas da legenda baixada, já como texto e em qualquer formato aceito (SRT, VTT, ASS). */
    List<Cue> download(String url) {
        String text;
        try {
            text = SubtitleFiles.decode(SubtitleFiles.unpack(client.getBytes(url, SubtitleFiles.MAX_BYTES)));
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "SUB_DOWNLOAD", "Não foi possível baixar a legenda: " + e.getMessage());
        }
        String vtt = text;
        if (SubtitleFiles.format(text) == SubtitleFiles.Format.ASS) {
            try {
                Path tmp = Files.createTempFile("streamhub-sub", ".ass");
                try {
                    Files.writeString(tmp, text, StandardCharsets.UTF_8);
                    vtt = library.toVtt(tmp.toString());
                } finally {
                    Files.deleteIfExists(tmp);
                }
            } catch (java.io.IOException e) {
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "SUB_CONVERT", "Não foi possível converter a legenda");
            }
        }
        List<Cue> cues = new ArrayList<>();
        for (Cue c : Vtt.parse(vtt)) {
            String t = SubtitleFiles.cleanText(c.text());
            if (!t.isEmpty()) cues.add(new Cue(c.start(), c.end(), t));
        }
        if (cues.size() < 5) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "SUB_EMPTY", "A legenda baixada está vazia ou num formato desconhecido.");
        }
        return cues;
    }

    private static final java.util.regex.Pattern NOT_DIALOGUE = java.util.regex.Pattern.compile("(?i)sign|song|karaoke|forced|op/ed|lyrics|letreiro");

    /** Legenda de texto embutida que serve de referência de tempo: inglês primeiro, sem as de letreiros/músicas. */
    static List<SubTrack> references(MediaInfo info) {
        List<SubTrack> out = new ArrayList<>();
        for (SubTrack s : info.subtitles()) {
            if (!s.textBased() || "por".equals(s.language())) continue;
            if (s.title() != null && NOT_DIALOGUE.matcher(s.title()).find()) continue;
            out.add(s);
        }
        out.sort(Comparator.comparingInt(s -> "eng".equals(s.language()) ? 0 : s.language() == null ? 1 : 2));
        return out;
    }

    SubtitleSync.Result sync(String fileId, List<Cue> cues) {
        MediaInfo info = library.info(fileId);
        List<SubTrack> refs = references(info);
        if (refs.isEmpty()) return SubtitleSync.Result.none("o vídeo não tem legenda de texto para servir de referência");
        SubtitleSync.Result last = null;
        for (SubTrack s : refs.subList(0, Math.min(2, refs.size()))) {
            try {
                List<Cue> ref = Vtt.parse(library.subtitleVtt(fileId, s.index()));
                last = SubtitleSync.align(cues, ref);
                if (last.confident()) return last;
            } catch (RuntimeException e) {
                log.info("Referência de sincronização indisponível: {}", e.toString());
            }
        }
        return last != null ? last : SubtitleSync.Result.none("não foi possível ler a legenda embutida do vídeo");
    }

    static String describeShift(long ms) {
        return String.format(Locale.forLanguageTag("pt-BR"), "%s%.1f s", ms >= 0 ? "+" : "−", Math.abs(ms) / 1000.0);
    }

    public Applied apply(String fileId, String key) {
        library.resolve(fileId);
        Hit h = hits.get(key);
        if (h == null || !h.fileId().equals(fileId)) {
            throw new ApiException(HttpStatus.GONE, "SUB_EXPIRED", "A lista de legendas expirou. Busque de novo.");
        }
        List<Cue> cues = download(h.url());
        SubtitleSync.Result r = sync(fileId, cues);
        List<Cue> fixed = r.changed() ? SubtitleSync.apply(cues, r.shiftMs(), r.scale()) : cues;

        String message;
        if (r.changed()) {
            message = "Sincronizada automaticamente com a legenda do vídeo: ajustada em " + describeShift(r.shiftMs())
                + (r.scale() != 1.0 ? " e na velocidade (" + String.format(Locale.forLanguageTag("pt-BR"), "%.2f%%", (r.scale() - 1) * 100) + ")" : "") + ".";
        } else if (r.confident()) {
            message = "Conferida com a legenda do vídeo: o tempo já estava certo.";
        } else {
            message = "Não deu para conferir o tempo automaticamente (" + r.reason() + "). Se a fala aparecer fora de hora, ajuste em Sincronização.";
        }

        DownloadedSubtitle s = new DownloadedSubtitle();
        s.setFileId(fileId);
        s.setLang(h.lang());
        s.setSource(h.source());
        s.setLabel(truncate("Baixada · " + h.source() + (r.confident() ? " · sincronizada" : ""), 250));
        s.setShiftMs(r.changed() ? r.shiftMs() : 0);
        s.setScale(r.changed() ? r.scale() : 1);
        s.setSynced(r.confident());
        s.setContent(Vtt.write(fixed));
        repo.save(s);

        int embedded = library.info(fileId).subtitles().size();
        List<DownloadedSubtitle> all = repo.findByFileIdOrderByIdAsc(fileId);
        int pos = 0;
        for (int i = 0; i < all.size(); i++) if (all.get(i).getId().equals(s.getId())) pos = i;
        return new Applied(embedded + pos, s.getLabel(), r.confident(), s.getShiftMs(), message);
    }

    private static String truncate(String s, int max) { return s.length() <= max ? s : s.substring(0, max); }

    // ---------------------------------------------------------------- legendas guardadas

    public List<DownloadedSubtitle> saved(String fileId) { return repo.findByFileIdOrderByIdAsc(fileId); }

    /** Lista do player: as embutidas e, depois delas, as baixadas. */
    public MediaInfo withDownloaded(String fileId, MediaInfo info) {
        List<DownloadedSubtitle> mine = saved(fileId);
        if (mine.isEmpty()) return info;
        List<SubTrack> subs = new ArrayList<>(info.subtitles());
        for (DownloadedSubtitle d : mine) {
            subs.add(new SubTrack(subs.size(), "webvtt", "por", ("pt-BR".equals(d.getLang()) ? "Brazil · " : "Portugal · ") + d.getLabel(), true));
        }
        return new MediaInfo(info.duration(), info.videoCodec(), info.pixFmt(), info.directPlay(), info.audio(), subs, info.skips(),
            info.fonts(), info.quality());
    }

    /** Legenda baixada número {@code k} (contando só as baixadas). */
    public String vtt(String fileId, int k) {
        List<DownloadedSubtitle> mine = saved(fileId);
        if (k < 0 || k >= mine.size()) throw new ApiException(HttpStatus.NOT_FOUND, "NO_SUB", "Legenda não encontrada");
        return mine.get(k).getContent();
    }

    public long removeAll(String fileId) {
        searches.remove(fileId);
        return repo.deleteByFileId(fileId);
    }

    /** Apaga as legendas de vídeos que não existem mais (apagados ou só para assistir), sem mexer em discos desconectados. */
    @Scheduled(cron = "0 40 4 * * *")
    public void cleanup() {
        for (String fileId : repo.fileIds()) {
            try {
                String[] id = decodeId(fileId);
                StorageLocation loc;
                try {
                    loc = storage.get(Long.parseLong(id[0]));
                } catch (ApiException e) {
                    repo.deleteByFileId(fileId);   // local removido
                    continue;
                }
                if (!Files.isDirectory(Path.of(loc.getPath()))) continue;   // disco desconectado: espera voltar
                if (!Files.exists(storage.resolveDestination(loc, id[1]))) repo.deleteByFileId(fileId);
            } catch (Exception e) {
                log.debug("Limpeza de legenda {}: {}", fileId, e.toString());
            }
        }
    }
}
