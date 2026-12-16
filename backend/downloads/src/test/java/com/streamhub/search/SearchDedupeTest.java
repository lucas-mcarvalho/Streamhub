package com.streamhub.search;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;

import org.junit.jupiter.api.Test;

class SearchDedupeTest {
    @Test
    void mesmoTorrentEmBuscasDiferentesEhUmSo() {
        String a = SearchController.dedupeKey(Map.of("magnetUrl", "magnet:?xt=urn:btih:ABCDEF0123456789ABCDEF0123456789ABCDEF01&dn=x"), "Dune.Part.Two.2024");
        String b = SearchController.dedupeKey(Map.of("infoHash", "abcdef0123456789abcdef0123456789abcdef01"), "Duna Parte Dois 2024");
        assertEquals(a, b);
    }
}
