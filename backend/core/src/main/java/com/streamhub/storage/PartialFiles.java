package com.streamhub.storage;

import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;

import org.springframework.core.io.FileSystemResource;

/**
 * Arquivos de vídeo que podem ainda estar baixando (assistir enquanto baixa). A biblioteca usa só esta interface: quem
 * sabe o que está baixando é o módulo de downloads, que a implementa. Sem ele, todo arquivo é lido como está.
 */
public interface PartialFiles {
    /** Quanto de um arquivo em download já chegou em sequência (do começo). */
    record Progress(long size, long available) {}

    /** O arquivo pertence a um download não concluído? */
    boolean incomplete(Path p);

    /** O arquivo é de um download "só para assistir" (some da biblioteca e é apagado depois)? */
    boolean isWatchOnly(Path p);

    /** Vídeos de downloads "só para assistir": ficam fora da biblioteca. */
    Set<Path> watchOnlyFiles();

    /** O player está usando este arquivo ou pasta agora. */
    void touch(Path p);

    /** O arquivo para servir ao navegador ou ao ffmpeg; enquanto baixa, a leitura espera as peças. */
    FileSystemResource resource(Path p, boolean partial);

    /** Tamanho e bytes já disponíveis, se o arquivo ainda está baixando; vazio se é um arquivo comum ou completo. */
    Optional<Progress> progress(Path p);

    /** Matroska contém as faixas no cabeçalho e permite leitura linear antes de receber o índice. */
    static boolean canStartSequentially(Path path) {
        return path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".mkv");
    }

    /** Sem o módulo de downloads: nada está baixando. */
    PartialFiles NONE = new PartialFiles() {
        public boolean incomplete(Path p) { return false; }
        public boolean isWatchOnly(Path p) { return false; }
        public Set<Path> watchOnlyFiles() { return Set.of(); }
        public void touch(Path p) {}
        public FileSystemResource resource(Path p, boolean partial) { return new FileSystemResource(p); }
        public Optional<Progress> progress(Path p) { return Optional.empty(); }
    };
}
