package com.streamhub.subtitle;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;

/**
 * Hash de vídeo do OpenSubtitles (tamanho + soma dos primeiros e últimos 64 KB): os addons de legenda o usam para
 * achar a legenda feita exatamente para este arquivo, que já vem sincronizada.
 */
public final class OpenSubtitlesHash {
    private OpenSubtitlesHash() {}

    private static final int CHUNK = 64 * 1024;

    public static String of(Path file) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(file.toFile(), "r")) {
            long size = f.length();
            if (size < CHUNK * 2L) return null;
            long hash = size;
            hash += sum(f, 0);
            hash += sum(f, size - CHUNK);
            return String.format("%016x", hash);
        }
    }

    private static long sum(RandomAccessFile f, long offset) throws IOException {
        byte[] buf = new byte[CHUNK];
        f.seek(offset);
        f.readFully(buf);
        ByteBuffer b = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
        long s = 0;
        while (b.hasRemaining()) s += b.getLong();
        return s;
    }
}
