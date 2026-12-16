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

    /** Pedido para tocar uma fonte; {@code videoType}/{@code videoId}: o vídeo no Stremio (para as legendas dos addons). */
    public record PlayRequest(String streamKey, String videoType, String videoId, String title, String subtitle, String poster, String back) {}

    /** O mesmo que {@link MediaInfo}, com os dados para o player mostrar e voltar ao título. */
    public record PlayInfo(double duration, String videoCodec, String pixFmt, boolean directPlay, List<LibraryService.AudioTrack> audio,
                           List<SubTrack> subtitles, List<LibraryService.SkipSegment> skips, int fonts, String quality,
                           String title, String subtitle, String poster, String back, StreamCheck check,
                           boolean subsPending) {}

    private static final Set<String> RESTRICTED = Set.of("connection", "content-length", "expect", "host", "upgrade", "range");

    private final AddonService addons;
    private final LibraryService library;
    private final int port;
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    // ALWAYS: há addons que redirecionam de https para um servidor http (NORMAL não segue essa troca e o player recebia
    // o 302 sem destino: sem vídeo e sem faixas de áudio). A fonte vem do addon, que já pode apontar para http direto.
    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.ALWAYS)
        .connectTimeout(Duration.ofSeconds(10)).build();
    private final JsonMapper json = JsonMapper.builder().build();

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
        sessions.put(sid, s);
        if (sessions.size() > 300) sessions.keySet().stream().filter(k -> !k.equals(sid)).findFirst().ifPresent(sessions::remove);
        // já começa a analisar o vídeo: quando o player abrir, as faixas e o formato estão prontos
        if (s.info == null) mediaAsync(s);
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
        return new PlayInfo(m.duration(), m.videoCodec(), m.pixFmt(), m.directPlay(), m.audio(), subs, m.skips(), 0, m.quality(),
            s.title, s.subtitle, s.poster, s.back, s.check, !s.subs.isDone());
    }

    public LibraryService.Transcode transcode(String sid, double start, int audio) {
        return library.startTranscode(localUrl(sid), localUrl(sid), media(sid), start, audio);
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
