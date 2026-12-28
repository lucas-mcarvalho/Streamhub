package com.streamhub.addon;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.http.HttpResponse;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.streamhub.library.LibraryService;

/**
 * Player das fontes HTTP dos addons, com os mesmos endereços que o player da biblioteca usa
 * ({@code /play/{id}/info}, {@code /stream/{id}}, {@code /stream/{id}/transcode}…).
 */
@RestController
@RequestMapping("/api/addons")
public class PlaybackController {
    private final PlaybackService playback;
    private final LibraryService library;
    private final DubExportService dubs;

    public PlaybackController(PlaybackService playback, LibraryService library, DubExportService dubs) {
        this.dubs = dubs;
        this.playback = playback;
        this.library = library;
    }

    @PostMapping("/play")
    public Map<String, String> create(@RequestBody PlaybackService.PlayRequest req) { return Map.of("id", playback.create(req)); }

    /** Episódio em MKV já dublado (áudio em português sincronizado), baixado ou a partir de um arquivo da biblioteca. */
    @PostMapping("/dubbed")
    public DubExportService.View exportDubbed(@RequestBody DubExportService.Request req) { return dubs.start(req); }

    @GetMapping("/dubbed")
    public java.util.List<DubExportService.View> dubbed() { return dubs.list(); }

    @DeleteMapping("/dubbed/{id}")
    public void removeDubbed(@PathVariable String id) { dubs.remove(id); }

    @PostMapping("/play/{sid}/check")
    public StreamCheck check(@PathVariable String sid, @RequestParam(defaultValue = "false") boolean force) {
        return playback.check(sid, force);
    }

    @GetMapping("/play/{sid}/info")
    public PlaybackService.PlayInfo info(@PathVariable String sid) { return playback.info(sid); }

    @GetMapping("/play/{sid}/token")
    public Map<String, String> token(@PathVariable String sid) { return Map.of("token", playback.token(sid)); }

    /** Proxy da fonte com suporte a Range (o player e o ffmpeg pedem trechos). */
    @GetMapping("/stream/{sid}")
    public void stream(@PathVariable String sid, @RequestParam String token, HttpServletRequest req, HttpServletResponse res) throws IOException {
        playback.verify(sid, token);
        HttpResponse<InputStream> r;
        try {
            r = playback.open(sid, req.getHeader("Range"));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            res.sendError(503);
            return;
        } catch (IOException e) {
            res.sendError(502, "Fonte indisponível");
            return;
        }
        try (InputStream in = r.body()) {
            int status = r.statusCode();
            if (status >= 400) {
                res.sendError(status >= 500 ? 502 : status);
                return;
            }
            res.setStatus(status);
            PlaybackService.passHeaders(r, playback.session(sid).filename).forEach(res::setHeader);
            res.setHeader("Cache-Control", "no-store");
            OutputStream out = res.getOutputStream();
            byte[] buf = new byte[128 * 1024];
            for (int n; (n = in.read(buf)) >= 0; ) out.write(buf, 0, n);
            out.flush();
        } catch (IOException ignored) {
            // o player fechou a conexão (pulou para outro trecho): normal
        }
    }

    @GetMapping("/stream/{sid}/transcode")
    public ResponseEntity<StreamingResponseBody> transcode(@PathVariable String sid, @RequestParam String token,
                                                           @RequestParam(defaultValue = "0") double start,
                                                           @RequestParam(defaultValue = "0") int audio) {
        playback.verify(sid, token);
        LibraryService.Transcode t = playback.transcode(sid, Math.max(0, start), audio);
        // se o player desistir antes de a resposta começar (pulou de novo), ninguém lê a saída: encerra o ffmpeg
        java.util.concurrent.atomic.AtomicBoolean started = new java.util.concurrent.atomic.AtomicBoolean();
        Thread.ofVirtual().start(() -> {
            try { Thread.sleep(60_000); } catch (InterruptedException e) { return; }
            if (!started.get()) t.process().destroyForcibly();
        });
        StreamingResponseBody body = out -> { started.set(true); library.pipe(t, out); };
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("video/mp4")).body(body);
    }

    @GetMapping(value = "/stream/{sid}/subtitle/{index}", produces = "text/vtt;charset=UTF-8")
    public String subtitle(@PathVariable String sid, @PathVariable int index, @RequestParam String token) {
        playback.verify(sid, token);
        return playback.subtitle(sid, index, false);
    }

    @GetMapping(value = "/stream/{sid}/subtitle/{index}/ass", produces = "text/plain;charset=UTF-8")
    public String subtitleAss(@PathVariable String sid, @PathVariable int index, @RequestParam String token) {
        playback.verify(sid, token);
        return playback.subtitle(sid, index, true);
    }
}
