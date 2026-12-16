package com.streamhub.subtitle;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

public interface DownloadedSubtitleRepository extends JpaRepository<DownloadedSubtitle, Long> {
    List<DownloadedSubtitle> findByFileIdOrderByIdAsc(String fileId);

    @Transactional
    long deleteByFileId(String fileId);

    @Transactional
    long deleteByFileIdAndId(String fileId, Long id);

    @org.springframework.data.jpa.repository.Query("select distinct s.fileId from DownloadedSubtitle s")
    List<String> fileIds();
}
