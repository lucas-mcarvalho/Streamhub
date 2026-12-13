package com.streamhub.addon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class StreamParserTest {
    @Test
    void torrentStreamWithStatsInTitle() {
        var p = StreamParser.parse(1, "Fontes", Map.of(
            "name", "Fontes\n4k HDR",
            "title", "Movie.2023.2160p.WEB-DL.DV.HDR10.HEVC.DUAL-XYZ\n👤 87 💾 14.2 GB ⚙️ Tracker Dual Audio / 🇬🇧 / 🇵🇹",
            "infoHash", "AABBCCDDEEFF00112233445566778899AABBCCDD", "fileIdx", 2,
            "sources", List.of("tracker:udp://tracker.example:1337/announce", "dht:AABB")));
        assertNotNull(p);
        var s = p.stream();
        assertEquals("TORRENT", s.kind());
        assertEquals("4K", s.resolution());
        assertEquals(87, s.seeders());
        assertEquals((long) (14.2 * 1024 * 1024 * 1024), s.sizeBytes());
        assertEquals("Dolby Vision", s.hdr());
        assertEquals("HEVC", s.codec());
        assertEquals(2, s.fileIdx());
        assertTrue(s.magnet().startsWith("magnet:?xt=urn:btih:aabbccddeeff00112233445566778899aabbccdd"));
        assertTrue(s.magnet().contains("&tr=udp%3A%2F%2Ftracker.example%3A1337%2Fannounce"));
        assertTrue(s.audioHints().contains("Português"));
        assertNull(p.target().url());
    }

    @Test
    void httpStreamKeepsUrlAndHeadersPrivate() {
        var p = StreamParser.parse(3, "Debrid", Map.of(
            "name", "[RD+] 1080p", "description", "Show.S01E02.1080p.WEB.H264\n💾 2.3 GB",
            "url", "https://cdn.example/dl/secret-key/file.mkv",
            "behaviorHints", Map.of("filename", "Show.S01E02.mkv", "videoSize", 2469606195L, "notWebReady", true,
                "proxyHeaders", Map.of("request", Map.of("Referer", "https://site.example/")))));
        assertNotNull(p);
        assertEquals("HTTP", p.stream().kind());
        assertEquals("1080p", p.stream().resolution());
        assertEquals(2469606195L, p.stream().sizeBytes());
        assertTrue(p.stream().notWebReady());
        assertEquals("https://cdn.example/dl/secret-key/file.mkv", p.target().url());
        assertEquals("https://site.example/", p.target().headers().get("Referer"));
        assertEquals("Show.S01E02.mkv", p.target().filename());
    }

    @Test
    void ignoresUnplayableAndSmallSizes() {
        assertNull(StreamParser.parse(1, "Y", Map.of("ytId", "abc", "name", "Trailer")));
        assertNull(StreamParser.size("Velocidade 5.1 MB/s"));
        assertEquals(700L * 1024 * 1024, StreamParser.size("Filme 700MB"));
        assertEquals(12, StreamParser.seeders("Seeders: 12"));
    }

    @Test
    void magnetAlwaysCarriesPublicTrackers() {
        String bare = StreamParser.magnet("AABBCCDDEEFF00112233445566778899AABBCCDD", java.util.List.of(), null);
        assertTrue(bare.contains("&tr=http%3A%2F%2Fnyaa.tracker.wf%3A7777%2Fannounce"));
        // o tracker do addon vem antes e não se repete
        String withOwn = StreamParser.magnet("aabbccddeeff00112233445566778899aabbccdd",
            java.util.List.of("tracker:udp://tracker.opentrackr.org:1337/announce", "dht:aabb"), "Ep 1");
        assertTrue(withOwn.indexOf("opentrackr") < withOwn.indexOf("nyaa.tracker"));
        assertTrue(withOwn.indexOf("opentrackr") == withOwn.lastIndexOf("opentrackr"));
    }
}
