package com.streamhub.download;

import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.streamhub.storage.DownloadedRefs;

/** Descobre o título do catálogo de um arquivo que o StreamHub baixou (usado pelas legendas). */
@Component
public class DownloadedRefsImpl implements DownloadedRefs {
    private final DownloadRepository downloads;

    public DownloadedRefsImpl(DownloadRepository downloads) { this.downloads = downloads; }

    @Override
    public Optional<String> catalogRef(long locationId, Set<String> names) {
        for (Download d : downloads.findAllByOrderByCreatedAtDesc()) {
            if (d.getCatalogRef() == null || d.getLocationId() == null || d.getLocationId() != locationId || d.getContentPath() == null) continue;
            String cp = d.getContentPath().replace('\\', '/').replaceAll("/+$", "");
            if (names.contains(cp.substring(cp.lastIndexOf('/') + 1))) return Optional.of(d.getCatalogRef());
        }
        return Optional.empty();
    }
}
