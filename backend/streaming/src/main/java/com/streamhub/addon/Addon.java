package com.streamhub.addon;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Addon instalado. {@code urlEnc}: endereço do manifest cifrado (pode conter chaves de debrid). */
@Entity
@Table(name = "addon")
@Getter
@Setter
public class Addon {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "manifest_id")
    private String manifestId;
    @Column(name = "url_enc", columnDefinition = "text")
    private String urlEnc;
    @Column(name = "url_hash")
    private String urlHash;
    @Column(name = "manifest_json", columnDefinition = "text")
    private String manifestJson;
    private boolean enabled = true;
    private int position;
    @Column(name = "created_at")
    private Instant createdAt = Instant.now();
}
