package com.streamhub.addon;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.streamhub.addon.PlaybackService.Dub;
import com.streamhub.config.ApiException;
import com.streamhub.library.JellyfinClient;
import com.streamhub.library.LibraryService;
import com.streamhub.library.LibraryService.AudioTrack;
import com.streamhub.library.LibraryService.MediaInfo;
import com.streamhub.library.LibraryService.SubTrack;
import com.streamhub.storage.StorageLocation;
import com.streamhub.storage.StorageService;

import jakarta.annotation.PreDestroy;

/**
 * Episódio pronto para a TV: um MKV com o áudio em português já sincronizado (principal) e o original como segunda faixa.
 * A imagem vem de uma fonte direta dos addons, que é baixada, ou de um arquivo que já está na biblioteca; a dublagem, de
 * outra fonte, alinhada como no "Dublado sincronizado" do player. A imagem e o áudio original são copiados sem perda.
 */
@Service
public class DubExportService {
    private static final Logger log = LoggerFactory.getLogger(DubExportService.class);
    /** Arquivos em andamento: ficam fora da biblioteca (a extensão não é de vídeo) e são apagados se o servidor reiniciar. */
    private static final String TEMP = ".streamhub-dub-";
    private static final int DOWNLOAD_TRIES = 6;
    private static final long STALL_MS = 60_000;

    /**
     * {@code streamKey} (fonte a baixar) ou {@code libraryId} (arquivo que já existe); {@code dubKeys}: fontes dubladas,
     * na ordem de preferência. {@code dubbed}: a própria fonte diz ser dublada (não precisa de outra).
     */
    public record Request(String streamKey, String libraryId, List<String> dubKeys, String kind, String title, Integer season,
                          Integer episode, Long locationId, Boolean dubbed) {}

    public record View(String id, String title, String state, String message, double progress, long downloaded, long size,
                       String destination, String libraryId, Instant created) {}

    private static final class Job {
        final String id = UUID.randomUUID().toString().substring(0, 8);
        final Request req;
        final String title;
        final Instant created = Instant.now();
        final Path target;
        final long locationId;
        volatile String state = "QUEUED", message = "Na fila", libraryId;
        volatile double progress;
        volatile long downloaded, size;
        volatile boolean cancelled;
        volatile Process process;
        volatile InputStream body;

        Job(Request req, String title, Path target, long locationId) {
            this.req = req;
            this.title = title;
            this.target = target;
            this.locationId = locationId;
        }

        boolean finished() { return List.of("DONE", "FAILED", "CANCELLED").contains(state); }

        void step(String state, String message) {
            if (cancelled) throw new Cancelled();
            this.state = state;
            this.message = message;
            this.progress = 0;
        }

        Path temp(String kind) { return target.resolveSibling(TEMP + id + "." + kind); }
    }

    private static final class Cancelled extends RuntimeException {}

    private final PlaybackService playback;
    private final AddonService addons;
    private final LibraryService library;
    private final StorageService storage;
    private final JellyfinClient jellyfin;
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    /** Um por vez: cada um lê e grava arquivos grandes. */
    private final ExecutorService queue = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("dublagem").daemon().factory());

    public DubExportService(PlaybackService playback, AddonService addons, LibraryService library, StorageService storage, JellyfinClient jellyfin) {
        this.playback = playback;
        this.addons = addons;
        this.library = library;
        this.storage = storage;
        this.jellyfin = jellyfin;
    }

    // ---------------------------------------------------------------- pedidos

    public synchronized View start(Request r) {
        boolean local = r.libraryId() != null && !r.libraryId().isBlank();
        List<String> dubs = r.dubKeys() == null ? List.of() : r.dubKeys().stream().filter(k -> k != null && !k.isBlank()).distinct().limit(4).toList();
        if (dubs.isEmpty() && !Boolean.TRUE.equals(r.dubbed()))
            throw new ApiException(HttpStatus.BAD_REQUEST, "NO_DUB", "Nenhuma fonte dublada deste vídeo para tirar o áudio em português");
        Path target;
        StorageLocation loc;
        String title;
        if (local) {
            Path file = library.resolve(r.libraryId());
            if (library.downloading(file)) throw new ApiException(HttpStatus.CONFLICT, "DOWNLOADING", "Espere o download deste episódio terminar");
            loc = storage.get(library.locationOf(r.libraryId()));
            storage.requireOnline(loc);
            storage.requireSpace(file.getParent(), file.toFile().length());
            String name = file.getFileName().toString();
            title = name.substring(0, name.lastIndexOf('.'));
            target = file.resolveSibling(title + " [Dublado].mkv");
        } else {
            if (r.streamKey() == null || r.streamKey().isBlank()) throw new ApiException(HttpStatus.BAD_REQUEST, "NO_SOURCE", "Escolha a fonte do vídeo");
            var s = addons.target(r.streamKey()).stream();
            if (!"HTTP".equals(s.kind())) throw new ApiException(HttpStatus.BAD_REQUEST, "NOT_HTTP",
                "Torrent: baixe o episódio normalmente e depois adicione a dublagem ao arquivo da biblioteca");
            loc = storage.pick(r.locationId(), r.kind() == null ? "GENERAL" : r.kind());
            storage.requireOnline(loc);
            title = fileTitle(r.title(), r.season(), r.episode());
            target = storage.resolveDestination(loc, folder(r.title(), r.season()) + "/" + title + quality(s.resolution()) + " [Dublado].mkv");
            // o arquivo baixado e o MKV ficam no disco ao mesmo tempo por alguns instantes
            storage.requireSpace(target, s.sizeBytes() == null ? 0 : 2 * s.sizeBytes());
        }
        for (Job j : jobs.values()) {
            if (!j.finished() && j.target.equals(target)) throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE", "Este episódio já está sendo preparado");
        }
        if (Files.exists(target)) throw new ApiException(HttpStatus.CONFLICT, "EXISTS", "Já existe uma versão dublada deste episódio na biblioteca");
        Job job = new Job(new Request(r.streamKey(), local ? r.libraryId() : null, dubs, r.kind(), r.title(), r.season(), r.episode(), r.locationId(), r.dubbed()),
            title, target, loc.getId());
        jobs.put(job.id, job);
        queue.submit(() -> run(job));
        return view(job);
    }

    public List<View> list() {
        return jobs.values().stream().sorted(Comparator.comparing((Job j) -> j.created).reversed()).map(DubExportService::view).toList();
    }

    /** Cancela o que está em andamento ou tira da lista o que terminou (o arquivo pronto fica). */
    public void remove(String id) {
        Job j = jobs.get(id);
        if (j == null) return;
        if (j.finished()) { jobs.remove(id); return; }
        cancel(j);
        jobs.remove(id);
    }

    private static void cancel(Job j) {
        j.cancelled = true;
        Process p = j.process;
        if (p != null) p.destroyForcibly();
        InputStream b = j.body;
        if (b != null) try { b.close(); } catch (IOException ignored) { }
    }

    private static View view(Job j) {
        return new View(j.id, j.title, j.state, j.message, j.progress, j.downloaded, j.size, j.target.getParent().toString(), j.libraryId, j.created);
    }

    // ---------------------------------------------------------------- nomes

    static String safe(String s) {
        String t = (s == null ? "" : s).replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "").replaceAll("\\s+", " ").trim().replaceAll("^\\.+|\\.+$", "");
        return t.isBlank() ? "Vídeo" : t.length() > 120 ? t.substring(0, 120).trim() : t;
    }

    static String folder(String title, Integer season) {
        return safe(title) + (season == null ? "" : String.format(Locale.ROOT, "/Season %02d", season));
    }

    /** "Título - S02E12", "Título - 012" (numeração corrida) ou só o título: a biblioteca e o Jellyfin reconhecem. */
    static String fileTitle(String title, Integer season, Integer episode) {
        if (episode == null) return safe(title);
        return safe(title) + (season == null ? String.format(Locale.ROOT, " - %03d", episode) : String.format(Locale.ROOT, " - S%02dE%02d", season, episode));
    }

    private static String quality(String resolution) {
        return resolution == null || resolution.isBlank() || "?".equals(resolution) ? "" : " [" + safe(resolution) + "]";
    }

    // ---------------------------------------------------------------- trabalho

    private void run(Job j) {
        if (j.cancelled) return;
        Path video = j.temp("video"), out = j.temp("mkv.part");
        try {
            Files.createDirectories(j.target.getParent());
            String input;
            MediaInfo main;
            if (j.req.libraryId() != null) {
                j.step("SYNCING", "Lendo o episódio da biblioteca…");
                input = library.resolve(j.req.libraryId()).toString();
                main = library.info(j.req.libraryId());
            } else {
                j.step("DOWNLOADING", "Baixando o episódio…");
                download(j, playback.create(new PlaybackService.PlayRequest(j.req.streamKey(), null, null, j.title, null, null, null)), video);
                input = video.toString();
                main = library.probe(input, "mkv");
                if (main.videoCodec() == null || main.duration() < 1) throw new IllegalStateException("O arquivo baixado não é um vídeo. Escolha outra fonte.");
            }

            int own = PlaybackService.ptTrack(main.audio());
            if (own < 0 && Boolean.TRUE.equals(j.req.dubbed()) && unlabeled(main.audio())) own = 0;
            if (own < 0 && j.req.dubKeys().isEmpty())
                throw new IllegalStateException("Esta fonte se anuncia em português, mas o áudio é de outro idioma, e não há outra fonte dublada para tirar a dublagem.");
            Dub dub = null;
            if (own < 0) {
                j.step("SYNCING", "Sincronizando a dublagem…");
                Dub d = dub = new Dub(j.req.dubKeys());
                Thread watch = Thread.ofVirtual().start(() -> {
                    while (!Thread.interrupted() && !j.finished()) {
                        j.progress = Math.min(1, (double) d.done.get() / Math.max(1, d.total));
                        if ("SYNCING".equals(d.state)) j.message = d.message;
                        try { Thread.sleep(500); } catch (InterruptedException e) { return; }
                    }
                });
                try { playback.syncDub(input, main, d); } finally { watch.interrupt(); }
                if (j.cancelled) throw new Cancelled();
                if (!"READY".equals(d.state)) throw new IllegalStateException(d.message);
            }

            j.step("MUXING", "Montando o MKV com o áudio em português…");
            for (int attempt = 1; ; attempt++) {
                mux(j, input, main, dub, own, out);
                String problem = problem(out, main, dub);
                if (problem == null) break;
                log.warn("MKV dublado incompleto ({}): {}", j.title, problem);
                if (attempt == 2) throw new IllegalStateException(problem);
            }
            if (j.cancelled) throw new Cancelled();
            Files.move(out, j.target, StandardCopyOption.ATOMIC_MOVE);
            j.libraryId = library.idFor(j.locationId, j.target);
            j.progress = 1;
            j.message = dub == null ? "Pronto: o vídeo já tinha áudio em português, agora como principal." : "Pronto. " + dub.message;
            j.state = "DONE";
            try { jellyfin.refreshLibrary(); } catch (RuntimeException e) { log.debug("Jellyfin não atualizado: {}", e.toString()); }
        } catch (Cancelled e) {
            j.state = "CANCELLED";
            j.message = "Cancelado";
        } catch (Exception e) {
            if (j.cancelled) { j.state = "CANCELLED"; j.message = "Cancelado"; }
            else {
                log.warn("Dublagem de {} falhou: {}", j.title, e.toString());
                j.message = e instanceof ApiException || e instanceof IllegalStateException ? e.getMessage() : "Falhou: " + AddonClient.shortError(e);
                j.state = "FAILED";
            }
        } finally {
            for (Path p : List.of(video, out)) try { Files.deleteIfExists(p); } catch (IOException ignored) { }
        }
    }

    /** Áudio único e sem idioma informado: só aí vale a palavra da fonte ("PT-BR" no nome costuma ser só a legenda). */
    static boolean unlabeled(List<AudioTrack> audio) {
        if (audio.size() != 1) return false;
        String lang = audio.getFirst().language();
        return lang == null || lang.isBlank() || "und".equals(lang);
    }

    /** Baixa a fonte inteira; quando a conexão cai, continua do ponto em que parou. */
    private void download(Job j, String sid, Path to) throws IOException, InterruptedException {
        long have = 0;
        int failures = 0;
        String last = "a conexão caiu";
        while (true) {
            long before = have;
            AtomicLong lastData = new AtomicLong(System.currentTimeMillis());
            Thread watchdog = null;
            try {
                HttpResponse<InputStream> r = playback.open(sid, "bytes=" + have + "-");
                j.body = r.body();
                try (InputStream in = r.body()) {
                    int status = r.statusCode();
                    if (status == 416 && have > 0 && (j.size <= 0 || have >= j.size)) return;
                    if (status >= 400) throw new IOException("a fonte respondeu com erro " + status);
                    String type = r.headers().firstValue("content-type").orElse("").toLowerCase(Locale.ROOT);
                    if (type.contains("mpegurl") || type.startsWith("text/"))
                        throw new IllegalStateException("Esta fonte só transmite (não entrega o arquivo para baixar). Escolha outra.");
                    if (status == 200) have = 0;   // a fonte não aceita continuar: recomeça
                    long length = r.headers().firstValueAsLong("content-length").orElse(-1);
                    if (length > 0) {
                        j.size = have + length;
                        storage.requireSpace(to, length + j.size);
                    }
                    watchdog = Thread.ofVirtual().start(() -> {
                        try {
                            while (System.currentTimeMillis() - lastData.get() < STALL_MS) Thread.sleep(2000);
                            in.close();   // fonte parada: solta a leitura e tenta de novo
                        } catch (InterruptedException | IOException ignored) { }
                    });
                    try (OutputStream out = have == 0 ? Files.newOutputStream(to)
                            : Files.newOutputStream(to, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
                        byte[] buf = new byte[256 * 1024];
                        for (int n; (n = in.read(buf)) >= 0; ) {
                            if (j.cancelled) throw new Cancelled();
                            out.write(buf, 0, n);
                            have += n;
                            lastData.set(System.currentTimeMillis());
                            j.downloaded = have;
                            if (j.size > 0) j.progress = Math.min(1, (double) have / j.size);
                        }
                    }
                    if (j.size <= 0 || have >= j.size) return;
                }
            } catch (IOException e) {
                if (j.cancelled) throw new Cancelled();
                if (e.getMessage() != null && e.getMessage().startsWith("a fonte")) last = e.getMessage();
                have = Files.exists(to) ? Files.size(to) : 0;   // o que chegou de fato ao disco
            } finally {
                j.body = null;
                if (watchdog != null) watchdog.interrupt();
            }
            failures = have - before > 8L << 20 ? 1 : failures + 1;
            if (failures >= DOWNLOAD_TRIES) throw new IllegalStateException("Não deu para baixar o episódio: " + last + ". Tente outra fonte.");
            Thread.sleep(1500L * failures);
            if (j.cancelled) throw new Cancelled();
        }
    }

    /**
     * Comando que monta o MKV. {@code dubInput} nulo: o vídeo já tem a faixa em português ({@code own}), que só passa para
     * a frente. A primeira faixa de áudio é a principal, e nenhuma legenda abre sozinha por cima da dublagem.
     */
    static List<String> command(String input, MediaInfo main, String dubInput, String filter, int own, Path out) {
        List<String> cmd = new ArrayList<>(List.of("ffmpeg", "-y", "-v", "error", "-nostdin", "-nostats", "-progress", "pipe:1", "-i", input));
        if (dubInput != null) {
            if (dubInput.startsWith("http")) cmd.addAll(List.of("-reconnect", "1", "-reconnect_on_network_error", "1", "-reconnect_delay_max", "10"));
            cmd.addAll(List.of("-i", dubInput, "-filter_complex", filter));
        }
        cmd.addAll(List.of("-map", "0:v:0", "-map", dubInput != null ? "[dub]" : "0:a:" + own));
        for (AudioTrack a : main.audio()) if (dubInput != null || a.index() != own) cmd.addAll(List.of("-map", "0:a:" + a.index()));
        cmd.addAll(List.of("-map", "0:s?"));
        if (main.fonts() > 0) cmd.addAll(List.of("-map", "0:t?"));
        cmd.addAll(List.of("-map_metadata", "0", "-map_chapters", "0", "-c", "copy"));
        for (SubTrack s : main.subtitles()) if ("mov_text".equals(s.codec())) cmd.addAll(List.of("-c:s:" + s.index(), "srt"));
        if (dubInput != null) cmd.addAll(List.of("-c:a:0", "aac", "-b:a:0", "192k", "-ac:a:0", "2"));
        cmd.addAll(List.of("-metadata:s:a:0", "language=por", "-metadata:s:a:0", "title=Português (Brasil)" + (dubInput != null ? " · dublado" : ""),
            "-disposition:a", "-default", "-disposition:a:0", "default", "-disposition:s", "-default"));
        cmd.addAll(List.of("-t", String.format(Locale.ROOT, "%.3f", main.duration()), "-max_muxing_queue_size", "4096", "-f", "matroska", out.toString()));
        return cmd;
    }

    private void mux(Job j, String input, MediaInfo main, Dub dub, int own, Path out) throws IOException, InterruptedException {
        String dubInput = null, filter = null;
        if (dub != null) {
            playback.awaitSource(dub.sid);
            dubInput = playback.localUrl(dub.sid);
            filter = DubSync.filter(DubSync.pieces(dub.plan, dub.r, 0), "[1:a:" + dub.track + "]", 0, dub.r);
        }
        Process p = new ProcessBuilder(command(input, main, dubInput, filter, own, out)).start();
        j.process = p;
        if (j.cancelled) p.destroyForcibly();
        StringBuilder errors = new StringBuilder();
        Thread err = Thread.ofVirtual().start(() -> {
            try (var r = new BufferedReader(new InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) if (errors.length() < 2000) errors.append(line).append('\n');
            } catch (IOException ignored) { }
        });
        AtomicLong lastData = new AtomicLong(System.currentTimeMillis());
        Thread watchdog = Thread.ofVirtual().start(() -> {
            try {
                while (System.currentTimeMillis() - lastData.get() < 5 * STALL_MS) Thread.sleep(2000);
                p.destroyForcibly();
            } catch (InterruptedException ignored) { }
        });
        long position = -1;
        try (var r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (!line.startsWith("out_time_us=")) continue;
                try {
                    long now = Long.parseLong(line.substring(12).trim());
                    if (now > position) { position = now; lastData.set(System.currentTimeMillis()); }
                    j.progress = Math.max(0, Math.min(1, now / 1e6 / main.duration()));
                } catch (NumberFormatException ignored) { }
            }
        } finally {
            if (!p.waitFor(30, TimeUnit.SECONDS)) p.destroyForcibly();
            watchdog.interrupt();
            err.join(2000);
            j.process = null;
        }
        if (j.cancelled) throw new Cancelled();
        if (p.exitValue() != 0) {
            log.warn("ffmpeg ao montar {}: {}", j.title, errors);
            throw new IllegalStateException("Não deu para montar o MKV com esta fonte. Tente outra.");
        }
    }

    /** Confere o MKV antes de entregar: imagem e dublagem até o fim (uma fonte que cai no meio deixaria o resto mudo). */
    private String problem(Path out, MediaInfo main, Dub dub) {
        MediaInfo got = library.probe(out.toString(), "mkv");
        if (got.videoCodec() == null || got.duration() < main.duration() - 15) return "O vídeo ficou incompleto. Tente de novo ou escolha outra fonte.";
        if (got.audio().isEmpty()) return "O áudio em português não entrou no arquivo.";
        if (dub == null) return null;
        double expected = Math.min(main.duration(), (playback.media(dub.sid).duration() - dub.plan.getLast().c()) / dub.r);
        double length = library.trackSeconds(out.toString(), "a:0");
        return length < expected - 20 ? "A fonte dublada parou de responder no meio do episódio. Tente de novo." : null;
    }

    /** Sobras de um trabalho interrompido (o servidor reiniciou): só os temporários criados aqui. */
    @EventListener(ApplicationReadyEvent.class)
    public void cleanLeftovers() {
        Thread.ofVirtual().start(() -> {
            for (StorageLocation l : storage.all()) {
                Path base = Path.of(l.getPath());
                if (!Files.isDirectory(base) || storage.isOffline(base)) continue;
                try (Stream<Path> s = Files.walk(base, 6)) {
                    for (Path p : s.filter(p -> p.getFileName() != null && p.getFileName().toString().startsWith(TEMP)).filter(Files::isRegularFile).toList()) Files.deleteIfExists(p);
                } catch (IOException | java.io.UncheckedIOException ignored) { }
            }
        });
    }

    @PreDestroy
    void stop() {
        jobs.values().forEach(DubExportService::cancel);
        queue.shutdownNow();
    }
}
