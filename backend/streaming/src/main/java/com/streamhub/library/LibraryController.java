package com.streamhub.library;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.streamhub.storage.PartialFiles;
import com.streamhub.library.JellyfinClient;
import com.streamhub.subtitle.SubtitleService;

@RestController
@RequestMapping("/api/library")
public class LibraryController {
    private final LibraryService service;
    private final JellyfinClient jellyfin;
    private final VideoAccel accel;
    private final AniSkipService aniskip;
    private final PartialFiles pieces;
    private final SubtitleService subtitles;

    public LibraryController(LibraryService service, JellyfinClient jellyfin, VideoAccel accel, AniSkipService aniskip,
                             ObjectProvider<PartialFiles> pieces, SubtitleService subtitles) {
        this.subtitles = subtitles;
        this.service = service;
        this.jellyfin = jellyfin;
        this.accel = accel;
        this.aniskip = aniskip;
        this.pieces = pieces.getIfAvailable(() -> PartialFiles.NONE);
    }

    @GetMapping
    public List<LibraryFile> list(@RequestParam(required = false) String kind,
                                  @RequestParam(defaultValue = "false") boolean watching) {
        return service.list(kind, watching);
    }

    @GetMapping("/{id}/token")
    public Map<String, String> token(@PathVariable String id) { return Map.of("token", service.issueToken(id)); }

    @GetMapping("/{id}/tracks")
    public List<LibraryService.Track> tracks(@PathVariable String id) { return service.tracks(id); }

    /**
     * Streaming com suporte a Range (o Spring trata o cabeçalho Range para Resource). Se o vídeo ainda está baixando,
     * cada trecho espera as peças do torrent chegarem; {@code partial} para no primeiro trecho que falta.
     */
    @GetMapping("/stream/{id}")
    public ResponseEntity<Resource> stream(@PathVariable String id, @RequestParam String token,
                                           @RequestParam(defaultValue = "false") boolean partial) {
        service.verifyToken(id, token);
        Path p = service.resolve(id);
        String name = p.getFileName().toString().toLowerCase();
        MediaType type = name.endsWith(".mp4") || name.endsWith(".m4v") ? MediaType.parseMediaType("video/mp4")
            : name.endsWith(".webm") ? MediaType.parseMediaType("video/webm")
            : name.endsWith(".mkv") ? MediaType.parseMediaType("video/x-matroska") : MediaType.APPLICATION_OCTET_STREAM;
        return ResponseEntity.ok().contentType(type).body(pieces.resource(p, partial));
    }

    /**
     * Download do vídeo, quando ele está sendo assistido enquanto baixa: tamanho e quanto já chegou em sequência.
     * {@code watchOnly}: é só para assistir e será apagado depois que o player fechar (o player chama isto
     * periodicamente, o que também conta como "em uso").
     */
    public record DownloadState(boolean downloading, long size, long buffered, boolean watchOnly) {}

    @GetMapping("/{id}/download")
    public DownloadState download(@PathVariable String id) {
        Path p = service.resolve(id);
        boolean watchOnly = pieces.isWatchOnly(p);
        return pieces.progress(p)
            .map(s -> new DownloadState(true, s.size(), s.available(), watchOnly))
            .orElseGet(() -> new DownloadState(false, p.toFile().length(), p.toFile().length(), watchOnly));
    }

    /** Quadro do vídeo na posição `t` (segundos): usado em "Continuar assistindo". */
    @GetMapping("/{id}/thumb")
    public ResponseEntity<byte[]> thumb(@PathVariable String id, @RequestParam(defaultValue = "0") double t,
                                        @RequestParam(defaultValue = "480") int w) {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).header("Cache-Control", "private, max-age=3600")
            .body(service.thumbnail(id, t, w));
    }

    /** Grade de miniaturas para a prévia da barra de tempo; o layout vai no cabeçalho X-Storyboard. */
    @GetMapping("/{id}/storyboard")
    public ResponseEntity<Resource> storyboard(@PathVariable String id) {
        LibraryService.Storyboard sb = service.storyboard(id);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).header("Cache-Control", "private, max-age=86400")
            .header("X-Storyboard", "interval=" + sb.interval() + ";cols=" + sb.cols() + ";count=" + sb.count()
                + ";w=" + sb.tileW() + ";h=" + sb.tileH())
            .body(new FileSystemResource(sb.image()));
    }

    @GetMapping("/{id}/info")
    public LibraryService.MediaInfo info(@PathVariable String id) { return subtitles.withDownloaded(id, service.info(id)); }

    /** Abertura/encerramento do AniSkip, para animes sem capítulos no arquivo (pedido à parte para não atrasar o player). */
    @GetMapping("/{id}/aniskip")
    public List<LibraryService.SkipSegment> aniskip(@PathVariable String id) {
        var d = service.describe(id);
        if (!"ANIME".equalsIgnoreCase(d.getKey()) && !"GENERAL".equalsIgnoreCase(d.getKey())) return List.of();
        LibraryService.EpisodeRef ref = d.getValue();
        return aniskip.lookup(ref.group(), ref.season(), ref.episode(), service.info(id).duration());
    }

    /** Reprodução com conversão: o navegador recebe MP4 fragmentado a partir de `start` segundos. */
    @GetMapping("/stream/{id}/transcode")
    public ResponseEntity<StreamingResponseBody> transcode(@PathVariable String id, @RequestParam String token,
                                                           @RequestParam(defaultValue = "0") double start,
                                                           @RequestParam(defaultValue = "0") int audio) {
        service.verifyToken(id, token);
        LibraryService.Transcode t = service.startTranscode(id, Math.max(0, start), audio);
        StreamingResponseBody body = out -> service.pipe(t, out);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("video/mp4")).body(body);
    }

    /** Como o servidor converte vídeo (GPU ou processador) e o modo escolhido. */
    @GetMapping("/accel")
    public VideoAccel.Status accel() { return accel.status(); }

    public record AccelRequest(String mode, Boolean redetect) {}

    @PutMapping("/accel")
    public VideoAccel.Status setAccel(@RequestBody AccelRequest req) {
        if (req.mode() != null) accel.setMode(req.mode());
        if (Boolean.TRUE.equals(req.redetect())) accel.redetect();
        return accel.status();
    }

    @GetMapping(value = "/stream/{id}/subtitle/{index}", produces = "text/vtt;charset=UTF-8")
    public String subtitle(@PathVariable String id, @PathVariable int index, @RequestParam String token) {
        service.verifyToken(id, token);
        int embedded = service.info(id).subtitles().size();
        if (index >= embedded) return subtitles.vtt(id, index - embedded);   // legenda baixada pelos addons
        return service.subtitleVtt(id, index);
    }

    @GetMapping(value = "/stream/{id}/subtitle/{index}/ass", produces = "text/plain;charset=UTF-8")
    public String subtitleAss(@PathVariable String id, @PathVariable int index, @RequestParam String token) {
        service.verifyToken(id, token);
        return service.subtitleAss(id, index);
    }

    @GetMapping("/stream/{id}/font/{n}")
    public ResponseEntity<Resource> font(@PathVariable String id, @PathVariable int n, @RequestParam String token) {
        service.verifyToken(id, token);
        return ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .header("Cache-Control", "private, max-age=86400")
            .body(new FileSystemResource(service.font(id, n)));
    }

    public record DeleteRequest(List<String> ids) {}

    @PostMapping("/delete")
    public Map<String, Integer> delete(@org.springframework.web.bind.annotation.RequestBody DeleteRequest req) {
        return Map.of("deleted", service.delete(req.ids() == null ? List.of() : req.ids()));
    }

    @PostMapping("/refresh")
    public void refresh() { jellyfin.refreshLibrary(); }

    @GetMapping("/resume")
    public List<JellyfinClient.ResumeItem> resume() { return jellyfin.resume(); }
}
