package com.streamhub.indexer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientResponseException;

import com.streamhub.config.ApiException;
import com.streamhub.config.J;
import com.streamhub.integrations.ProwlarrClient;

/** Gerenciamento de indexadores delegado ao Prowlarr. Não há contorno de autenticação: credenciais vão como campos do Prowlarr. */
@RestController
@RequestMapping("/api/indexers")
public class IndexerController {
    public record EnableRequest(boolean enabled) {}
    public record AddRequest(String definitionName, String name, Map<String, Object> fields) {}
    /** {@code cloudflare}: o site costuma exigir o FlareSolverr. */
    public record Suggestion(String definitionName, String name, String description, boolean cloudflare) {}

    /** Fontes públicas de filmes e séries que também têm anime (a busca de anime consulta Filmes e TV nelas). */
    static final List<Suggestion> SUGGESTIONS = List.of(
        new Suggestion("thepiratebay", "The Pirate Bay", "Filmes e séries; animes ficam em TV e Filmes", false),
        new Suggestion("Knaben", "Knaben", "Agrega vários sites, com categoria de anime", false),
        new Suggestion("yts", "YTS", "Filmes, incluindo os de anime, em arquivos pequenos", false),
        new Suggestion("limetorrents", "LimeTorrents", "Filmes e séries", false),
        new Suggestion("1337x", "1337x", "Filmes, séries e uma seção de anime", true),
        new Suggestion("uindex", "Uindex", "Filmes, séries e anime", true),
        new Suggestion("kickasstorrents-to", "kickasstorrents.to", "Filmes, séries e anime", true),
        new Suggestion("torrentdownload", "TorrentDownload", "Filmes, séries e anime", true),
        new Suggestion("torrentdownloads", "Torrent Downloads", "Filmes, séries e anime", true),
        new Suggestion("extratorrent-st", "ExtraTorrent.st", "Filmes e séries", true),
        new Suggestion("magnetcat", "Magnet Cat", "Filmes e séries", true));

    static final String FLARESOLVERR_TAG = "flaresolverr";

    private final ProwlarrClient prowlarr;
    private final String flareSolverrUrl;

    public IndexerController(ProwlarrClient prowlarr,
                             @Value("${streamhub.integrations.flaresolverr.url:http://flaresolverr:8191}") String flareSolverrUrl) {
        this.prowlarr = prowlarr;
        this.flareSolverrUrl = flareSolverrUrl;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        Set<Long> failing = new HashSet<>();
        try {
            for (Map<String, Object> s : prowlarr.failingStatus()) failing.add(J.lng(s.get("indexerId")));
        } catch (Exception ignored) {
            // status é informativo
        }
        Long flareTag = flareSolverrTagId();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> i : prowlarr.indexers()) {
            Map<String, Object> v = new HashMap<>();
            v.put("id", i.get("id"));
            v.put("name", i.get("name"));
            v.put("enabled", i.get("enable"));
            v.put("protocol", i.get("protocol"));
            v.put("privacy", i.get("privacy"));
            v.put("implementation", i.get("implementationName"));
            v.put("failing", failing.contains(J.lng(i.get("id"))));
            v.put("flareSolverr", flareTag != null && hasTag(i, flareTag));
            out.add(v);
        }
        return out;
    }

    /** Fontes de filmes e séries sugeridas para quem procura anime, marcando as que já estão cadastradas. */
    @GetMapping("/suggestions")
    public List<Map<String, Object>> suggestions() {
        Set<String> added = new HashSet<>();
        for (Map<String, Object> i : prowlarr.indexers()) {
            String d = J.str(i.get("definitionName"));
            if (d != null) added.add(d.toLowerCase());
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Suggestion s : SUGGESTIONS) {
            out.add(Map.of("definitionName", s.definitionName(), "name", s.name(), "description", s.description(),
                "cloudflare", s.cloudflare(), "added", added.contains(s.definitionName().toLowerCase())));
        }
        return out;
    }

    @PutMapping("/{id}/enabled")
    public void enable(@PathVariable long id, @RequestBody EnableRequest req) { prowlarr.setEnabled(id, req.enabled()); }

    /** Se o teste falhar por causa do Cloudflare, liga o FlareSolverr nesse indexador e testa de novo. */
    @PostMapping("/{id}/test")
    public Map<String, Object> test(@PathVariable long id) {
        String err = prowlarr.test(id);
        if (err != null && isCloudflare(err)) {
            try {
                long tag = ensureFlareSolverr();
                Map<String, Object> body = new HashMap<>(prowlarr.indexer(id));
                if (!hasTag(body, tag)) {
                    body.put("tags", withTag(body, tag));
                    prowlarr.updateIndexer(id, body);
                }
                err = prowlarr.test(id);
                if (err == null) return Map.of("ok", true, "message", "Conexão OK (pelo FlareSolverr)");
            } catch (ApiException e) {
                return Map.of("ok", false, "message", e.getMessage());
            } catch (RestClientResponseException e) {
                String m = errorMessage(e);
                return Map.of("ok", false, "message", m != null ? m : "Falha (HTTP " + e.getStatusCode().value() + ")");
            }
        }
        return err == null ? Map.of("ok", true, "message", "Conexão OK") : Map.of("ok", false, "message", readable(err));
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable long id) { prowlarr.delete(id); }

    /** Definições de indexadores disponíveis para adicionar (resumo do schema do Prowlarr). */
    @GetMapping("/schema")
    public List<Map<String, Object>> schema() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> s : prowlarr.schema()) {
            List<Map<String, Object>> fields = new ArrayList<>();
            for (Map<String, Object> f : J.maps(s.get("fields"))) {
                fields.add(Map.of("name", String.valueOf(f.get("name")), "label", String.valueOf(f.getOrDefault("label", f.get("name"))),
                    "type", String.valueOf(f.getOrDefault("type", "textbox")), "privacy", String.valueOf(f.getOrDefault("privacy", "normal"))));
            }
            out.add(Map.of("definitionName", String.valueOf(s.get("definitionName")), "name", String.valueOf(s.get("name")),
                "privacy", String.valueOf(s.get("privacy")), "protocol", String.valueOf(s.get("protocol")), "fields", fields));
        }
        return out;
    }

    /** Se o Prowlarr recusar por causa do Cloudflare, configura o FlareSolverr e tenta de novo com ele. */
    @PostMapping
    public Map<String, Object> add(@RequestBody AddRequest req) {
        Map<String, Object> template = prowlarr.schema().stream()
            .filter(s -> req.definitionName().equalsIgnoreCase(J.str(s.get("definitionName")))).findFirst()
            .map(s -> new HashMap<>(s))
            .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_INDEXER", "Indexador desconhecido"));
        List<Map<String, Object>> fields = new ArrayList<>();
        for (Map<String, Object> f : J.maps(template.get("fields"))) {
            Map<String, Object> copy = new HashMap<>(f);
            if (req.fields() != null && req.fields().containsKey(String.valueOf(f.get("name")))) {
                copy.put("value", req.fields().get(String.valueOf(f.get("name"))));
            }
            fields.add(copy);
        }
        template.put("fields", fields);
        template.put("enable", true);
        template.put("appProfileId", prowlarr.defaultAppProfileId());
        if (req.name() != null && !req.name().isBlank()) template.put("name", req.name());
        try {
            return prowlarr.add(template);
        } catch (RestClientResponseException e) {
            String msg = errorMessage(e);
            if (e.getStatusCode().value() != 400 || msg == null || !isCloudflare(msg)) throw rejected(e);
        }
        template.put("tags", withTag(template, ensureFlareSolverr()));
        try {
            return prowlarr.add(template);
        } catch (RestClientResponseException e) {
            throw rejected(e);
        }
    }

    /** Garante o FlareSolverr cadastrado como proxy no Prowlarr, ligado à tag; devolve o id da tag. */
    long ensureFlareSolverr() {
        long tag = prowlarr.ensureTag(FLARESOLVERR_TAG);
        for (Map<String, Object> p : prowlarr.indexerProxies()) {
            if (!"FlareSolverr".equals(J.str(p.get("implementation")))) continue;
            if (!hasTag(p, tag)) {
                Map<String, Object> body = new HashMap<>(p);
                body.put("tags", withTag(p, tag));
                prowlarr.updateIndexerProxy(J.lng(p.get("id")), body);
            }
            return tag;
        }
        Map<String, Object> proxy = prowlarr.indexerProxySchema().stream()
            .filter(s -> "FlareSolverr".equals(J.str(s.get("implementation")))).findFirst()
            .map(s -> new HashMap<>(s))
            .orElseThrow(() -> new ApiException(HttpStatus.BAD_GATEWAY, "NO_FLARESOLVERR", "Esta versão do Prowlarr não suporta o FlareSolverr."));
        List<Map<String, Object>> fields = new ArrayList<>();
        for (Map<String, Object> f : J.maps(proxy.get("fields"))) {
            Map<String, Object> copy = new HashMap<>(f);
            if ("host".equals(J.str(f.get("name")))) copy.put("value", flareSolverrUrl);
            fields.add(copy);
        }
        proxy.put("fields", fields);
        proxy.put("name", "FlareSolverr");
        proxy.put("tags", List.of(tag));
        try {
            prowlarr.addIndexerProxy(proxy);
        } catch (RestClientResponseException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "FLARESOLVERR_UNAVAILABLE",
                "Este site é protegido pelo Cloudflare e precisa do FlareSolverr, que não respondeu em " + flareSolverrUrl
                    + ". Suba o serviço com: docker compose up -d flaresolverr");
        }
        return tag;
    }

    private Long flareSolverrTagId() {
        try {
            for (Map<String, Object> p : prowlarr.indexerProxies()) {
                if (!"FlareSolverr".equals(J.str(p.get("implementation")))) continue;
                List<Object> tags = J.list(p.get("tags"));
                if (!tags.isEmpty()) return J.lng(tags.get(0));
            }
        } catch (Exception ignored) {
            // só informativo
        }
        return null;
    }

    static boolean isCloudflare(String text) { return text.toLowerCase().contains("cloudflare"); }

    static boolean hasTag(Map<String, Object> item, long tag) {
        return J.list(item.get("tags")).stream().anyMatch(t -> Long.valueOf(tag).equals(J.lng(t)));
    }

    static List<Object> withTag(Map<String, Object> item, long tag) {
        List<Object> tags = new ArrayList<>(J.list(item.get("tags")));
        if (!hasTag(item, tag)) tags.add(tag);
        return tags;
    }

    private static final java.util.regex.Pattern ERROR_MESSAGE = java.util.regex.Pattern.compile("\"errorMessage\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    /** Primeira {@code errorMessage} da resposta de validação do Prowlarr. */
    static String errorMessage(RestClientResponseException e) { return firstErrorMessage(e.getResponseBodyAsString()); }

    static String firstErrorMessage(String body) {
        var m = ERROR_MESSAGE.matcher(body == null ? "" : body);
        return m.find() ? m.group(1).replace("\\u0027", "'").replace("\\u0026", "&") : null;
    }

    private static String readable(String err) {
        String m = firstErrorMessage(err);
        return m != null ? m : err;
    }

    private static RuntimeException rejected(RestClientResponseException e) {
        String msg = errorMessage(e);
        if (e.getStatusCode().value() == 400 && msg != null) {
            return new ApiException(HttpStatus.BAD_REQUEST, "INDEXER_REJECTED", "O Prowlarr recusou o indexador: " + msg);
        }
        return e;
    }
}
