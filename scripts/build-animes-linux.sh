#!/usr/bin/env bash
# Gera o app Linux de Animes usando só Docker (o mesmo programa de desktop/, com a interface de anime-app/).
# Resultado: desktop/dist/animes (precisa de webkit2gtk-4.1, ffmpeg e gst-libav/plugins-good/plugins-bad no computador)
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$PWD"
UIDGID="$(id -u):$(id -g)"

echo "==> App web"
docker run --rm -v "$ROOT":/repo -w /repo/anime-app node:22-alpine \
  sh -c "npm install --no-audit --no-fund --loglevel=error && npx tsc -b && npx vite build --mode desktop --outDir ../desktop/dist-web-anime --emptyOutDir && chown -R $UIDGID node_modules ../desktop/dist-web-anime"

echo "==> Programa"
docker build -q -t streamhub-desktop-build desktop >/dev/null
docker run --rm -e TAURI_CONFIG="$(cat desktop/animes.conf.json)" -v "$ROOT/desktop":/app -v streamhub-cargo:/usr/local/cargo/registry -w /app/src-tauri streamhub-desktop-build \
  sh -c "cargo build --release -q; r=\$?; chown -R $UIDGID /app; exit \$r"

mkdir -p desktop/dist
install -m755 desktop/src-tauri/target/release/filmes-e-series desktop/dist/animes   # troca o arquivo mesmo com o app aberto
ls -lh desktop/dist/animes
