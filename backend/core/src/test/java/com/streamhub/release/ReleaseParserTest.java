package com.streamhub.release;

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
    void portugueseAudioOnlyWhenTheReleaseSaysSo() {
        // dublagem brasileira, do jeito que cada addon escreve
        assertTrue(ReleaseParser.audio("Dune.Part.Two.2024.1080p.WEBRip.Dublado.mkv").contains("Português"));
        assertTrue(ReleaseParser.audio("Torrentio 4k Duna - Parte 2 2024 WEB-DL 2160p DUAL 5.1 ⚙️ BluDV Dual Audio / 🇬🇧 / 🇵🇹").contains("Português"));
        assertTrue(ReleaseParser.audio("Breaking Bad 2008 - 1ª Temporada Completa [1080p] WWW.BLUDV.COM Breaking.Bad.S01E01.1080p.BluRay.DUAL ⚙️ Comando").contains("Português"));
        assertTrue(ReleaseParser.audio("FrostStream 1080p 🎬 A Origem (2010) 🌊 Nower 🌎 Português e Inglês").contains("Português"));
        assertTrue(ReleaseParser.audio("Nika 1080p 🎬 Frieren T01 EP01 (2023) 🔊 Dublado · Áudio: Português 🔗 MP4").contains("Português"));
        // não é áudio em português
        assertTrue(ReleaseParser.audio("Nika 1080p 🎬 Frieren T01 EP01 (2023) 💬 Legendado · embutida (PT-BR) 🔗 MP4").isEmpty());
        assertTrue(ReleaseParser.audio("FrostStream 720p 🎬 Duna: Parte Dois - 2024 🌊 Argon 🧩 Legendado").isEmpty());
        assertTrue(ReleaseParser.audio("Breaking Bad (2008) S01-S05 1080p BluRay REMUX Dual Audio [Hindi+Eng]").stream().noneMatch("Português"::equals));
        assertTrue(ReleaseParser.audio("Dune Part Two 2024 720p BluRay x264 DuaL-TURKO").stream().noneMatch("Português"::equals));
        assertTrue(ReleaseParser.audio("[Yameii] Frieren - Beyond Journey's End - S01E01 [English Dub] [CR WEB-DL 1080p] Dubbed").stream().noneMatch("Português"::equals));
        assertTrue(ReleaseParser.audio("Sousou no Frieren - Beyond Journeys End S1 Ger Dub (1080p) HDR Dubbed").stream().noneMatch("Português"::equals));
        assertTrue(ReleaseParser.audio("Torrentio 1080p [Salieri] Frieren - Beyond Journey's End S1 - BD (1080p) (HDR) [Dual Audio]").isEmpty());
        assertTrue(ReleaseParser.audio("One Piece S01E1097-E1108 1080p CR WEB-DL DDP2.0 H 264 DUAL-VARYG (Dual-Audio Multi-Subs)").isEmpty());
        assertTrue(ReleaseParser.audio("Torrentio 1080p Duna.Parte.dos.2024.1080p-Dual-Lat 👤 6 💾 2.34 GB ⚙️ TorrentGalaxy Dual Audio / 🇲🇽").isEmpty());
        assertTrue(ReleaseParser.audio("Frieren Beyond Journeys End S01 Season 1 1080p CR WEBRip Dual Audio 10bits x265-Rapta").isEmpty());
        assertTrue(ReleaseParser.audio("Inception 3D BluRay 1080p Half SBS DTS TehDiNGO DUAL ASM 👤 3 💾 9.83 GB ⚙️ ThePirateBay Dual Audio").isEmpty());
        assertTrue(ReleaseParser.audio("Movie.2020.1080p.WEB-DL.DUAL ⚙️ ThePirateBay Dual Audio / 🇬🇧 / 🇵🇹").contains("Português"));
        assertTrue(ReleaseParser.audio("Torrentio 1080p [Erai-raws] One Piece - 1089 ~ 1104 [1080p][BATCH][Multiple Subtitle] [ENG][POR-BR] 🇬🇧 / 🇵🇹").isEmpty());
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
