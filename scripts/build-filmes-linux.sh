#!/usr/bin/env bash
# Gera o app Linux de Filmes e Séries usando só Docker:
#   1. compila o app web (filmes-app/) para desktop/dist-web
#   2. roda os testes e compila o programa (desktop/src-tauri, Tauri)
# Resultado: desktop/dist/filmes-e-series (precisa de webkit2gtk-4.1, ffmpeg e gst-libav/plugins-good/plugins-bad no computador)
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$PWD"
UIDGID="$(id -u):$(id -g)"

echo "==> App web"
docker run --rm -v "$ROOT":/repo -w /repo/filmes-app node:22-alpine \
  sh -c "npm install --no-audit --no-fund --loglevel=error && npx tsc -b && npx vite build --mode desktop --outDir ../desktop/dist-web --emptyOutDir && chown -R $UIDGID node_modules ../desktop/dist-web"

echo "==> Programa"
docker build -q -t streamhub-desktop-build desktop >/dev/null
docker run --rm -v "$ROOT/desktop":/app -v streamhub-cargo:/usr/local/cargo/registry -w /app/src-tauri streamhub-desktop-build \
  sh -c "cargo test --release -q && cargo build --release -q; r=\$?; chown -R $UIDGID /app; exit \$r"

mkdir -p desktop/dist
install -m755 desktop/src-tauri/target/release/filmes-e-series desktop/dist/filmes-e-series   # troca o arquivo mesmo com o app aberto
ls -lh desktop/dist/filmes-e-series
