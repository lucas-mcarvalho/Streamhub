-- "Assistir" sem guardar: o vídeo baixa só para tocar e é apagado depois que o player fecha
ALTER TABLE download ADD COLUMN watch_only boolean NOT NULL DEFAULT false;
