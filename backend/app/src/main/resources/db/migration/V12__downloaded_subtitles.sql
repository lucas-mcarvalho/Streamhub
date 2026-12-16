-- Legendas baixadas pelos addons de legenda para vídeos da biblioteca, já convertidas para WebVTT e sincronizadas.
CREATE TABLE downloaded_subtitle (
    id          BIGSERIAL PRIMARY KEY,
    file_id     VARCHAR(1024) NOT NULL,   -- id opaco do arquivo na biblioteca (local + caminho relativo)
    lang        VARCHAR(16)   NOT NULL,   -- pt-BR, pt-PT...
    label       VARCHAR(255)  NOT NULL,
    source      VARCHAR(255)  NOT NULL,   -- nome do addon
    shift_ms    BIGINT        NOT NULL DEFAULT 0,
    scale       DOUBLE PRECISION NOT NULL DEFAULT 1,
    synced      BOOLEAN       NOT NULL DEFAULT FALSE,
    content     TEXT          NOT NULL,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX downloaded_subtitle_file ON downloaded_subtitle (file_id);
