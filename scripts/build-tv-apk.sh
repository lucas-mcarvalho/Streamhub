#!/usr/bin/env bash
# Gera o APK do StreamHub TV (filmes, séries e animes para Android TV) usando só Docker.
# A interface é nativa (tv-hub/); o player, o torrent e a atualização vêm do app de anime (android-anime/), assim como
# a chave de assinatura: gere o APK de anime uma vez antes (./scripts/build-anime-apk.sh) se ela não existir.
# É o APK público: sai sem os addons pessoais (chave do TorBox etc.). O seu, com eles, sai do build-tv-pessoal.sh.
# Resultado: tv-hub/dist/StreamHub-TV.apk
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$PWD"
UIDGID="$(id -u):$(id -g)"

if [ ! -f android-anime/keystore.properties ]; then
  echo "Falta a chave de assinatura (android-anime/keystore.properties): rode antes ./scripts/build-anime-apk.sh" >&2
  exit 1
fi

docker run --rm -v "$ROOT":/repo -v android-sdk:/sdk -v streamhub-gradle:/root/.gradle \
  -e ANDROID_HOME=/sdk -w /repo/tv-hub eclipse-temurin:17-jdk \
  sh -c "./gradlew --no-daemon -q assembleRelease -PpublicApk=true ${GRADLE_ARGS:-}; s=\$?; chown -R $UIDGID /repo/tv-hub/app/build /repo/tv-hub/.gradle /repo/tv-hub/.kotlin 2>/dev/null; exit \$s"

python3 -I scripts/conferir-publico.py tv-hub/app/build/outputs/apk/release/app-release.apk
mkdir -p tv-hub/dist
cp tv-hub/app/build/outputs/apk/release/app-release.apk tv-hub/dist/StreamHub-TV.apk
ls -lh tv-hub/dist/StreamHub-TV.apk
