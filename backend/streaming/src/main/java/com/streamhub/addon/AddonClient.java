package com.streamhub.addon;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.StringJoiner;

import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.streamhub.config.ApiException;
import com.streamhub.config.J;

import tools.jackson.databind.json.JsonMapper;

/** Chamadas HTTP aos addons: {@code {base}/{recurso}/{tipo}/{id}[/{extras}].json}. */
@Component
public class AddonClient {
    private final RestClient http;
    private final JsonMapper json = JsonMapper.builder().build();

    public AddonClient() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(6));
        factory.setReadTimeout(Duration.ofSeconds(25));
        this.http = RestClient.builder().requestFactory(factory)
            .defaultHeader("User-Agent", "StreamHub/1.0").defaultHeader("Accept", "application/json").build();
    }

    /**
     * Endereço do manifest normalizado: {@code stremio://} vira {@code https://} e, sem o nome do arquivo,
     * acrescenta {@code /manifest.json}. Só http(s).
     */
    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) throw new ApiException(HttpStatus.BAD_REQUEST, "BAD_URL", "Informe o endereço do addon");
        String u = raw.trim();
        if (u.startsWith("stremio://")) u = "https://" + u.substring("stremio://".length());
        if (!u.matches("(?i)^https?://.+")) u = "https://" + u;
        int q = u.indexOf('?');
        String path = q < 0 ? u : u.substring(0, q);
        if (!path.endsWith("/manifest.json")) path = path.replaceAll("/+$", "") + "/manifest.json";
        u = q < 0 ? path : path + u.substring(q);
        try {
            URI uri = URI.create(u);
            if (uri.getHost() == null) throw new IllegalArgumentException();
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "BAD_URL", "Endereço de addon inválido");
        }
        return u;
    }

    /** Base dos recursos: o endereço do manifest sem o "/manifest.json" (e sem query string). */
    public static String base(String manifestUrl) {
        int q = manifestUrl.indexOf('?');
        String path = q < 0 ? manifestUrl : manifestUrl.substring(0, q);
        return path.replaceAll("/manifest\\.json$", "");
    }

    static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20"); }

    /** Monta a URL do recurso; {@code extra} são pares nome/valor (search, genre, skip…), com valores nulos ignorados. */
    public static String resourceUrl(String manifestUrl, String resource, String type, String id, Map<String, String> extra) {
        StringBuilder sb = new StringBuilder(base(manifestUrl)).append('/').append(resource).append('/').append(enc(type))
            .append('/').append(enc(id));
        if (extra != null && !extra.isEmpty()) {
            StringJoiner j = new StringJoiner("&");
            extra.forEach((k, v) -> { if (v != null && !v.isBlank()) j.add(enc(k) + "=" + enc(v)); });
            if (j.length() > 0) sb.append('/').append(j);
        }
        return sb.append(".json").toString();
    }

    public Map<String, Object> manifest(String manifestUrl) {
        try {
            Map<String, Object> m = read(manifestUrl);
            if ( m.get("id") == null || m.get("name") == null) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "BAD_MANIFEST", "O endereço não devolveu um manifest de addon válido");
            }
            return m;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "ADDON_UNREACHABLE", "Não foi possível abrir o addon: " + shortError(e));
        }
    }

    public Map<String, Object> get(String manifestUrl, String resource, String type, String id, Map<String, String> extra) {
        return read(resourceUrl(manifestUrl, resource, type, id, extra));
    }

    /** Texto (JSON) de um endereço qualquer (serviços auxiliares, como o mapeamento do Kitsu). */
    /** Lê como texto e converte: há addons que respondem JSON com Content-Type text/plain ou text/html. */
    private Map<String, Object> read(String url) {
        String body = http.get().uri(URI.create(url)).retrieve().body(String.class);
        if (body == null || body.isBlank()) return Map.of();
        return J.map(json.readValue(body, Map.class));
    }

    public String getText(String url) {
        String body = http.get().uri(URI.create(url)).header("Accept", "application/vnd.api+json, application/json").retrieve().body(String.class);
        return body == null ? "{}" : body;
    }

    /** Arquivo de um endereço qualquer (legendas), até {@code maxBytes}. */
    public byte[] getBytes(String url, int maxBytes) {
        byte[] body = http.get().uri(URI.create(url)).header("Accept", "*/*").exchange((req, res) -> {
            if (res.getStatusCode().isError()) throw new IllegalStateException("HTTP " + res.getStatusCode().value());
            try (var in = res.getBody()) {
                byte[] b = in.readNBytes(maxBytes + 1);
                if (b.length > maxBytes) throw new IllegalStateException("arquivo grande demais");
                return b;
            }
        });
        return body == null ? new byte[0] : body;
    }

    static String shortError(Throwable e) {
        String m = e.getMessage();
        if (m == null) return e.getClass().getSimpleName();
        m = m.replaceAll("https?://\\S+", "(endereço)");   // não repassa endereços (podem ter chaves)
        return m.length() > 160 ? m.substring(0, 160) + "…" : m;
    }
}
