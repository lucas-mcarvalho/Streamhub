package com.streamhub.subtitle;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Legenda baixada para um vídeo da biblioteca, já em WebVTT e com o ajuste de tempo aplicado. */
@Entity
@Table(name = "downloaded_subtitle")
@Getter
@Setter
public class DownloadedSubtitle {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "file_id")
    private String fileId;
    private String lang;
    private String label;
    private String source;
    @Column(name = "shift_ms")
    private long shiftMs;
    private double scale = 1;
    private boolean synced;
    @Column(columnDefinition = "text")
    private String content;
    @Column(name = "created_at")
    private Instant createdAt = Instant.now();
}
