package com.streamhub.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ReleaseParserTest {
    @Test
    void parsesResolutionSourceCodec() {
        String t = "Movie.2023.2160p.BluRay.REMUX.HEVC.DUAL";
        assertEquals("4K", ReleaseParser.resolution(t));
        assertEquals("REMUX", ReleaseParser.source(t));
        assertEquals("HEVC", ReleaseParser.codec(t));
        assertTrue(ReleaseParser.audio(t).contains("Português"));
    }

    @Test
    void unknownResolution() {
        assertEquals("?", ReleaseParser.resolution("Some Title"));
    }

    @Test
    void detectsPortugueseSubtitles() {
        assertTrue(ReleaseParser.subs("Anime.S01.1080p.Legendado").contains(ReleaseParser.SUB_PT_BR));
        assertTrue(ReleaseParser.subs("Anime.S01.1080p.PT-BR.Sub").contains(ReleaseParser.SUB_PT_BR));
        assertTrue(ReleaseParser.subs("Anime.S01.1080p.MULTI-SUBS").contains(ReleaseParser.SUB_MULTI));
        assertTrue(ReleaseParser.audio("Anime.S01.PT-BR.Sub").isEmpty());
        assertTrue(ReleaseParser.audio("Movie.2020.DUAL").contains("Português"));
    }

    @Test
    void detectsMultiSubReleasesFromAnimeGroups() {
        String erai = "[Erai-raws] Sousou no Frieren - 05 [1080p CR WEB-DL AVC AAC][MultiSub][ENG][POR-BR][SPA-LA][SPA][ARA][FRE][GER][ITA][RUS]";
        assertTrue(ReleaseParser.subs(erai).contains(ReleaseParser.SUB_PT_BR));
        assertTrue(ReleaseParser.audio(erai).isEmpty(), "as siglas são das legendas, não do áudio");
        String eraiOld = "[Erai-raws] Kaiju 8-gou - 03 [1080p][Multiple Subtitle] [ENG][POR-BR][SPA-LA]";
        assertTrue(ReleaseParser.subs(eraiOld).contains(ReleaseParser.SUB_PT_BR));
        assertTrue(ReleaseParser.subs("[ToonsHub] Dandadan S02E01 1080p CR WEB-DL AAC2.0 H.264 (Multi-Subs)").contains(ReleaseParser.SUB_MULTI));
        assertTrue(ReleaseParser.subs("Dandadan S02E01 1080p CR WEB-DL DUAL AAC2.0 H 264 MSubs-VARYG").contains(ReleaseParser.SUB_MULTI));
        assertTrue(ReleaseParser.subs("[SubsPlease] Dandadan - 13 (1080p) [ABCD1234].mkv").isEmpty());
        assertTrue(ReleaseParser.audio("[Erai-raws] Show - 01 [Multiple Subtitle]").stream().noneMatch("Multi"::equals));
    }

    @Test
    void parsesSeasons() {
        assertEquals(1, ReleaseParser.season("Black.Clover.S01.1080p").season());
        assertEquals(3, ReleaseParser.season("Show.S03E12.720p").season());
        assertEquals(12, ReleaseParser.season("Show.S03E12.720p").episode());
        assertEquals(4, ReleaseParser.season("Show.S01-S04.Complete").seasonEnd());
        assertEquals(2, ReleaseParser.season("Black Clover 2nd Season 1080p").season());
        assertEquals(1, ReleaseParser.season("Anime Temporada 1 Dual").season());
        assertEquals(null, ReleaseParser.season("[Group] Black Clover - 001-051 [1080p]").season());
    }
}
