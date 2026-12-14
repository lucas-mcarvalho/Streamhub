package com.streamhub.download;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.streamhub.integrations.QbitClient;

class TorrentPiecesTest {
    private static final String HASH = "abc";

    /** Torrent com 3 arquivos (100 + 5000 + 3000 bytes) em peças de 1024: o ep2 começa no byte 5100 (peça 4). */
    private static QbitClient qbit(int[] states) {
        QbitClient q = mock(QbitClient.class);
        when(q.files(HASH)).thenReturn(List.of(
            Map.of("index", 0, "name", "Show/info.nfo", "size", 100, "progress", 1.0, "priority", 1),
            Map.of("index", 1, "name", "Show/Show - 01.mkv", "size", 5000, "progress", 0.0, "priority", 0),
            Map.of("index", 2, "name", "Show/Show - 02.mkv", "size", 3000, "progress", 0.4, "priority", 7)));
        when(q.properties(HASH)).thenReturn(Map.of("piece_size", 1024));
        when(q.pieceStates(HASH)).thenReturn(states);
        return q;
    }

    @Test
    void contiguousCountsOnlyDownloadedPiecesOfTheFile() {
        TorrentPieces tp = new TorrentPieces(mock(DownloadRepository.class), qbit(new int[] {0, 0, 0, 0, 2, 2, 0, 2}));
        TorrentPieces.Span s = tp.spanOf(HASH, "Show/Show - 02.mkv").orElseThrow();
        assertEquals(5100, s.offset());
        assertEquals(2, s.fileIndex());
        assertFalse(s.done());
        assertEquals(6 * 1024 - 5100, tp.contiguous(s, 0));   // peças 4 e 5 baixadas, a 6 falta
        assertEquals(0, tp.contiguous(s, 2000));               // byte 7100 cai na peça 6
        assertTrue(tp.tailReady(s));
    }

    @Test
    void partialReadStopsAtTheFirstMissingPiece(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("Show/Show - 02.mkv");
        Files.createDirectories(file.getParent());
        byte[] content = new byte[3000];
        Arrays.fill(content, (byte) 7);
        Files.write(file, content);
        Download d = new Download();
        d.setHash(HASH);
        d.setSavePath(dir.toString());
        DownloadRepository repo = mock(DownloadRepository.class);
        when(repo.findByStatusIn(any())).thenReturn(List.of(d));
        TorrentPieces tp = new TorrentPieces(repo, qbit(new int[] {0, 0, 0, 0, 2, 2, 0, 2}));

        assertTrue(tp.incomplete(file));
        var partial = tp.resource(file, true);
        assertEquals(6 * 1024 - 5100, partial.contentLength());   // o tamanho informado acaba onde o arquivo para
        try (InputStream in = partial.getInputStream()) {
            byte[] got = in.readAllBytes();
            assertEquals(6 * 1024 - 5100, got.length);
            assertArrayEquals(Arrays.copyOf(content, got.length), got);
        }
        // pular além do trecho baixado não espera nada: o arquivo já acabou ali
        try (InputStream in = partial.getInputStream()) {
            assertEquals(6 * 1024 - 5100, in.skip(2900));
            assertEquals(0, in.readAllBytes().length);
        }
        assertEquals(3000, tp.resource(file, false).contentLength());   // sem partial: o tamanho real
    }

    @Test
    void fileOutsideAnyDownloadIsReadAsIs(@TempDir Path dir) {
        DownloadRepository repo = mock(DownloadRepository.class);
        when(repo.findByStatusIn(any())).thenReturn(List.of());
        TorrentPieces tp = new TorrentPieces(repo, mock(QbitClient.class));
        assertFalse(tp.incomplete(dir.resolve("x.mkv")));
    }

    @Test
    void lastAccessLooksInsideTheFolderAndForgetClearsIt(@TempDir Path dir) {
        TorrentPieces tp = new TorrentPieces(mock(DownloadRepository.class), mock(QbitClient.class));
        Path folder = dir.resolve("Show");
        assertEquals(0, tp.lastAccess(folder));
        tp.touch(folder.resolve("Show - 01.mkv"));
        tp.touch(dir.resolve("Outro/x.mkv"));
        assertTrue(tp.lastAccess(folder) > 0);
        tp.forget(folder);
        assertEquals(0, tp.lastAccess(folder));
        assertTrue(tp.lastAccess(dir.resolve("Outro")) > 0);
    }

    @Test
    void watchOnlyFilesAreTheTorrentVideosOfWatchOnlyDownloads(@TempDir Path dir) {
        Download d = new Download();
        d.setHash(HASH);
        d.setSavePath(dir.toString());
        d.setWatchOnly(true);
        DownloadRepository repo = mock(DownloadRepository.class);
        when(repo.findByWatchOnlyTrue()).thenReturn(List.of(d));
        TorrentPieces tp = new TorrentPieces(repo, qbit(new int[0]));
        assertTrue(tp.isWatchOnly(dir.resolve("Show/Show - 02.mkv")));
        assertFalse(tp.isWatchOnly(dir.resolve("Show/Show - 03.mkv")));   // arquivo do usuário na mesma pasta
    }

    private static DownloadService.WatchFile f(int index, String name, long size) {
        var ref = com.streamhub.library.LibraryService.episodeRef(name);
        return new DownloadService.WatchFile(index, name, size, ref.season(), ref.episode(), 0);
    }

    @Test
    void autoPickChoosesTheRequestedEpisodeOrTheMainVideo() {
        var pack = List.of(f(0, "Show S01E01.mkv", 500), f(1, "Show S01E02.mkv", 500), f(2, "Show S02E01.mkv", 500));
        assertEquals(1, DownloadService.autoPick(pack, 1, 2));
        assertEquals(2, DownloadService.autoPick(pack, 2, 1));
        assertNull(DownloadService.autoPick(pack, null, 1));   // T1E1 ou T2E1: o usuário escolhe
        assertNull(DownloadService.autoPick(pack, null, null));
        var withSample = List.of(f(3, "Movie.mkv", 4_000_000), f(4, "Sample/sample.mkv", 30_000));
        assertEquals(3, DownloadService.autoPick(withSample, null, null));
    }

    @Test
    void videoFilesSkipsExtrasAndSortsByEpisode() {
        var raw = List.<Map<String, Object>>of(
            Map.of("index", 0, "name", "Show/Show - 10.mkv", "size", 10, "progress", 0.0),
            Map.of("index", 1, "name", "Show/readme.txt", "size", 1, "progress", 0.0),
            Map.of("index", 2, "name", "Show/Show - 02.mkv", "size", 10, "progress", 0.5));
        var v = DownloadService.videoFiles(raw);
        assertEquals(List.of(2, 0), v.stream().map(DownloadService.WatchFile::index).toList());
        assertEquals(2, v.get(0).episode());
    }

    @Test
    void bufferNeededStaysBetween4And16Megabytes() {
        assertEquals(1000, DownloadService.bufferNeeded(1000));
        assertEquals(4L << 20, DownloadService.bufferNeeded(200L << 20));
        assertEquals(10L << 20, DownloadService.bufferNeeded(1000L << 20));
        assertEquals(16L << 20, DownloadService.bufferNeeded(10_000L << 20));
    }

    @Test
    void watchOnlyKeepsJustTheChosenEpisodeEvenOnReusedBatches() {
        List<Map<String,Object>> files = List.of(
            Map.of("index", 0, "priority", 1), Map.of("index", 1, "priority", 6),
            Map.of("index", 2, "priority", 0), Map.of("index", 3, "priority", 6));
        assertEquals(List.of(0, 1), DownloadService.otherFiles(files, 3, true));
        assertEquals(List.of(1), DownloadService.otherFiles(files, 3, false));
    }

    @Test
    void matroskaCanStartWithoutTheTailButMp4StillWaits() {
        assertTrue(TorrentPieces.canStartSequentially(Path.of("episode.MKV")));
        assertFalse(TorrentPieces.canStartSequentially(Path.of("episode.mp4")));
    }
}
