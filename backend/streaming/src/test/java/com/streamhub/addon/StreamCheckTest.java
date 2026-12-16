package com.streamhub.addon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class StreamCheckTest {
    @Test
    void fastSteadySourceIsStable() {
        var v = StreamCheck.verdict(60.0, 12.0, 400, 0, 0.2, true, true);
        assertEquals("ESTAVEL", v.level());
        assertTrue(v.issues().isEmpty());
    }

    @Test
    void slowerThanBitrateIsUnstable() {
        var v = StreamCheck.verdict(8.0, 12.0, 400, 0, 0.1, true, true);
        assertEquals("INSTAVEL", v.level());
        assertTrue(v.issues().get(0).contains("8,0 Mb/s"));
    }

    @Test
    void marginalSpeedOrNoSeekNeedsAttention() {
        assertEquals("ATENCAO", StreamCheck.verdict(15.0, 12.0, 400, 0, 0.1, true, true).level());
        assertEquals("ATENCAO", StreamCheck.verdict(80.0, 12.0, 400, 0, 0.1, false, null).level());
        assertEquals("ATENCAO", StreamCheck.verdict(80.0, 12.0, 6500, 0, 0.1, true, true).level());
        assertEquals("INSTAVEL", StreamCheck.verdict(80.0, 12.0, 400, 3, 0.1, true, true).level());
    }

    @Test
    void torrentBySeeders() {
        assertEquals("INSTAVEL", StreamCheck.torrentVerdict(0).level());
        assertEquals("INSTAVEL", StreamCheck.torrentVerdict(3).level());
        assertEquals("ATENCAO", StreamCheck.torrentVerdict(10).level());
        assertEquals("ESTAVEL", StreamCheck.torrentVerdict(150).level());
        assertEquals("ATENCAO", StreamCheck.torrentVerdict(null).level());
    }

    @Test
    void qualityTierConsidersCodecEfficiency() {
        assertEquals("BAIXA", StreamCheck.tier("1080p", 2.0, "h264")[0]);
        assertEquals("BOA", StreamCheck.tier("1080p", 5.0, "hevc")[0]);
        assertEquals("ALTA", StreamCheck.tier("4K", 40.0, "hevc")[0]);
        assertEquals("BOA", StreamCheck.tier("1080p", null, null)[0]);
    }

    @Test
    void variationIgnoresWarmup() {
        assertEquals(0.0, PlaybackService.variation(List.of(1L, 100L, 100L, 100L, 100L, 100L, 5L)), 1e-9);
        assertTrue(PlaybackService.variation(List.of(1L, 1L, 100L, 0L, 100L, 0L, 1L)) > 0.8);
        assertEquals("mkv", PlaybackService.ext("Show.S01E02.mkv", null));
        assertEquals("mp4", PlaybackService.ext(null, "https://cdn.example/a/b/video.mp4?token=1"));
    }

    @Test
    void estimatesBitrateFromSizeAndRuntime() {
        // 1,5 GB em 24 min = 8,4 Mb/s
        assertEquals(8.4, StreamCheck.estimatedMbps(1_512_000_000L, 24), 0.01);
        assertEquals(null, StreamCheck.estimatedMbps(null, 24));
        assertEquals(null, StreamCheck.estimatedMbps(1_000_000_000L, null));
        // pacote inteiro informado como tamanho do episódio: impossível para um vídeo só
        assertEquals(null, StreamCheck.estimatedMbps(40_000_000_000L, 24));
    }

    @Test
    void claimMatchesSizeAndFilename() {
        assertTrue(StreamCheck.claimCheck("1080p", "1080p", 4.0, "H.264").issues().isEmpty());
        // HEVC compacto de anime (300 MB em 24 min) ainda é 1080p plausível
        assertTrue(StreamCheck.claimCheck("1080p", "?", StreamCheck.estimatedMbps(300_000_000L, 24), "HEVC").issues().isEmpty());
        assertEquals("ATENCAO", StreamCheck.claimCheck("4K", null, 1.5, "H.264").level());
        assertEquals("ATENCAO", StreamCheck.claimCheck("1080p", null, StreamCheck.estimatedMbps(90_000_000L, 24), "H.264").level());
        var mismatch = StreamCheck.claimCheck("4K", "1080p", null, null);
        assertEquals("ATENCAO", mismatch.level());
        assertTrue(mismatch.issues().get(0).contains("nome do arquivo diz 1080p"));
    }
}
