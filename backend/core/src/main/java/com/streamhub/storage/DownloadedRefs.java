package com.streamhub.storage;

import java.util.Optional;
import java.util.Set;

/**
 * De qual título do catálogo é um arquivo baixado pelo StreamHub (mesmo local, mesmo nome de arquivo ou pasta). Quem
 * guarda os downloads (módulo de downloads) implementa; as legendas só perguntam.
 */
public interface DownloadedRefs {
    Optional<String> catalogRef(long locationId, Set<String> pathNames);
}
