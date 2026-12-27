#!/usr/bin/env bash
# Gera o APK do StreamHub Filmes (filmes e séries) usando só Docker:
#   1. compila o app web (filmes-app/) para android-filmes/app/src/main/assets/www
#   2. compila e assina o APK. O código nativo (player, torrent, atualização) é o do app de anime (android-anime/),
#      assim como a chave de assinatura: gere o APK de anime uma vez antes (./scripts/build-anime-apk.sh) se ela não existir.
# É o APK público: sai sem os addons pessoais (chave do TorBox etc.).
# Resultado: android-filmes/dist/StreamHub-Filmes.apk
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$PWD"
UIDGID="$(id -u):$(id -g)"

if [ ! -f android-anime/keystore.properties ]; then
  echo "Falta a chave de assinatura (android-anime/keystore.properties): rode antes ./scripts/build-anime-apk.sh" >&2
  exit 1
fi

# público: a interface é compilada com um personal-addons.json vazio por cima do seu, para as chaves não irem junto
HIDE=()
if [ -f filmes-app/personal-addons.json ]; then
  EMPTY=$(mktemp); chmod 644 "$EMPTY"; trap 'rm -f "$EMPTY"' EXIT
  HIDE=(-v "$EMPTY:/app/personal-addons.json:ro")
fi

echo "==> App web"
docker run --rm -v "$ROOT/filmes-app":/app -v "$ROOT/android-filmes":/android-filmes "${HIDE[@]}" -w /app node:22-alpine \
  sh -c "npm install --no-audit --no-fund --loglevel=error && npm run build && chown -R $UIDGID /app/node_modules /android-filmes/app/src/main/assets"

echo "==> APK"
docker run --rm -v "$ROOT":/repo -v android-sdk:/sdk -v streamhub-gradle:/root/.gradle \
  -e ANDROID_HOME=/sdk -w /repo/android-filmes eclipse-temurin:17-jdk \
  sh -c "./gradlew --no-daemon -q assembleRelease && chown -R $UIDGID /repo/android-filmes/app/build /repo/android-filmes/.gradle /repo/android-filmes/.kotlin 2>/dev/null; true"

python3 -I scripts/conferir-publico.py android-filmes/app/build/outputs/apk/release/app-release.apk
mkdir -p android-filmes/dist
cp android-filmes/app/build/outputs/apk/release/app-release.apk android-filmes/dist/StreamHub-Filmes.apk
ls -lh android-filmes/dist/StreamHub-Filmes.apk
