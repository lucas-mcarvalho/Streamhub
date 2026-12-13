-- Addons no formato do Stremio/Nuvio: catálogos, metadados, fontes de vídeo e legendas vindos de servidores externos.
-- O endereço do addon pode ter chaves de serviços (debrid) embutidas: fica cifrado, e o hash evita duplicatas.
CREATE TABLE addon (
    id            BIGSERIAL PRIMARY KEY,
    manifest_id   VARCHAR(255) NOT NULL,
    url_enc       TEXT NOT NULL,
    url_hash      VARCHAR(64) NOT NULL UNIQUE,
    manifest_json TEXT NOT NULL,
    enabled       BOOLEAN NOT NULL DEFAULT TRUE,
    position      INTEGER NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
