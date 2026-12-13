package com.streamhub.subtitle;

import java.util.Map;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Busca e download de legendas em português para um vídeo da biblioteca. */
@RestController
@RequestMapping("/api/library/{id}/subtitles")
public class SubtitleController {
    private final SubtitleService service;

    public SubtitleController(SubtitleService service) { this.service = service; }

    @GetMapping("/search")
    public SubtitleService.SearchResult search(@PathVariable String id, @RequestParam(defaultValue = "false") boolean refresh) {
        return service.search(id, refresh);
    }

    public record ApplyRequest(String key) {}

    @PostMapping
    public SubtitleService.Applied apply(@PathVariable String id, @RequestBody ApplyRequest req) {
        return service.apply(id, req.key());
    }

    /** Apaga as legendas baixadas deste vídeo. */
    @DeleteMapping
    public Map<String, Long> removeAll(@PathVariable String id) {
        return Map.of("deleted", service.removeAll(id));
    }
}
