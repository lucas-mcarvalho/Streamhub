#!/usr/bin/env bash
# Gera os dois apps para Windows usando só Docker: desktop/dist/Filmes-e-Series.exe e desktop/dist/Animes.exe.
# Antes, gera a interface de cada um (os scripts do Linux fazem isso).
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$PWD"
UIDGID="$(id -u):$(id -g)"

./scripts/build-filmes-linux.sh
./scripts/build-animes-linux.sh

# ffmpeg e ffprobe mínimos, que vão dentro de cada .exe (áudio AC3/EAC3/DTS e legendas de dentro do vídeo)
docker build -q -f desktop/Dockerfile.ffmpeg -o desktop/src-tauri/ffmpeg desktop
docker build -q -t streamhub-windows-build -f desktop/Dockerfile.windows desktop >/dev/null
build() { # $1: configuração do app ({} = Filmes e Séries), $2: nome do .exe
  docker run --rm -e TAURI_CONFIG="$1" -e STATIC_VCRUNTIME=true -v "$ROOT/desktop":/app -v streamhub-cargo:/usr/local/cargo/registry -v streamhub-xwin:/root/.cache/cargo-xwin \
    -w /app/src-tauri streamhub-windows-build \
    sh -c "cargo xwin build --release --target x86_64-pc-windows-msvc; r=\$?; chown -R $UIDGID /app; exit \$r"
  install -m644 desktop/src-tauri/target/x86_64-pc-windows-msvc/release/filmes-e-series.exe "desktop/dist/$2"
}
build "{}" Filmes-e-Series.exe
build "$(cat desktop/animes.conf.json)" Animes.exe
ls -lh desktop/dist/*.exe
