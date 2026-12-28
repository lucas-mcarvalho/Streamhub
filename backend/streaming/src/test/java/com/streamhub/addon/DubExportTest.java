package com.streamhub.addon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.streamhub.library.LibraryService;
import com.streamhub.library.LibraryService.AudioTrack;
import com.streamhub.library.LibraryService.MediaInfo;
import com.streamhub.library.LibraryService.SubTrack;

class DubExportTest {
    private static final MediaInfo MAIN = new MediaInfo(1440.5, "hevc", "yuv420p10le", false,
        List.of(new AudioTrack(0, "eac3", "jpn", null, 6), new AudioTrack(1, "aac", "por", null, 2)),
        List.of(new SubTrack(0, "mov_text", "por", null, true)), List.of(), 0, "4K");

    @Test
    void nomesQueABibliotecaReconhece() {
        assertEquals("Black Clover - S02E12", DubExportService.fileTitle("Black Clover", 2, 12));
        assertEquals("Black Clover/Season 02", DubExportService.folder("Black Clover", 2));
        assertEquals("Corra!", DubExportService.fileTitle("Corra!", null, null));
        assertEquals("ReZERO - 007", DubExportService.fileTitle("Re:ZERO", null, 7));
        assertEquals(new LibraryService.EpisodeRef("ReZERO", null, 7), LibraryService.episodeRef("ReZERO/ReZERO - 007 [1080p] [Dublado].mkv"));
        // nada de sair da pasta escolhida
        assertEquals("etcpasswd", DubExportService.safe("../../etc/passwd"));
        assertEquals("Vídeo", DubExportService.safe("..."));
    }

    @Test
    void dublagemDeOutraFonteViraAFaixaPrincipal() {
        String c = String.join(" ", DubExportService.command("/v", MAIN, "http://d", "F[dub]", -1, Path.of("/out")));
        assertTrue(c.contains("-map 0:v:0 -map [dub] -map 0:a:0 -map 0:a:1 -map 0:s?"), c);
        assertTrue(c.contains("-disposition:a:0 default") && c.contains("-c:a:0 aac") && c.contains("-c:s:0 srt"), c);
        assertTrue(c.contains("-t 1440.500"), c);
        assertFalse(c.contains("0:t?"), c);
    }

    @Test
    void videoQueJaTemPortuguesSoMudaAOrdem() {
        String c = String.join(" ", DubExportService.command("/v", MAIN, null, null, 1, Path.of("/out")));
        assertTrue(c.contains("-map 0:a:1 -map 0:a:0"), c);
        assertFalse(c.contains("filter_complex") || c.contains("-c:a:0 aac"), c);
    }

    @Test
    void fonteQueSoDizSerDubladaNaoViraPortugues() {
        assertTrue(DubExportService.unlabeled(List.of(new AudioTrack(0, "aac", null, null, 2))));
        assertTrue(DubExportService.unlabeled(List.of(new AudioTrack(0, "aac", "und", null, 2))));
        assertFalse(DubExportService.unlabeled(List.of(new AudioTrack(0, "aac", "jpn", null, 2))));
        assertFalse(DubExportService.unlabeled(MAIN.audio()));
        assertFalse(DubExportService.unlabeled(List.of()));
    }
}
