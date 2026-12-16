package com.streamhub.download;


import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.channels.Channels;
import java.nio.channels.ReadableByteChannel;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.core.io.FileSystemResource;
import org.springframework.stereotype.Component;

import com.streamhub.config.J;
import com.streamhub.storage.PartialFiles;

/**
 * Leitura de vídeos que ainda estão baixando. O qBittorrent já cria o arquivo com o tamanho final, mas os trechos que
 * não chegaram são zeros: quem lê (o navegador ou o ffmpeg) espera aqui até as peças daquele trecho estarem baixadas.
 */
@Component
public class TorrentPieces implements PartialFiles {
    private static final Set<String> UNFINISHED = Set.of("QUEUED", "DOWNLOADING", "PAUSED", "SELECTING");
    /** Quanto uma leitura espera o download chegar ao trecho pedido antes de desistir. */
    private static final long WAIT_MS = 10 * 60_000L;
    private static final long SPAN_TTL_MS = 3000, STATES_TTL_MS = 700;

    /** Lugar do arquivo dentro do torrent: começa em {@code offset} bytes, com peças de {@code pieceSize}. */
    public record Span(String hash, int fileIndex, long offset, long size, long pieceSize, boolean done) {
        int piece(long filePos) { return (int) ((offset + filePos) / pieceSize); }
    }

    private record Cached<T>(T value, long at) {}

    private final DownloadRepository repo;
    private final QbitClient qbit;
    private final Map<Path, Cached<Optional<Span>>> spans = new ConcurrentHashMap<>();
    private final Map<String, Cached<int[]>> states = new ConcurrentHashMap<>();
    private final Map<String, Long> pieceSizes = new ConcurrentHashMap<>();
    /** Último uso de cada arquivo/pasta pelo player (para apagar o que era só para assistir). */
    private final Map<Path, Long> access = new ConcurrentHashMap<>();
    private volatile Cached<Set<Path>> watchOnly;

    public TorrentPieces(DownloadRepository repo, QbitClient qbit) {
        this.repo = repo;
        this.qbit = qbit;
    }

    /** O arquivo pertence a um download não concluído? Vazio = arquivo comum (ou já completo). */
    public Optional<Span> locate(Path p) {
        Path abs = p.toAbsolutePath().normalize();
        Cached<Optional<Span>> c = spans.get(abs);
        if (c != null && System.currentTimeMillis() - c.at() < SPAN_TTL_MS) return c.value();
        Optional<Span> found = Optional.empty();
        try {
            for (Download d : repo.findByStatusIn(UNFINISHED)) {
                if (d.getHash() == null || d.getSavePath() == null) continue;
                Path save = Path.of(d.getSavePath()).toAbsolutePath().normalize();
                if (!abs.startsWith(save)) continue;
                found = spanOf(d.getHash(), save.relativize(abs).toString().replace('\\', '/'));
                if (found.isPresent()) break;
            }
        } catch (RuntimeException e) {
            found = Optional.empty();   // qBittorrent fora do ar: lê o arquivo como está
        }
        spans.put(abs, new Cached<>(found, System.currentTimeMillis()));
        return found;
    }

    /** O player (ou a tela de preparação) está usando este arquivo ou pasta agora. */
    @Override
    public void touch(Path p) {
        access.put(p.toAbsolutePath().normalize(), System.currentTimeMillis());
    }

    /** Último uso de algo dentro da pasta {@code dir} (0 = nunca). */
    long lastAccess(Path dir) {
        Path d = dir.toAbsolutePath().normalize();
        long last = 0;
        for (Map.Entry<Path, Long> e : access.entrySet()) {
            if (e.getKey().startsWith(d)) last = Math.max(last, e.getValue());
        }
        return last;
    }

    /** Esquece os usos de uma pasta já apagada. */
    void forget(Path dir) {
        Path d = dir.toAbsolutePath().normalize();
        access.keySet().removeIf(k -> k.startsWith(d));
        watchOnly = null;
    }

    /** Vídeos de downloads "só para assistir": ficam fora da biblioteca. */
    @Override
    public Set<Path> watchOnlyFiles() {
        Cached<Set<Path>> c = watchOnly;
        if (c != null && System.currentTimeMillis() - c.at() < SPAN_TTL_MS) return c.value();
        Set<Path> out = new java.util.HashSet<>();
        for (Download d : repo.findByWatchOnlyTrue()) {
            if (d.getHash() == null || d.getSavePath() == null) continue;
            Path save = Path.of(d.getSavePath()).toAbsolutePath().normalize();
            try {
                for (Map<String, Object> f : qbit.files(d.getHash())) {
                    String name = J.str(f.get("name"));
                    if (name != null) out.add(save.resolve(name).normalize());
                }
            } catch (RuntimeException e) {
                // qBittorrent fora do ar: na dúvida, esconde a pasta toda do torrent pelo caminho do conteúdo
                if (d.getContentPath() != null) out.add(Path.of(d.getContentPath()).toAbsolutePath().normalize());
            }
        }
        Set<Path> v = Set.copyOf(out);
        watchOnly = new Cached<>(v, System.currentTimeMillis());
        return v;
    }

    @Override
    public boolean isWatchOnly(Path p) {
        Path abs = p.toAbsolutePath().normalize();
        return watchOnlyFiles().stream().anyMatch(abs::startsWith);
    }

    /** Arquivo de um download em andamento que ainda não terminou de baixar. */
    @Override
    public boolean incomplete(Path p) {
        return locate(p).map(s -> !s.done()).orElse(false);
    }

    /** Posição do arquivo {@code name} (caminho relativo à pasta do download) dentro do torrent. */
    Optional<Span> spanOf(String hash, String name) {
        List<Map<String, Object>> files = qbit.files(hash);
        if (files == null || files.isEmpty()) return Optional.empty();
        List<Map<String, Object>> ordered = files.stream()
            .sorted(Comparator.comparingInt(f -> J.integer(f.get("index")) == null ? 0 : J.integer(f.get("index")))).toList();
        long offset = 0;
        for (int i = 0; i < ordered.size(); i++) {
            Map<String, Object> f = ordered.get(i);
            long size = J.lng(f.get("size")) == null ? 0 : J.lng(f.get("size"));
            if (name.equals(J.str(f.get("name")))) {
                Integer idx = J.integer(f.get("index"));
                double progress = J.dbl(f.get("progress")) == null ? 0 : J.dbl(f.get("progress"));
                return Optional.of(new Span(hash, idx == null ? i : idx, offset, size, pieceSize(hash), progress >= 1.0));
            }
            offset += size;
        }
        return Optional.empty();
    }

    private long pieceSize(String hash) {
        return pieceSizes.computeIfAbsent(hash, h -> {
            Long ps = J.lng(qbit.properties(h).get("piece_size"));
            if (ps == null || ps <= 0) throw new IllegalStateException("tamanho de peça desconhecido");
            return ps;
        });
    }

    private int[] states(String hash) {
        Cached<int[]> c = states.get(hash);
        if (c != null && System.currentTimeMillis() - c.at() < STATES_TTL_MS) return c.value();
        int[] s = qbit.pieceStates(hash);
        states.put(hash, new Cached<>(s, System.currentTimeMillis()));
        return s;
    }

    /** Bytes do arquivo já baixados em sequência a partir de {@code from}. */
    public long contiguous(Span s, long from) {
        if (s.done()) return Math.max(0, s.size() - from);
        if (from >= s.size()) return 0;
        int[] st = states(s.hash());
        int last = s.piece(s.size() - 1);
        int p = s.piece(from);
        while (p <= last && p < st.length && st[p] == 2) p++;
        long end = p > last ? s.size() : (long) p * s.pieceSize() - s.offset();
        return Math.max(0, end - from);
    }

    /** Matroska contém as faixas no cabeçalho e permite leitura linear antes de receber o índice. */
    public static boolean canStartSequentially(Path path) { return PartialFiles.canStartSequentially(path); }

    @Override
    public Optional<Progress> progress(Path p) {
        return locate(p).filter(s -> !s.done()).map(s -> new Progress(s.size(), contiguous(s, 0)));
    }

    /** O fim do arquivo (onde MP4 e MKV costumam guardar o índice) já chegou? */
    public boolean tailReady(Span s) {
        if (s.done() || s.size() == 0) return true;
        int[] st = states(s.hash());
        int last = s.piece(s.size() - 1);
        return last < st.length && st[last] == 2;
    }

    /** Espera até o trecho [from, to) do arquivo estar baixado. */
    void await(Span s, long from, long to) throws IOException {
        if (s.done() || to <= from) return;
        long deadline = System.currentTimeMillis() + WAIT_MS;
        while (true) {
            try {
                if (contiguous(s, from) >= to - from) return;
            } catch (RuntimeException e) {
                throw new IOException("O torrent deste vídeo não está mais disponível", e);
            }
            if (System.currentTimeMillis() > deadline) throw new IOException("O download não chegou a este trecho do vídeo a tempo");
            try {
                Thread.sleep(400);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrompido", e);
            }
        }
    }

    /**
     * O arquivo para servir ao navegador (com Range) ou ao ffmpeg. Enquanto baixa, a leitura espera as peças;
     * com {@code partial}, o arquivo termina no primeiro trecho que falta (o tamanho informado também), para o ffmpeg
     * extrair as legendas do que já chegou sem ficar esperando o resto.
     */
    @Override
    public FileSystemResource resource(Path p, boolean partial) {
        Optional<Span> s = locate(p);
        if (s.isEmpty() || s.get().done()) return new FileSystemResource(p);
        return new DownloadingResource(p, s.get(), partial);
    }

    private final class DownloadingResource extends FileSystemResource {
        private final Path path;
        private final Span span;
        private final boolean partial;
        /** Tamanho servido: o arquivo todo, ou ({@code partial}) só o começo já baixado, fixo para a resposta inteira. */
        private final long length;

        DownloadingResource(Path path, Span span, boolean partial) {
            super(path);
            this.path = path;
            this.span = span;
            this.partial = partial;
            long have;
            try {
                have = contiguous(span, 0);
            } catch (RuntimeException e) {
                have = 0;
            }
            this.length = partial ? have : span.size();
        }

        @Override
        public long contentLength() { return length; }

        @Override
        public InputStream getInputStream() throws IOException { return new WaitingStream(path, span, partial, length); }

        @Override
        public ReadableByteChannel readableChannel() throws IOException { return Channels.newChannel(getInputStream()); }
    }

    /** Lê o arquivo esperando cada trecho chegar (ou parando nele, se {@code partial}). */
    private final class WaitingStream extends InputStream {
        private static final int MAX_CHUNK = 1 << 20;
        private final RandomAccessFile file;
        private final Span span;
        private final boolean partial;
        private final long end;
        private long pos;
        /** Até onde já se sabe que está baixado (evita consultar as peças a cada leitura). */
        private long okUntil;

        WaitingStream(Path p, Span span, boolean partial, long end) throws IOException {
            this.file = new RandomAccessFile(p.toFile(), "r");
            this.span = span;
            this.partial = partial;
            this.end = Math.min(end, span.size());
        }

        private int ready(int want) throws IOException {
            if (pos >= end) return -1;
            int n = (int) Math.min(Math.min(want, MAX_CHUNK), end - pos);
            if (pos + n > okUntil) {
                long have;
                try {
                    have = contiguous(span, pos);
                } catch (RuntimeException e) {
                    throw new IOException("O torrent deste vídeo não está mais disponível", e);
                }
                if (have <= 0 && partial) return -1;
                if (have < n && !partial) {
                    await(span, pos, pos + n);
                    have = contiguous(span, pos);
                }
                okUntil = pos + have;
                n = (int) Math.min(n, have);
                if (n <= 0) return -1;
            }
            return n;
        }

        @Override
        public int read() throws IOException {
            if (ready(1) <= 0) return -1;
            file.seek(pos);
            int b = file.read();
            if (b >= 0) pos++;
            return b;
        }

        @Override
        public int read(byte[] buf, int off, int len) throws IOException {
            if (len == 0) return 0;
            int n = ready(len);
            if (n <= 0) return -1;
            file.seek(pos);
            int r = file.read(buf, off, n);
            if (r > 0) pos += r;
            return r;
        }

        @Override
        public long skip(long n) {
            long k = Math.max(0, Math.min(n, end - pos));
            pos += k;
            return k;
        }

        @Override
        public int available() { return (int) Math.max(0, Math.min(Integer.MAX_VALUE, okUntil - pos)); }

        @Override
        public void close() throws IOException { file.close(); }
    }
}
