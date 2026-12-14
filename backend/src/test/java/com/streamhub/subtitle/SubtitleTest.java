package com.streamhub.subtitle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;

import com.streamhub.library.LibraryService.MediaInfo;
import com.streamhub.library.LibraryService.SubTrack;

class SubtitleTest {

    /** Episódio de ~24 min com falas de 1 a 4 s e pausas irregulares, como um anime. */
    static List<Cue> episode(long seed) {
        Random r = new Random(seed);
        List<Cue> out = new ArrayList<>();
        long t = 5_000;
        while (t < 23 * 60_000) {
            long d = 900 + r.nextInt(3200);
            out.add(new Cue(t, t + d, "fala " + out.size()));
            t += d + 150 + (r.nextInt(10) < 2 ? 6_000 + r.nextInt(20_000) : r.nextInt(2_500));
        }
        return out;
    }

    /** A "outra" legenda: mesmas falas, mas com tempos levemente diferentes, algumas juntas e outras faltando. */
    static List<Cue> retimed(List<Cue> ref, long shift, double scale, long seed) {
        Random r = new Random(seed);
        List<Cue> out = new ArrayList<>();
        for (Cue c : ref) {
            if (r.nextInt(10) == 0) continue;
            long jitter = r.nextInt(240) - 120;
            long s = Math.round((c.start() - shift + jitter) / scale), e = Math.round((c.end() - shift + jitter + r.nextInt(300)) / scale);
            out.add(new Cue(s, e, c.text()));
        }
        return out;
    }

    @Test
    void findsTheShift() {
        List<Cue> ref = episode(1);
        List<Cue> cand = retimed(ref, 2_350, 1.0, 2);
        SubtitleSync.Result r = SubtitleSync.align(cand, ref);
        assertTrue(r.confident(), r.toString());
        assertEquals(1.0, r.scale());
        assertTrue(Math.abs(r.shiftMs() - 2_350) <= 120, r.toString());
        assertTrue(r.changed());
        List<Cue> fixed = SubtitleSync.apply(cand, r.shiftMs(), r.scale());
        assertTrue(Math.abs(fixed.get(10).start() - ref.get(10).start()) < 600 || fixed.size() != ref.size());
    }

    @Test
    void findsNegativeShiftAndFrameRate() {
        List<Cue> ref = episode(3);
        double scale = 25 / 23.976;
        List<Cue> cand = retimed(ref, -4_000, scale, 4);
        SubtitleSync.Result r = SubtitleSync.align(cand, ref);
        assertTrue(r.confident(), r.toString());
        assertEquals(scale, r.scale(), 1e-9);
        assertTrue(Math.abs(r.shiftMs() + 4_000) <= 150, r.toString());
    }

    @Test
    void alreadySyncedIsKept() {
        List<Cue> ref = episode(5);
        SubtitleSync.Result r = SubtitleSync.align(retimed(ref, 0, 1.0, 6), ref);
        assertTrue(r.confident());
        assertFalse(r.changed(), r.toString());
    }

    @Test
    void unrelatedSubtitleIsNotTrusted() {
        SubtitleSync.Result r = SubtitleSync.align(episode(7), episode(8));
        assertFalse(r.confident(), r.toString());
        assertFalse(r.changed());
    }

    @Test
    void partialReferenceWhileDownloading() {
        List<Cue> ref = episode(9);
        List<Cue> cand = retimed(ref, 1_200, 1.0, 10);
        List<Cue> firstMinutes = ref.stream().filter(c -> c.end() < 6 * 60_000).toList();
        SubtitleSync.Result r = SubtitleSync.align(cand, firstMinutes);
        assertTrue(r.confident(), r.toString());
        assertTrue(Math.abs(r.shiftMs() - 1_200) <= 120, r.toString());
    }

    @Test
    void parsesSrtAndWritesVtt() {
        String srt = "1\r\n00:00:01,500 --> 00:00:03,000\r\nOlá, <i>mundo</i>\r\nsegunda linha\r\n\r\n2\r\n00:01:02,000 --> 00:01:04,250\r\n{\\an8}Não!\r\n";
        List<Cue> cues = Vtt.parse(srt);
        assertEquals(2, cues.size());
        assertEquals(1_500, cues.get(0).start());
        assertEquals("Olá, <i>mundo</i>\nsegunda linha", cues.get(0).text());
        assertEquals(64_250, cues.get(1).end());
        assertEquals("Não!", SubtitleFiles.cleanText(cues.get(1).text()));
        String vtt = Vtt.write(SubtitleSync.apply(cues, -2_000, 1.0));
        assertTrue(vtt.startsWith("WEBVTT\n\n00:00:00.000 --> 00:00:01.000\n"), vtt);
        assertTrue(vtt.contains("00:01:00.000 --> 00:01:02.250"));
    }

    @Test
    void decodesLegacyBrazilianEncodingAndZip() throws Exception {
        String text = "1\n00:00:01,000 --> 00:00:02,000\nNão, ação e coração\n";
        assertEquals(text, SubtitleFiles.decode(text.getBytes(Charset.forName("windows-1252"))));
        assertEquals(text, SubtitleFiles.decode(text.getBytes(StandardCharsets.UTF_8)));
        byte[] bom = ("﻿" + text).getBytes(StandardCharsets.UTF_8);
        assertEquals(text, SubtitleFiles.decode(bom));
        // UTF-8 convertido de novo como se fosse Windows-1252 (acontece no OpenSubtitles)
        String doubled = new String(text.getBytes(StandardCharsets.UTF_8), Charset.forName("windows-1252"));
        assertTrue(doubled.contains("NÃ£o"), doubled);
        assertEquals(text, SubtitleFiles.decode(doubled.getBytes(StandardCharsets.UTF_8)));
        assertEquals("e, também, onde conversei", SubtitleFiles.fixMojibake("e, tambÃ©m, onde conversei"));
        assertEquals("Ação — “certo”", SubtitleFiles.fixMojibake("Ação — “certo”"), "texto correto não muda");

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("leia-me.txt"));
            zip.write("propaganda".getBytes());
            zip.putNextEntry(new ZipEntry("Show.S01E01.pt-BR.srt"));
            zip.write(text.getBytes(StandardCharsets.UTF_8));
        }
        assertEquals(text, SubtitleFiles.decode(SubtitleFiles.unpack(bytes.toByteArray())));
        assertEquals(SubtitleFiles.Format.ASS, SubtitleFiles.format("[Script Info]\nTitle: x\n[Events]\nDialogue: 0,..."));
        assertEquals(SubtitleFiles.Format.VTT, SubtitleFiles.format("﻿WEBVTT\n\n".substring(1)));
        assertEquals(SubtitleFiles.Format.SRT, SubtitleFiles.format(text));
    }

    @Test
    void recognizesPortugueseVariants() {
        for (String l : List.of("pob", "pt-BR", "pt_br", "ptbr", "Portuguese (Brazil)", "Brazilian Portuguese", "pb", "por-br")) {
            assertEquals("pt-BR", SubtitleService.portuguese(l), l);
        }
        for (String l : List.of("por", "pt", "Portuguese", "pt-PT")) assertEquals("pt-PT", SubtitleService.portuguese(l), l);
        for (String l : List.of("eng", "spa", "en")) assertNull(SubtitleService.portuguese(l), l);
        assertNull(SubtitleService.portuguese(null));
    }

    @Test
    void picksEnglishDialogueAsReference() {
        var info = new MediaInfo(1400, "h264", "yuv420p", true, List.of(), List.of(
            new SubTrack(0, "ass", "eng", "Signs & Songs", true),
            new SubTrack(1, "hdmv_pgs_subtitle", "eng", null, false),
            new SubTrack(2, "ass", "spa", null, true),
            new SubTrack(3, "ass", "eng", "English", true),
            new SubTrack(4, "ass", "por", "Brazil", true)), List.of(), 0, "1080p");
        var refs = SubtitleService.references(info);
        assertEquals(List.of(3, 2), refs.stream().map(SubTrack::index).toList());
    }

    @Test
    void ranksSubtitlesMadeForTheSameRelease() {
        String video = "Game.of.Thrones.S01E01.720p.HDTV.x264-EbP.mkv";
        assertTrue(SubtitleService.similarity(video, "Game.of.Thrones.S01E01.720p.HDTV.DD5.1.x264-EbP.HI.srt") >= 5);
        assertTrue(SubtitleService.similarity(video, "Game.of.Thrones.S01E01.1080p.BluRay.x264-ROVERS") <= 1);
        assertEquals(0, SubtitleService.similarity(video, null));
        assertTrue(SubtitleService.sameGroup(video, "Game.of.Thrones.S01E01.720p.HDTV.DD5.1.x264-EbP.HI.srt"));
        assertFalse(SubtitleService.sameGroup(video, "Game.of.Thrones.S01E01.720p.HDTV.x264-CTU.srt"));
        assertFalse(SubtitleService.sameGroup("Game.of.Thrones.S01E01.720p.HDTV.x264.mkv", "Game.of.Thrones.S01E01.720p.HDTV.x264-CTU.srt"));
        assertTrue(SubtitleService.similarity("Game.of.Thrones.S01E01.720p.HDTV.x264.mkv", "Game.of.Thrones.S01E01.720p.HDTV.x264-CTU.srt")
            > SubtitleService.similarity("Game.of.Thrones.S01E01.720p.HDTV.x264.mkv", "game.of.thrones.s01e01.bdrip.xvid-reward.srt"));
        assertTrue(SubtitleService.similarity("[SubsPlease] Dandadan - 13 (1080p) [A1B2C3D4].mkv", "[SubsPlease] Dandadan - 13 (1080p).ass") >= 4);
    }
}
