package com.streamhub.addon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class ManifestTest {
    private static final Map<String, Object> TORRENT_LIKE = Map.of(
        "id", "x.streams", "name", "Fontes", "types", List.of("movie", "series"),
        "resources", List.of("stream"), "idPrefixes", List.of("tt", "kitsu"), "catalogs", List.of());

    @Test
    void supportsByManifestPrefixes() {
        Manifest m = Manifest.parse(TORRENT_LIKE);
        assertTrue(m.supports("stream", "movie", "tt0111161"));
        assertTrue(m.supports("stream", "series", "kitsu:12:5"));
        assertFalse(m.supports("stream", "series", "tmdb:1399:1:1"));
        assertFalse(m.supports("stream", "channel", "tt0111161"));
        assertFalse(m.supports("meta", "movie", "tt0111161"));
    }

    @Test
    void resourceObjectOverridesTypesAndPrefixes() {
        Manifest m = Manifest.parse(Map.of("id", "a", "name", "A", "types", List.of("movie"),
            "resources", List.of(Map.of("name", "stream", "types", List.of("series", "anime"), "idPrefixes", List.of("tmdb:")))));
        assertTrue(m.supports("stream", "series", "tmdb:1399:1:2"));
        assertFalse(m.supports("stream", "movie", "tmdb:603"));
        assertFalse(m.supports("stream", "series", "tt0944947:1:2"));
    }

    @Test
    void pickPrefersFirstAcceptedIdAndFallsBackToAnimeType() {
        Manifest kitsuOnly = Manifest.parse(Map.of("id", "k", "name", "K", "types", List.of("anime"),
            "resources", List.of("stream"), "idPrefixes", List.of("kitsu:")));
        var picked = AddonService.pick(kitsuOnly, "stream", "series", List.of("kitsu:12:5", "anilist:21:5"));
        assertEquals(Map.entry("anime", "kitsu:12:5"), picked);
        Manifest any = Manifest.parse(TORRENT_LIKE);
        assertEquals(Map.entry("series", "tt0944947:1:2"), AddonService.pick(any, "stream", "series", List.of("tt0944947:1:2", "tmdb:1399:1:2")));
    }

    @Test
    void catalogsWithLegacyExtras() {
        Manifest m = Manifest.parse(Map.of("id", "c", "name", "C", "resources", List.of("catalog"), "types", List.of("movie"),
            "catalogs", List.of(
                Map.of("type", "movie", "id", "top", "name", "Populares", "genres", List.of("Action"), "extraSupported", List.of("search", "genre")),
                Map.of("type", "movie", "id", "busca", "extra", List.of(Map.of("name", "search", "isRequired", true))))));
        assertTrue(m.catalogs().get(0).searchable());
        assertTrue(m.catalogs().get(0).browsable());
        assertEquals(List.of("Action"), m.catalogs().get(0).genres());
        assertFalse(m.catalogs().get(1).browsable());
        assertEquals("busca", m.catalogs().get(1).name());
    }

    @Test
    void normalizesManifestUrls() {
        assertEquals("https://v3-cinemeta.strem.io/manifest.json", AddonClient.normalize("stremio://v3-cinemeta.strem.io/manifest.json"));
        assertEquals("https://addon.example/abc/manifest.json", AddonClient.normalize("addon.example/abc/"));
        assertEquals("https://a.example/cfg/stream/series/tt1%3A1%3A2.json",
            AddonClient.resourceUrl("https://a.example/cfg/manifest.json", "stream", "series", "tt1:1:2", null));
        assertEquals("https://a.example/catalog/movie/top/genre=Sci-Fi&skip=100.json",
            AddonClient.resourceUrl("https://a.example/manifest.json", "catalog", "movie", "top",
                new java.util.LinkedHashMap<>(Map.of("genre", "Sci-Fi")) {{ put("skip", "100"); }}));
    }
}
