package com.streamhub.addon;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.streamhub.addon.StreamParser.AddonStream;
import com.streamhub.addon.StreamParser.ExtSub;
import com.streamhub.addon.StreamParser.Parsed;
import com.streamhub.config.ApiException;
import com.streamhub.config.J;
import com.streamhub.library.LibraryService;
import com.streamhub.library.LibraryService.MediaInfo;
import com.streamhub.release.ReleaseParser;
import com.streamhub.library.LibraryService.SubTrack;

import tools.jackson.databind.json.JsonMapper;

/**
 * Reprodução das fontes HTTP dos addons pelo player do StreamHub. O vídeo passa pelo servidor (proxy com Range, ou
 * conversão com ffmpeg quando o navegador não toca o formato), então cabeçalhos exigidos pela fonte e links com
 * chaves não chegam ao navegador. Também faz a verificação de estabilidade e qualidade antes de tocar.
 */
@Service
public class PlaybackService {
    /** Sessão de reprodução; o id deriva do vídeo (filme/episódio), para o progresso continuar entre fontes. */
    public static final class Session {
        final String id;
        final String url;
        final Map<String, String> headers;
        final String filename;
        final String title, subtitle, poster, back;
        final AddonStream stream;
        final CompletableFuture<List<ExtSub>> subs;
        volatile MediaInfo info;
        /** Análise do vídeo em andamento (começa ao criar a sessão; a verificação e o player usam a mesma). */
        volatile CompletableFuture<MediaInfo> infoF;
        volatile StreamCheck check;
        /** Dublagem de outra fonte, sincronizada com esta (pedida ao escolher "Dublado sincronizado"). */
        volatile Dub dub;
        /** Conferência de que o vídeo é mesmo o título (duração e áudio contra uma fonte de nome conferido). */
        volatile Verify verify;
        /** A conversão em andamento: ao pular para outro ponto, a anterior é encerrada (o player só lê uma). */
        final java.util.concurrent.atomic.AtomicReference<Process> transcoding = new java.util.concurrent.atomic.AtomicReference<>();

        Session(String id, String url, Map<String, String> headers, String filename, String title, String subtitle, String poster,
                String back, AddonStream stream, CompletableFuture<List<ExtSub>> subs) {
            this.id = id;
            this.url = url;
            this.headers = headers;
            this.filename = filename;
            this.title = title;
            this.subtitle = subtitle;
            this.poster = poster;
            this.back = back;
            this.stream = stream;
            this.subs = subs;
        }
    }

    /**
     * Pedido para tocar uma fonte; {@code videoType}/{@code videoId}: o vídeo no Stremio (para as legendas dos addons).
     * {@code dubKeys}: fontes dubladas do mesmo vídeo, na ordem de preferência, para tirar delas o áudio em português.
     */
    public record PlayRequest(String streamKey, String videoType, String videoId, String title, String subtitle, String poster, String back,
                              List<String> dubKeys, List<String> verifyKeys, Integer expectedMin, Boolean movie) {
        public PlayRequest(String streamKey, String videoType, String videoId, String title, String subtitle, String poster, String back) {
            this(streamKey, videoType, videoId, title, subtitle, poster, back, null, null, null, null);
        }
    }

    /**
     * A fonte é mesmo o vídeo escolhido? {@code verifyKeys}: fontes do mesmo vídeo com o nome conferido (a interface
     * escolhe), usadas de referência para o áudio; {@code expectedMin}: a duração do catálogo.
     */
    static final class Verify {
        volatile SameVideo.State state = SameVideo.State.CHECKING;
        volatile String message, reference;

        void finish(SameVideo.State st, String msg, String ref) { message = msg; reference = ref; state = st; }
    }

    /** Resultado da conferência: CHECKING, SAME, DIFFERENT ou UNSURE (sem como dizer). */
    public record VerifyStatus(String state, String message, String reference) {}

    /** Andamento da dublagem sincronizada; quando pronta, ela é a faixa de áudio {@code index}. */
    public record DubStatus(String state, String message, String source, Integer index, Double offset, Double speed, int done, int total) {}

    /** Dublagem de outra fonte para uma sessão. {@code a}/{@code r}: tempo_dublado = a + r · tempo_do_vídeo. */
    static final class Dub {
        final List<String> keys;
        volatile String state = "SYNCING", message = "Preparando a dublagem…", source;
        volatile String sid;
        volatile int track, total = DUB_WINDOWS + 1;
        final AtomicInteger done = new AtomicInteger();
        volatile double a, r = 1;
        /** As partes do episódio e o atraso de cada uma (uma só quando as versões têm as mesmas cenas). */
        volatile List<DubSync.Segment> plan = List.of();

        Dub(List<String> keys) { this.keys = keys; }
    }

    /** Trechos de 40 s espalhados pelo episódio que são procurados no áudio dublado. */
    static final int DUB_WINDOWS = 7;
    private static final double DUB_WINDOW_S = 40, DUB_SEARCH_S = 180;
    /**
     * Partes com atrasos diferentes: entre dois trechos que discordam e estão a mais de {@code DUB_GAP_S} um do outro,
     * mede trechos de {@code DUB_REFINE_S} no meio (até {@code DUB_REFINE_ROUNDS} rodadas), para achar onde muda.
     */
    private static final double DUB_GAP_S = 70, DUB_REFINE_S = 30;
    private static final int DUB_REFINE_ROUNDS = 4, DUB_MAX_PARTS = 6;

    /** O mesmo que {@link MediaInfo}, com os dados para o player mostrar e voltar ao título. */
    public record PlayInfo(double duration, String videoCodec, String pixFmt, boolean directPlay, List<LibraryService.AudioTrack> audio,
                           List<SubTrack> subtitles, List<LibraryService.SkipSegment> skips, int fonts, String quality,
                           String title, String subtitle, String poster, String back, StreamCheck check,
                           boolean subsPending, DubStatus dub, VerifyStatus verify) {}

    private static final Set<String> RESTRICTED = Set.of("connection", "content-length", "expect", "host", "upgrade", "range");

    private static final Logger log = LoggerFactory.getLogger(PlaybackService.class);

    private final AddonService addons;
    private final LibraryService library;
    private final int port;
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    // ALWAYS: há addons que redirecionam de https para um servidor http (NORMAL não segue essa troca e o player recebia
    // o 302 sem destino: sem vídeo e sem faixas de áudio). A fonte vem do addon, que já pode apontar para http direto.
    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.ALWAYS)
        .connectTimeout(Duration.ofSeconds(10)).build();
    private final JsonMapper json = JsonMapper.builder().build();
    /** Leituras longas (ffmpeg pela rede) da dublagem sincronizada: cada uma na sua thread virtual. */
    private static final java.util.concurrent.ExecutorService VIRTUAL = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();

    public PlaybackService(AddonService addons, LibraryService library, @Value("${server.port:8080}") int port) {
        this.addons = addons;
        this.library = library;
        this.port = port;
    }

    private static String sha(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))).substring(0, 24);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public Session session(String sid) {
        Session s = sessions.get(sid);
        if (s == null) throw new ApiException(HttpStatus.NOT_FOUND, "NO_SESSION", "Esta reprodução expirou. Volte ao título e escolha a fonte de novo.");
        return s;
    }

    public String create(PlayRequest r) {
        Parsed p = addons.target(r.streamKey());
        if (!"HTTP".equals(p.stream().kind())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "NOT_HTTP", "Fontes de torrent tocam pelo qBittorrent (Assistir enquanto baixa)");
        }
        String sid = "a" + sha(r.videoId() != null && !r.videoId().isBlank() ? r.videoType() + "|" + r.videoId() : r.streamKey());
        // legendas: as que vieram com a fonte e as dos addons de legenda, buscadas em paralelo
        CompletableFuture<List<ExtSub>> subs = CompletableFuture.supplyAsync(() -> {
            List<ExtSub> out = new ArrayList<>(p.target().subtitles());
            try {
                out.addAll(addons.subtitles(r.videoType(), r.videoId(), p.target().filename()));
            } catch (Exception ignored) { }
            return out;
        });
        Session prev = sessions.get(sid);
        Session s = new Session(sid, p.target().url(), p.target().headers(), p.target().filename(), r.title(), r.subtitle(), r.poster(),
            r.back(), p.stream(), subs);
        if (prev != null && prev.url.equals(s.url)) { s.info = prev.info; s.check = prev.check; }
        List<String> dubKeys = r.dubKeys() == null ? List.of()
            : r.dubKeys().stream().filter(k -> k != null && !k.isBlank() && !k.equals(r.streamKey())).distinct().limit(4).toList();
        if (!dubKeys.isEmpty()) {
            // a mesma fonte com as mesmas dublagens: aproveita o alinhamento já feito (ou em andamento)
            if (prev != null && prev.url.equals(s.url) && prev.dub != null && prev.dub.keys.equals(dubKeys) && !"FAILED".equals(prev.dub.state)) s.dub = prev.dub;
            else s.dub = new Dub(dubKeys);
        }
        sessions.put(sid, s);
        if (sessions.size() > 300) sessions.keySet().stream().filter(k -> !k.equals(sid)).findFirst().ifPresent(sessions::remove);
        // já começa a analisar o vídeo: quando o player abrir, as faixas e o formato estão prontos
        if (s.info == null) mediaAsync(s);
        if (s.dub != null && (prev == null || prev.dub != s.dub)) {
            Dub d = s.dub;
            Thread.ofVirtual().start(() -> syncDub(s, d));
        }
        List<String> refs = r.verifyKeys() == null ? List.of()
            : r.verifyKeys().stream().filter(k -> k != null && !k.isBlank() && !k.equals(r.streamKey())).distinct().limit(2).toList();
        if (!refs.isEmpty() || r.expectedMin() != null) {
            // a mesma fonte de novo: o veredito já dado vale
            if (prev != null && prev.url.equals(s.url) && prev.verify != null && prev.verify.state != SameVideo.State.UNSURE) s.verify = prev.verify;
            else {
                Verify v = s.verify = new Verify();
                boolean movie = Boolean.TRUE.equals(r.movie());
                Thread.ofVirtual().start(() -> verifySource(s, v, refs, r.expectedMin(), movie));
            }
        }
        return sid;
    }

    // ---------------------------------------------------------------- acesso à fonte

    private String tokenKey(String sid) { return "addon:" + sid; }

    public String token(String sid) {
        session(sid);
        return library.signToken(tokenKey(sid));
    }

    public void verify(String sid, String token) { library.checkToken(tokenKey(sid), token); }

    /** Endereço local da fonte (o proxy abaixo), usado pelo ffmpeg/ffprobe: assim os cabeçalhos da fonte valem para eles. */
    String localUrl(String sid) {
        return "http://127.0.0.1:" + port + "/api/addons/stream/" + sid + "?token="
            + URLEncoder.encode(library.signToken(tokenKey(sid)), StandardCharsets.UTF_8);
    }

    private HttpRequest.Builder request(Session s, String range) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(s.url)).GET().timeout(Duration.ofSeconds(30));
        boolean ua = false;
        for (var h : s.headers.entrySet()) {
            if (RESTRICTED.contains(h.getKey().toLowerCase(Locale.ROOT))) continue;
            ua |= h.getKey().equalsIgnoreCase("user-agent");
            try { b.header(h.getKey(), h.getValue()); } catch (IllegalArgumentException ignored) { }
        }
        if (!ua) b.header("User-Agent", "Mozilla/5.0 StreamHub");
        if (range != null) b.header("Range", range);
        return b;
    }

    /** Abre a fonte repassando o Range pedido pelo player (ou pelo ffmpeg). */
    public HttpResponse<InputStream> open(String sid, String range) throws IOException, InterruptedException {
        return http.send(request(session(sid), range).build(), HttpResponse.BodyHandlers.ofInputStream());
    }

    static String ext(String filename, String url) {
        for (String n : new String[] {filename, url == null ? null : url.replaceAll("[?#].*$", "")}) {
            if (n == null) continue;
            int dot = n.lastIndexOf('.');
            if (dot > 0 && dot > n.lastIndexOf('/')) {
                String e = n.substring(dot + 1).toLowerCase(Locale.ROOT);
                if (e.matches("[a-z0-9]{2,5}")) return e;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- informações para o player

    public MediaInfo media(String sid) {
        Session s = session(sid);
        if (s.info != null) return s.info;
        try {
            return mediaAsync(s).get(60, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof RuntimeException re) throw re;
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "NO_FFPROBE", "Não foi possível analisar o vídeo da fonte");
        } catch (java.util.concurrent.TimeoutException e) {
            throw new ApiException(HttpStatus.GATEWAY_TIMEOUT, "PROBE_TIMEOUT", "A fonte demorou demais para responder. Escolha outra.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERRUPTED", "Interrompido");
        }
    }

    /** Uma análise por sessão, mesmo com a verificação e o player pedindo ao mesmo tempo; uma falha pode ser tentada de novo. */
    private CompletableFuture<MediaInfo> mediaAsync(Session s) {
        synchronized (s) {
            CompletableFuture<MediaInfo> f = s.infoF;
            if (f != null && !(f.isDone() && f.isCompletedExceptionally())) return f;
            f = CompletableFuture.supplyAsync(() -> {
                MediaInfo m = library.probe(localUrl(s.id), ext(s.filename, s.url));
                // leitura vazia (a fonte não respondeu a tempo ou não entregou vídeo): não guarda, senão o player ficaria
                // sem as faixas de áudio até a sessão expirar, mesmo escolhendo a fonte de novo
                if (m.videoCodec() == null && m.audio().isEmpty())
                    throw new ApiException(HttpStatus.BAD_GATEWAY, "NO_MEDIA", "A fonte não entregou o vídeo. Tente de novo ou escolha outra.");
                s.info = m;
                return m;
            });
            s.infoF = f;
            return f;
        }
    }

    private static String lang3(String lang) {
        if (lang == null) return null;
        String l = lang.toLowerCase(Locale.ROOT);
        return switch (l) {
            case "pob", "pt-br", "pt_br", "ptbr", "pb" -> "por";
            case "pt", "por", "portuguese" -> "por";
            case "en", "eng", "english" -> "eng";
            case "es", "spa", "spanish", "spl" -> "spa";
            case "ja", "jpn", "japanese" -> "jpn";
            case "fr", "fre", "fra", "french" -> "fre";
            case "de", "ger", "deu", "german" -> "ger";
            case "it", "ita", "italian" -> "ita";
            default -> l;
        };
    }

    static boolean brazilian(String lang) {
        return lang != null && Set.of("pob", "pt-br", "pt_br", "ptbr", "pb").contains(lang.toLowerCase(Locale.ROOT));
    }

    /** Legendas externas (addons) depois das embutidas no vídeo; português primeiro. */
    List<ExtSub> external(Session s) { return external(s, 12_000); }

    /** {@code waitMs}: quanto esperar pelos addons de legenda; sem resposta até lá, a lista volta vazia (ainda não chegaram). */
    List<ExtSub> external(Session s, long waitMs) {
        List<ExtSub> all;
        try { all = s.subs.get(waitMs, TimeUnit.MILLISECONDS); } catch (Exception e) { return List.of(); }
        List<ExtSub> sorted = new ArrayList<>(all);
        sorted.sort((a, b) -> Integer.compare(rank(a.lang()), rank(b.lang())));
        return sorted.size() > 40 ? sorted.subList(0, 40) : sorted;
    }

    private static int rank(String lang) {
        if (brazilian(lang)) return 0;
        String l = lang3(lang);
        return "por".equals(l) ? 1 : "eng".equals(l) ? 2 : 3;
    }

    public PlayInfo info(String sid) {
        Session s = session(sid);
        MediaInfo m = media(sid);
        List<SubTrack> subs = new ArrayList<>(m.subtitles());
        // não segura o player esperando addons de legenda lentos: o player pede de novo enquanto subsPending
        for (ExtSub e : external(s, 1_500)) {
            String title = (brazilian(e.lang()) ? "Brazil · " : "") + e.source();
            subs.add(new SubTrack(subs.size(), "srt", lang3(e.lang()), title, true));
        }
        List<LibraryService.AudioTrack> audio = m.audio();
        DubStatus dub = null;
        Dub d = s.dub;
        if (d != null) {
            Integer index = null;
            if ("READY".equals(d.state)) {
                index = audio.size();
                audio = new ArrayList<>(audio);
                audio.add(new LibraryService.AudioTrack(index, "aac", "por", "Português (Brasil) · dublado sincronizado · " + d.source, 2));
            }
            dub = new DubStatus(d.state, d.message, d.source, index, "READY".equals(d.state) ? Math.round(d.a * 1000) / 1000.0 : null,
                "READY".equals(d.state) ? d.r : null, Math.min(d.done.get(), d.total), d.total);
        }
        Verify v = s.verify;
        VerifyStatus verify = v == null ? null : new VerifyStatus(v.state.name(), v.message, v.reference);
        return new PlayInfo(m.duration(), m.videoCodec(), m.pixFmt(), m.directPlay(), audio, subs, m.skips(), 0, m.quality(),
            s.title, s.subtitle, s.poster, s.back, s.check, !s.subs.isDone(), dub, verify);
    }

    public LibraryService.Transcode transcode(String sid, double start, int audio) {
        Session s = session(sid);
        MediaInfo m = media(sid);
        Dub d = s.dub;
        LibraryService.Transcode t;
        if (d != null && "READY".equals(d.state) && audio == m.audio().size()) {
            // os pedaços do áudio dublado que correspondem ao vídeo a partir do início pedido
            List<DubSync.Piece> ps = DubSync.pieces(d.plan, d.r, start);
            awaitSource(d.sid);
            LibraryService.ExternalAudio ext;
            if (ps.size() == 1 && !ps.getFirst().silence() && Double.isNaN(ps.getFirst().bTo())) {
                ext = new LibraryService.ExternalAudio(localUrl(d.sid), d.track, ps.getFirst().bFrom(), d.r, null);
            } else {
                double origin = ps.stream().filter(p -> !p.silence()).mapToDouble(DubSync.Piece::bFrom).findFirst().orElse(0);
                ext = new LibraryService.ExternalAudio(localUrl(d.sid), d.track, origin, d.r,
                    DubSync.filter(ps, "[1:a:" + d.track + "]", origin, d.r));
            }
            t = library.startTranscode(localUrl(sid), localUrl(sid), m, start, ext);
        } else {
            t = library.startTranscode(localUrl(sid), localUrl(sid), m, start, audio);
        }
        Process old = s.transcoding.getAndSet(t.process());
        if (old != null) old.destroyForcibly();
        return t;
    }

    public String subtitle(String sid, int index, boolean ass) {
        Session s = session(sid);
        MediaInfo m = media(sid);
        if (index < m.subtitles().size()) return library.extractSubtitle(localUrl(sid), m, index, ass);
        List<ExtSub> ext = external(s);
        int k = index - m.subtitles().size();
        if (ass || k < 0 || k >= ext.size()) throw new ApiException(HttpStatus.NOT_FOUND, "NO_SUB", "Legenda não encontrada");
        return library.toVtt(ext.get(k).url());
    }

    // ---------------------------------------------------------------- dublagem sincronizada

    /** Tenta as fontes dubladas na ordem até uma alinhar com segurança. */
    private void syncDub(Session s, Dub d) {
        MediaInfo main;
        try {
            main = media(s.id);
        } catch (RuntimeException e) {
            d.state = "FAILED";
            d.message = "Não foi possível analisar o vídeo desta fonte.";
            return;
        }
        syncDub(localUrl(s.id), main, d);
    }

    /** O mesmo para qualquer vídeo que o ffmpeg abra ({@code input}: uma sessão ou um arquivo da biblioteca). */
    void syncDub(String input, MediaInfo main, Dub d) {
        if (main.audio().isEmpty() || main.duration() < 60) {
            d.state = "FAILED";
            d.message = main.audio().isEmpty() ? "Esta fonte não tem áudio para comparar com a dublagem." : "Vídeo curto demais para sincronizar.";
            return;
        }
        List<String> reasons = new ArrayList<>();
        for (String key : d.keys) {
            String name;
            try {
                name = addons.target(key).stream().addonName();
            } catch (RuntimeException e) {
                continue;   // fonte expirou na lista
            }
            d.source = name;
            d.done.set(0);
            d.message = "Comparando o áudio com " + name + "…";
            try {
                String why = alignDub(input, d, key, main);
                if (why == null) {
                    long parts = d.plan.stream().filter(x -> !x.silence()).count();
                    d.message = String.format(Locale.ROOT, "Dublagem de %s sincronizada (ajuste de %+.0f ms%s%s).", name, d.a * 1000,
                        d.r == 1 ? "" : " e de velocidade", parts > 1 ? ", " + parts + " partes com atrasos diferentes" : "");
                    d.state = "READY";
                    return;
                }
                reasons.add(name + ": " + why);
            } catch (Exception e) {
                reasons.add(name + ": " + AddonClient.shortError(e));
            }
        }
        d.state = "FAILED";
        d.message = reasons.isEmpty() ? "Nenhuma fonte dublada disponível para sincronizar."
            : "Não deu para sincronizar com segurança. " + String.join(" · ", reasons);
    }

    /** Alinha uma fonte dublada; devolve null quando deu certo ou o motivo da recusa. */
    private String alignDub(String input, Dub d, String key, MediaInfo main) throws Exception {
        String bSid = create(new PlayRequest(key, null, null, "Dublagem", null, null, null));
        MediaInfo dub = media(bSid);
        if (dub.audio().isEmpty()) return "sem áudio";
        double ratio = dub.duration() > 0 ? dub.duration() / main.duration() : 1;
        if (ratio < 0.85 || ratio > 1.15) return String.format(Locale.ROOT, "duração muito diferente (%.0f min contra %.0f min)",
            dub.duration() / 60, main.duration() / 60);
        int track = portugueseTrack(dub.audio());
        int mainTrack = 0;
        for (LibraryService.AudioTrack t : main.audio()) if ("eng".equals(lang3(t.language()))) { mainTrack = t.index(); break; }

        // o áudio dublado inteiro (é leve: só o som, 8 mil amostras por segundo) e os trechos do vídeo, em paralelo
        final int mt = mainTrack;
        CompletableFuture<float[]> whole = CompletableFuture.supplyAsync(() -> {
            float[] f = onsets(localUrl(bSid), track, 0, 0);
            d.done.incrementAndGet();
            return f;
        }, VIRTUAL);
        double span = main.duration() - DUB_WINDOW_S - 10;
        List<CompletableFuture<DubSync.Point>> parts = new ArrayList<>();
        java.util.concurrent.Semaphore slots = new java.util.concurrent.Semaphore(4);
        for (int i = 0; i < DUB_WINDOWS; i++) {
            double t = Math.max(0, 5 + span * (0.04 + 0.92 * i / (DUB_WINDOWS - 1)));
            parts.add(CompletableFuture.supplyAsync(() -> {
                float[] a;
                slots.acquireUninterruptibly();
                try { a = onsets(input, mt, t, DUB_WINDOW_S); } finally { slots.release(); }
                d.done.incrementAndGet();
                float[] b = whole.join();
                double[] hit = DubSync.locate(a, b, (int) ((t - DUB_SEARCH_S) * DubSync.FPS), (int) ((t + DUB_SEARCH_S) * DubSync.FPS));
                return new DubSync.Point(t, hit[0] / DubSync.FPS - t, hit[1]);
            }, VIRTUAL));
        }
        List<DubSync.Point> points = new ArrayList<>();
        for (CompletableFuture<DubSync.Point> p : parts) points.add(p.get(4, TimeUnit.MINUTES));
        float[] b = whole.get(4, TimeUnit.MINUTES);
        double r = DubSync.speed(points);
        if (Double.isNaN(r)) return "poucos trechos parecidos (talvez outra edição ou outro áudio)";

        // partes com atrasos diferentes (uma versão com segundos a mais ou a menos): mede trechos entre as que discordam
        Set<Long> tried = new HashSet<>();
        for (int round = 0; round < DUB_REFINE_ROUNDS; round++) {
            List<List<DubSync.Point>> g = DubSync.groups(points, r);
            List<CompletableFuture<DubSync.Point>> more = new ArrayList<>();
            for (int i = 0; i + 1 < g.size(); i++) {
                DubSync.Point p = g.get(i).getLast(), q = g.get(i + 1).getFirst();
                if (q.t() - p.t() <= DUB_GAP_S) continue;
                double mid = (p.t() + q.t()) / 2;
                double lo = Math.min(DubSync.base(p, r), DubSync.base(q, r)), hi = Math.max(DubSync.base(p, r), DubSync.base(q, r));
                for (double t : new double[] {mid, mid - 25, mid + 25}) {
                    if (!tried.add(Math.round(t))) continue;
                    d.total++;
                    more.add(CompletableFuture.supplyAsync(() -> {
                        float[] a = onsets(input, mt, t, DUB_REFINE_S);
                        d.done.incrementAndGet();
                        double[] hit = DubSync.locate(a, b, (int) ((lo + r * t - 60) * DubSync.FPS), (int) ((hi + r * t + 60) * DubSync.FPS));
                        return new DubSync.Point(t, hit[0] / DubSync.FPS - t, hit[1]);
                    }, VIRTUAL));
                    break;
                }
            }
            if (more.isEmpty()) break;
            for (CompletableFuture<DubSync.Point> p : more) points.add(p.get(4, TimeUnit.MINUTES));
        }
        List<List<DubSync.Point>> g = DubSync.groups(points, r);
        int confident = g.stream().mapToInt(List::size).sum();
        if (g.isEmpty() || confident < 3 && !(confident == 2 && g.size() == 1)) return "poucos trechos parecidos (talvez outra edição ou outro áudio)";
        if (g.size() > DUB_MAX_PARTS) return "as versões têm cenas muito diferentes";

        // onde cada parte termina: procura o ponto exato da mudança no trecho entre os dois que discordam
        List<Double> c = new ArrayList<>();
        for (List<DubSync.Point> x : g) c.add(DubSync.mean(x, r));
        List<CompletableFuture<Double>> cuts = new ArrayList<>();
        for (int i = 0; i + 1 < g.size(); i++) {
            DubSync.Point p = g.get(i).getLast(), q = g.get(i + 1).getFirst();
            double c1 = c.get(i), c2 = c.get(i + 1);
            double from = Math.max(p.t(), (p.t() + q.t() + DUB_WINDOW_S) / 2 - 150), to = Math.min(q.t() + DUB_REFINE_S, from + 300);
            cuts.add(CompletableFuture.supplyAsync(() -> DubSync.cut(onsets(input, mt, from, to - from), from, b, r, c1, c2), VIRTUAL));
        }
        List<Double> at = new ArrayList<>();
        for (CompletableFuture<Double> x : cuts) at.add(x.get(4, TimeUnit.MINUTES));
        List<DubSync.Point> main0 = g.stream().max(java.util.Comparator.comparingInt(List::size)).orElseThrow();
        d.sid = bSid;
        d.track = track;
        d.r = r;
        d.a = DubSync.mean(main0, r);
        d.plan = DubSync.plan(c, at, r);
        log.info("Dublagem sincronizada: velocidade {}, partes {}", r, d.plan);
        return null;
    }

    /**
     * Fontes de streaming às vezes recusam uma conexão por um instante (limite de conexões seguidas): antes de começar,
     * confere se a fonte dublada responde e espera um pouco se não. Sem isso o ffmpeg falharia e o player mostraria erro.
     */
    void awaitSource(String sid) {
        for (int i = 0; i < 4; i++) {
            try {
                HttpResponse<InputStream> r = http.send(request(session(sid), "bytes=0-0").timeout(Duration.ofSeconds(10)).build(),
                    HttpResponse.BodyHandlers.ofInputStream());
                r.body().close();
                if (r.statusCode() < 400) return;
            } catch (IOException ignored) {
                // tenta de novo
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            try { Thread.sleep(1500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
    }

    /**
     * Confere a fonte: primeiro a duração (contra a do catálogo); depois trechos do áudio contra as fontes de referência,
     * no mesmo idioma quando as duas têm português (dublado com dublado bate muito melhor que dublado com o original).
     */
    private void verifySource(Session s, Verify v, List<String> refs, Integer expectedMin, boolean movie) {
        try {
            MediaInfo main = media(s.id);
            String wrong = SameVideo.durationMismatch(main.duration(), expectedMin, movie);
            if (wrong != null) { v.finish(SameVideo.State.DIFFERENT, wrong, null); return; }
            if (refs.isEmpty() || main.audio().isEmpty() || main.duration() < 120) { v.finish(SameVideo.State.UNSURE, null, null); return; }
            for (String key : refs) {
                AddonStream ref;
                try {
                    ref = addons.target(key).stream();
                } catch (RuntimeException e) {
                    continue;   // a referência expirou na lista
                }
                String label = ref.filename() != null ? ref.filename() : ref.description() == null ? ref.addonName() : ref.description().split("\n")[0];
                String bSid = create(new PlayRequest(key, null, null, "Referência", null, null, null));
                MediaInfo b = media(bSid);
                if (b.audio().isEmpty()) continue;
                int mainPt = ptTrack(main.audio()), refPt = ptTrack(b.audio());
                int mt = mainPt >= 0 && refPt >= 0 ? mainPt : originalTrack(main.audio());
                int rt = mainPt >= 0 && refPt >= 0 ? refPt : originalTrack(b.audio());
                double r = SameVideo.speed(main.duration(), b.duration());
                List<SameVideo.Hit> hits = new ArrayList<>();
                int planned = SameVideo.SPOTS.length;
                SameVideo.State st = SameVideo.State.CHECKING;
                for (double f : SameVideo.SPOTS) {
                    double t = Math.max(30, f * main.duration());
                    try {
                        float[] a = SameVideo.stretch(onsets(localUrl(s.id), mt, t, SameVideo.WINDOW_S), r);
                        double from = Math.max(0, r * t - SameVideo.SEARCH_S);
                        float[] w = onsets(localUrl(bSid), rt, from, 2 * SameVideo.SEARCH_S + SameVideo.WINDOW_S * r);
                        double[] hit = DubSync.locate(a, w, 0, w.length);
                        hits.add(new SameVideo.Hit(t, from + hit[0] / DubSync.FPS - r * t, hit[1]));
                    } catch (RuntimeException e) {
                        planned--;   // trecho que não chegou: decide com os outros
                    }
                    st = SameVideo.decide(hits, planned);
                    if (st != SameVideo.State.CHECKING) break;
                }
                log.info("Conferência da fonte {} ({}) com {}: {} {}", s.id, s.stream.addonName(), ref.addonName(), st, hits);
                if (st == SameVideo.State.SAME) { v.finish(st, "O áudio bate com o de " + label + ".", label); return; }
                if (st == SameVideo.State.DIFFERENT) {
                    v.finish(st, "O áudio não bate com o de " + label + ", uma fonte com o nome do título.", label);
                    return;
                }
            }
            v.finish(SameVideo.State.UNSURE, null, null);
        } catch (Exception e) {
            log.debug("Conferência da fonte {} sem resultado: {}", s.id, e.toString());
            v.finish(SameVideo.State.UNSURE, null, null);
        }
    }

    /** A faixa em português, ou -1. */
    static int ptTrack(List<LibraryService.AudioTrack> audio) {
        for (LibraryService.AudioTrack t : audio) if ("por".equals(lang3(t.language()))) return t.index();
        for (LibraryService.AudioTrack t : audio) if (t.title() != null && t.title().matches("(?i).*(portugu|brasil|brazil|dublad).*")) return t.index();
        return -1;
    }

    /** A faixa original: inglês quando marcada; senão, a primeira. */
    static int originalTrack(List<LibraryService.AudioTrack> audio) {
        for (LibraryService.AudioTrack t : audio) if ("eng".equals(lang3(t.language()))) return t.index();
        return audio.isEmpty() ? 0 : audio.getFirst().index();
    }

    /** A faixa em português da fonte dublada (as DUAL também têm inglês); sem marcação, a primeira. */
    static int portugueseTrack(List<LibraryService.AudioTrack> audio) {
        for (LibraryService.AudioTrack t : audio) if ("por".equals(lang3(t.language()))) return t.index();
        for (LibraryService.AudioTrack t : audio) if (t.title() != null && t.title().matches("(?i).*(portugu|brasil|brazil|dublad).*")) return t.index();
        return 0;
    }

    /** Curva de ataques do áudio de um trecho ({@code length} 0: até o fim), lida enquanto o ffmpeg decodifica. */
    private float[] onsets(String url, int track, double from, double length) {
        List<String> cmd = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-nostdin"));
        if (from > 0) cmd.addAll(List.of("-ss", String.format(Locale.ROOT, "%.3f", from)));
        if (length > 0) cmd.addAll(List.of("-t", String.format(Locale.ROOT, "%.3f", length)));
        cmd.addAll(List.of("-i", url, "-map", "0:a:" + track, "-vn", "-sn", "-ac", "1", "-ar", String.valueOf(DubSync.RATE),
            "-af", "aresample=async=1:first_pts=0", "-f", "f32le", "pipe:1"));
        Process p;
        try {
            p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (IOException e) {
            throw new IllegalStateException("ffmpeg indisponível");
        }
        // tempo limite: o processo é encerrado, e a leitura abaixo termina
        Thread killer = Thread.ofVirtual().start(() -> {
            try {
                if (!p.waitFor(length > 0 ? 120 : 600, TimeUnit.SECONDS)) p.destroyForcibly();
            } catch (InterruptedException ignored) {
                p.destroyForcibly();
            }
        });
        DubSync.Onsets o = new DubSync.Onsets();
        long total = 0;
        try (InputStream in = p.getInputStream()) {
            byte[] raw = new byte[64 * 1024];
            float[] f = new float[raw.length / 4];
            int keep = 0;
            for (int n; (n = in.read(raw, keep, raw.length - keep)) >= 0; ) {
                int have = keep + n, count = have / 4;
                java.nio.ByteBuffer.wrap(raw, 0, count * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(f, 0, count);
                o.push(f, count);
                total += count;
                keep = have - count * 4;
                System.arraycopy(raw, count * 4, raw, 0, keep);
            }
        } catch (IOException e) {
            throw new IllegalStateException("falha ao ler o áudio");
        } finally {
            p.destroyForcibly();
            killer.interrupt();
        }
        if (total < DubSync.RATE * 5L) throw new IllegalStateException("o áudio não chegou");
        return o.finish();
    }

    // ---------------------------------------------------------------- verificação

    /** Trecho baixado no teste de velocidade. */
    record Sample(boolean ok, int status, long ttfbMs, long bytes, long elapsedMs, int stalls, double cv, Long total, boolean ranged,
                  String contentType, String error) {
        /** Amostras muito curtas só contam se trouxeram bastante dado (fonte rápida); senão a conta não é confiável. */
        Double mbps() {
            if (!ok || bytes <= 0 || (elapsedMs < 300 && bytes < (4L << 20))) return null;
            return bytes * 8.0 / (Math.max(elapsedMs, 1) / 1000.0) / 1e6;
        }
    }

    Sample sample(Session s, long from, long maxBytes, long maxMs) {
        long t0 = System.nanoTime();
        HttpResponse<InputStream> r;
        try {
            r = http.send(request(s, "bytes=" + from + "-").timeout(Duration.ofSeconds(15)).build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (Exception e) {
            return new Sample(false, 0, 0, 0, 0, 0, 0, null, false, null, AddonClient.shortError(e));
        }
        long ttfb = (System.nanoTime() - t0) / 1_000_000;
        int status = r.statusCode();
        String type = r.headers().firstValue("content-type").orElse(null);
        Long total = null;
        String cr = r.headers().firstValue("content-range").orElse(null);
        if (cr != null && cr.contains("/")) {
            try { total = Long.parseLong(cr.substring(cr.indexOf('/') + 1).trim()); } catch (NumberFormatException ignored) { }
        } else if (status == 200) {
            total = r.headers().firstValueAsLong("content-length").stream().boxed().findFirst().orElse(null);
        }
        if (status >= 400) {
            try { r.body().close(); } catch (IOException ignored) { }
            return new Sample(false, status, ttfb, 0, 0, 0, 0, total, false, type, "HTTP " + status);
        }
        AtomicLong bytes = new AtomicLong();
        AtomicInteger stalls = new AtomicInteger();
        List<Long> buckets = new ArrayList<>();   // bytes por meio segundo
        long start = System.nanoTime();
        InputStream in = r.body();
        Thread reader = Thread.ofVirtual().start(() -> {
            byte[] buf = new byte[64 * 1024];
            long last = System.nanoTime();
            try {
                for (int n; (n = in.read(buf)) >= 0; ) {
                    long now = System.nanoTime();
                    if (now - last > 1_000_000_000L) stalls.incrementAndGet();
                    last = now;
                    int b = (int) ((now - start) / 500_000_000L);
                    synchronized (buckets) {
                        while (buckets.size() <= b) buckets.add(0L);
                        buckets.set(b, buckets.get(b) + n);
                    }
                    if (bytes.addAndGet(n) >= maxBytes || now - start >= maxMs * 1_000_000L) break;
                }
            } catch (IOException ignored) {
                // fechado pelo tempo limite
            }
        });
        try {
            reader.join(Duration.ofMillis(maxMs + 1500));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        boolean stuck = reader.isAlive();
        try { in.close(); } catch (IOException ignored) { }
        long elapsed = Math.max(1, (System.nanoTime() - start) / 1_000_000);
        if (stuck) stalls.incrementAndGet();
        double cv;
        synchronized (buckets) { cv = variation(buckets); }
        return new Sample(bytes.get() > 0, status, ttfb, bytes.get(), elapsed, stalls.get(), cv, total, status == 206, type,
            bytes.get() > 0 ? null : "nenhum dado recebido");
    }

    /** Coeficiente de variação da velocidade, ignorando o primeiro segundo (início da conexão) e o último trecho. */
    static double variation(List<Long> buckets) {
        if (buckets.size() < 5) return 0;
        List<Long> b = buckets.subList(2, buckets.size() - 1);
        double mean = b.stream().mapToLong(Long::longValue).average().orElse(0);
        if (mean <= 0) return 0;
        double var = b.stream().mapToDouble(x -> (x - mean) * (x - mean)).sum() / b.size();
        return Math.sqrt(var) / mean;
    }

    private record Probe(Integer width, Integer height, String codec, String pixFmt, String hdr, Double fps, Double bitrateMbps,
                         Double duration, List<String> audio, List<String> subs) {}

    private Probe probe(String sid) {
        try {
            String out = library.runTool(40, "ffprobe", "-v", "error", "-print_format", "json", "-show_format", "-show_streams", localUrl(sid));
            Map<String, Object> root = J.map(json.readValue(out, Map.class));
            Map<String, Object> format = J.map(root.get("format"));
            Integer w = null, h = null;
            String codec = null, pix = null, hdr = null;
            Double fps = null, vbr = null;
            List<String> audio = new ArrayList<>(), subs = new ArrayList<>();
            for (Map<String, Object> st : J.maps(root.get("streams"))) {
                String type = J.str(st.get("codec_type"));
                Map<String, Object> tags = J.map(st.get("tags"));
                if ("video".equals(type) && codec == null && !"mjpeg".equals(st.get("codec_name")) && !"png".equals(st.get("codec_name"))) {
                    codec = J.str(st.get("codec_name"));
                    pix = J.str(st.get("pix_fmt"));
                    w = J.integer(st.get("width"));
                    h = J.integer(st.get("height"));
                    String transfer = J.str(st.get("color_transfer"));
                    if ("smpte2084".equals(transfer)) hdr = "HDR10";
                    else if ("arib-std-b67".equals(transfer)) hdr = "HLG";
                    for (Map<String, Object> sd : J.maps(st.get("side_data_list"))) {
                        if (String.valueOf(sd.get("side_data_type")).toLowerCase(Locale.ROOT).contains("dovi")) hdr = "Dolby Vision";
                    }
                    String rate = J.str(st.get("avg_frame_rate"));
                    if (rate == null || rate.startsWith("0")) rate = J.str(st.get("r_frame_rate"));
                    if (rate != null && rate.contains("/")) {
                        String[] f = rate.split("/");
                        try {
                            double d = Double.parseDouble(f[1]);
                            if (d > 0) fps = Math.round(Double.parseDouble(f[0]) / d * 100) / 100.0;
                        } catch (NumberFormatException ignored) { }
                    }
                    try { vbr = st.get("bit_rate") == null ? null : Double.parseDouble(J.str(st.get("bit_rate"))) / 1e6; } catch (NumberFormatException ignored) { }
                } else if ("audio".equals(type)) {
                    String lang = J.str(tags.get("language"));
                    Integer ch = J.integer(st.get("channels"));
                    audio.add((lang == null ? "idioma não marcado" : lang) + " · " + J.str(st.get("codec_name"))
                        + (ch == null ? "" : ch > 2 ? " " + (ch == 6 ? "5.1" : ch == 8 ? "7.1" : ch + "ch") : ch == 1 ? " mono" : " estéreo"));
                } else if ("subtitle".equals(type)) {
                    String lang = J.str(tags.get("language"));
                    subs.add((lang == null ? "?" : lang) + (tags.get("title") == null ? "" : " · " + tags.get("title")));
                }
            }
            Double duration = null, bitrate = null;
            try { duration = format.get("duration") == null ? null : Double.parseDouble(J.str(format.get("duration"))); } catch (NumberFormatException ignored) { }
            try { bitrate = format.get("bit_rate") == null ? null : Double.parseDouble(J.str(format.get("bit_rate"))) / 1e6; } catch (NumberFormatException ignored) { }
            if (bitrate == null) bitrate = vbr;
            if (codec == null) return null;
            return new Probe(w, h, codec, pix, hdr, fps, bitrate, duration, audio, subs);
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String codecLabel(String c) {
        if (c == null) return null;
        return switch (c) {
            case "h264" -> "H.264";
            case "hevc" -> "HEVC (H.265)";
            case "av1" -> "AV1";
            case "vp9" -> "VP9";
            case "mpeg4" -> "MPEG-4";
            default -> c.toUpperCase(Locale.ROOT);
        };
    }

    /** Testa a fonte: conexão (velocidade, paradas, salto para o meio) e o vídeo em si (resolução, codec, taxa de bits). */
    public StreamCheck check(String sid, boolean force) {
        Session s = session(sid);
        if (s.check != null && !force) return s.check;
        AddonStream st = s.stream;
        boolean hls = "m3u8".equals(ext(s.filename, s.url));
        List<String> notes = new ArrayList<>();
        CompletableFuture<Probe> probeF = CompletableFuture.supplyAsync(() -> probe(sid));
        Sample a = hls ? null : sample(s, 0, 48L << 20, 7000);
        if (a != null && !a.ok()) {
            StreamCheck c = new StreamCheck("HTTP", "OFFLINE", StreamCheck.headline("OFFLINE"),
                List.of("A fonte não respondeu" + (a.error() == null ? "." : " (" + a.error() + ").") + " Escolha outra."), List.of(),
                a.ttfbMs() > 0 ? a.ttfbMs() : null, null, null, null, null, null, null, st.resolution(), null, null, null, null, null, null,
                null, null, null, List.of(), List.of(), null, null);
            s.check = c;
            probeF.cancel(true);
            return c;
        }
        Sample b = null;
        if (a != null && a.ranged() && a.total() != null && a.total() > (64L << 20)) b = sample(s, a.total() / 2, 8L << 20, 3500);
        Probe p;
        try { p = probeF.get(45, TimeUnit.SECONDS); } catch (Exception e) { p = null; }
        if (p == null && hls) {
            StreamCheck c = new StreamCheck("HTTP", "OFFLINE", StreamCheck.headline("OFFLINE"),
                List.of("Não foi possível abrir o vídeo desta fonte. Escolha outra."), List.of(), null, null, null, null, null, null,
                null, st.resolution(), null, null, null, null, null, null, null, null, null, List.of(), List.of(), null, null);
            s.check = c;
            return c;
        }

        // sem if/else com double e null juntos: o ternário converteria o null em número (NullPointerException quando a
        // fonte não informa o tamanho, como as de HLS e as de link sem Content-Length)
        Double size = null;
        if (a != null && a.total() != null) size = (double) a.total();
        else if (st.sizeBytes() != null) size = (double) st.sizeBytes();
        Double required = p != null ? p.bitrateMbps() : null;
        if (required == null && p != null && p.duration() != null && p.duration() > 0 && size != null) required = size * 8 / p.duration() / 1e6;
        // picos de taxa de bits passam da média: pede 20% de folga
        Double requiredPeak = required == null ? null : required * 1.2;
        Double mbps = a == null ? null : a.mbps();
        if (b != null && b.mbps() != null && mbps != null) mbps = Math.min(mbps, Math.max(b.mbps(), mbps * 0.5));
        int stalls = (a == null ? 0 : a.stalls()) + (b == null ? 0 : b.stalls());
        StreamCheck.Verdict v = StreamCheck.verdict(mbps, requiredPeak, a == null ? 0 : a.ttfbMs(), stalls, a == null ? 0 : a.cv(),
            a == null ? null : a.ranged(), b == null ? null : b.ok());
        List<String> issues = new ArrayList<>(v.issues());
        String verdict = v.level();
        if (p == null) {
            verdict = verdict.equals("ESTAVEL") ? "ATENCAO" : verdict;
            issues.add("Não foi possível analisar o vídeo (formato, resolução). Ele ainda pode tocar.");
        }
        if (hls) notes.add("Transmissão em partes (HLS): a velocidade é testada pelo player durante a reprodução.");

        String resolution = p == null ? null : LibraryService.resolutionOf(p.width() == null ? 0 : p.width(), p.height() == null ? 0 : p.height());
        String claimed = "?".equals(st.resolution()) ? null : st.resolution();
        if (resolution != null && claimed != null && !claimed.equals(resolution)) {
            issues.add("O addon anuncia " + claimed + ", mas o vídeo é " + resolution + ".");
            if (verdict.equals("ESTAVEL")) verdict = "ATENCAO";
        }
        String[] tier = StreamCheck.tier(resolution != null ? resolution : claimed, p == null ? null : p.bitrateMbps() != null ? p.bitrateMbps() : required, p == null ? st.codec() : p.codec());
        if (resolution != null && "BAIXA".equals(tier[0]) && StreamCheck.HIGH_RES.contains(resolution)) {
            issues.add("A resolução é " + resolution + ", mas com tão pouca informação por segundo a imagem fica como a de um vídeo menor"
                + " (comprimido demais ou ampliado de uma resolução mais baixa).");
            if (verdict.equals("ESTAVEL")) verdict = "ATENCAO";
        }
        Boolean playable = null;
        if (p != null) {
            playable = Set.of("h264", "vp9", "av1", "vp8").contains(p.codec()) && (p.pixFmt() == null || "yuv420p".equals(p.pixFmt()));
            if (!playable) notes.add("O navegador não toca " + codecLabel(p.codec()) + (p.pixFmt() != null && p.pixFmt().contains("10") ? " 10 bits" : "")
                + " direto: o servidor converte durante a reprodução (usa a GPU se houver).");
            if (p.hdr() != null) notes.add(p.hdr() + ": em telas sem HDR as cores podem ficar lavadas.");
        }
        if (Boolean.TRUE.equals(st.notWebReady())) notes.add("O addon marcou esta fonte como não pronta para navegador: ela passa pelo servidor.");

        StreamCheck c = new StreamCheck("HTTP", verdict, StreamCheck.headline(verdict), issues, notes,
            a == null ? null : a.ttfbMs(), mbps == null ? null : Math.round(mbps * 10) / 10.0,
            requiredPeak == null ? null : Math.round(requiredPeak * 10) / 10.0, a == null ? null : a.ranged(),
            size == null ? null : size.longValue(), stalls, resolution, claimed,
            p == null ? null : p.width(), p == null ? null : p.height(), p == null ? null : codecLabel(p.codec()), p == null ? null : p.hdr(),
            p == null ? null : p.fps(), round1(p != null && p.bitrateMbps() != null ? p.bitrateMbps() : required),
            p == null ? null : p.duration(), tier[0], tier[1], p == null ? List.of() : p.audio(), p == null ? List.of() : p.subs(), playable, null);
        s.check = c;
        return c;
    }

    /** Uma casa decimal; null continua null (sem ternário com double, que converteria o null em número). */
    private static Double round1(Double v) {
        if (v == null) return null;
        return Math.round(v * 10) / 10.0;
    }

    /**
     * Torrents não são testados antes (seria preciso começar a baixar): avalia pelo que o addon informa e confere se o
     * anúncio faz sentido: o tamanho do arquivo para a duração (taxa de bits estimada) e o nome do arquivo contra o anúncio.
     * {@code runtimeMin}: duração do episódio/filme, quando conhecida.
     */
    public StreamCheck checkTorrent(String streamKey, Integer runtimeMin) {
        AddonStream st = addons.target(streamKey).stream();
        StreamCheck.Verdict v = StreamCheck.torrentVerdict(st.seeders());
        String res = "?".equals(st.resolution()) ? null : st.resolution();
        Double estimated = StreamCheck.estimatedMbps(st.sizeBytes(), runtimeMin);
        StreamCheck.Verdict q = StreamCheck.claimCheck(res, st.filename() == null ? null : ReleaseParser.resolution(st.filename()),
            estimated, st.codec());
        String verdict = v.level();
        List<String> issues = new ArrayList<>(v.issues());
        issues.addAll(q.issues());
        if (!q.issues().isEmpty() && verdict.equals("ESTAVEL")) verdict = "ATENCAO";
        String[] tier = StreamCheck.tier(res, estimated, st.codec());
        List<String> notes = new ArrayList<>();
        notes.add("A velocidade real aparece ao começar: o torrent baixa em ordem pelo qBittorrent e o player abre quando o começo chegar.");
        if (st.codec() != null && !st.codec().equals("H.264")) notes.add(st.codec() + " é convertido pelo servidor durante a reprodução.");
        if (st.hdr() != null) notes.add(st.hdr() + ": em telas sem HDR as cores podem ficar lavadas.");
        notes.add(estimated == null ? "Qualidade lida do nome do arquivo; o player confere a resolução real ao abrir."
            : "Taxa de bits estimada pelo tamanho do arquivo e a duração; o player confere a resolução real ao abrir.");
        return new StreamCheck("TORRENT", verdict, StreamCheck.headline(verdict), issues, notes, null, null, null, null,
            st.sizeBytes(), null, null, res, null, null, st.codec(), st.hdr(), null,
            estimated == null ? null : Math.round(estimated * 10) / 10.0, runtimeMin == null ? null : runtimeMin * 60.0, tier[0], tier[1],
            st.audioHints(), st.subtitleHints(), null, st.seeders());
    }

    /** Cabeçalhos da resposta da fonte que o proxy repassa ao player. */
    static Map<String, String> passHeaders(HttpResponse<?> r, String filename) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String h : List.of("content-length", "content-range", "accept-ranges", "content-type")) {
            r.headers().firstValue(h).ifPresent(v -> out.put(h, v));
        }
        String type = out.get("content-type");
        if (type == null || type.startsWith("application/octet-stream") || type.startsWith("binary/")) {
            String e = ext(filename, r.uri().getPath());
            out.put("content-type", "mp4".equals(e) || "m4v".equals(e) ? "video/mp4" : "webm".equals(e) ? "video/webm"
                : "mkv".equals(e) ? "video/x-matroska" : "application/octet-stream");
        }
        return out;
    }
}
