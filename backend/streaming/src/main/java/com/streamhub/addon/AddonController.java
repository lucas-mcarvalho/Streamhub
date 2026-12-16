package com.streamhub.addon;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Gerência dos addons, catálogos, metadados e fontes. */
@RestController
@RequestMapping("/api/addons")
public class AddonController {
    private final AddonService service;
    private final PlaybackService playback;

    public AddonController(AddonService service, PlaybackService playback) {
        this.service = service;
        this.playback = playback;
    }

    public record InstallRequest(String url) {}

    public record UpdateRequest(Boolean enabled) {}

    public record MoveRequest(int dir) {}

    @GetMapping
    public List<AddonService.AddonView> list() { return service.list(); }

    @PostMapping
    public AddonService.AddonView install(@RequestBody InstallRequest req) { return service.install(req.url()); }

    @DeleteMapping("/{id}")
    public void remove(@PathVariable long id) { service.remove(id); }

    @PatchMapping("/{id}")
    public AddonService.AddonView update(@PathVariable long id, @RequestBody UpdateRequest req) {
        return service.setEnabled(id, !Boolean.FALSE.equals(req.enabled()));
    }

    @PostMapping("/{id}/move")
    public List<AddonService.AddonView> move(@PathVariable long id, @RequestBody MoveRequest req) { return service.move(id, req.dir()); }

    @PostMapping("/{id}/refresh")
    public AddonService.AddonView refresh(@PathVariable long id) { return service.refresh(id); }

    @GetMapping("/{id}/configure")
    public Map<String, String> configure(@PathVariable long id) { return Map.of("url", service.configureUrl(id)); }

    /** Lista para o app StreamHub TV importar (endereços completos; exige login como o resto da API). */
    @GetMapping("/export")
    public List<AddonService.AddonExport> export() { return service.export(); }

    @GetMapping("/store")
    public List<AddonService.StoreSection> store() { return service.store(); }

    @GetMapping("/catalogs")
    public List<AddonService.CatalogRef> catalogs() { return service.catalogs(); }

    @GetMapping("/catalog")
    public List<AddonService.MetaPreview> catalog(@RequestParam long addon, @RequestParam String type, @RequestParam String id,
                                                  @RequestParam(required = false) String genre,
                                                  @RequestParam(required = false) String search,
                                                  @RequestParam(required = false) Integer skip) {
        return service.catalog(addon, type, id, genre, search, skip);
    }

    @GetMapping("/search")
    public List<AddonService.SearchSection> search(@RequestParam String q) { return service.search(q); }

    @GetMapping("/meta")
    public AddonService.Meta meta(@RequestParam String type, @RequestParam String id) { return service.meta(type, id); }

    /** Fontes para um vídeo do Stremio ({@code id}: "tt0111161", "tt0944947:1:2", "kitsu:12:5"…). */
    @GetMapping("/streams")
    public AddonService.StreamsResult streams(@RequestParam String type, @RequestParam String id,
                                              @RequestParam(required = false) Long addon) {
        return service.streams(type, List.of(id), addon);
    }

    /** Fontes para um título do catálogo do StreamHub (TMDB/AniList), convertendo o id para o que os addons aceitam. */
    @GetMapping("/streams/for")
    public AddonService.StreamsResult streamsFor(@RequestParam String source, @RequestParam String type, @RequestParam String id,
                                                 @RequestParam(required = false) Integer season,
                                                 @RequestParam(required = false) Integer episode,
                                                 @RequestParam(required = false) Long addon) {
        AddonService.VideoRef ref = service.resolve(source, type, id, season, episode);
        return service.streams(ref.type(), ref.ids(), addon);
    }

    /** Onde uma entrada de anime do AniList começa na série inteira (a página abre na temporada certa). */
    @GetMapping("/anime-start")
    public Map<String, Integer> animeStart(@RequestParam String anilist) {
        return service.animeStart(anilist).map(s -> Map.of("season", s[0], "episode", s[1])).orElse(Map.of());
    }

    /** Verificação de uma fonte de torrent (pelo que o addon informa). */
    @PostMapping("/streams/{key}/check")
    public StreamCheck checkTorrent(@PathVariable String key, @RequestParam(required = false) Integer runtime) {
        return playback.checkTorrent(key, runtime);
    }
}
