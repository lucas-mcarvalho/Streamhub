#!/usr/bin/env bash
# Gera um APK de TV só seu, com as imagens de tv-hub/pessoal/avatars/ (JPG, PNG ou WebP) já embutidas nos perfis e os
# addons pessoais do export-personal-addons.sh (com a chave do TorBox).
# Não publique este arquivo: a release do GitHub sai do build-tv-apk.sh, que não leva nada disso.
# Resultado: tv-hub/dist/pessoal/StreamHub-TV-pessoal.apk
set -euo pipefail
cd "$(dirname "$0")/.."
ls tv-hub/pessoal/avatars/* >/dev/null 2>&1 || { echo "Coloque as imagens em tv-hub/pessoal/avatars/" >&2; exit 1; }
[ -f android-anime/keystore.properties ] || { echo "Falta a chave de assinatura: rode antes ./scripts/build-anime-apk.sh" >&2; exit 1; }
docker run --rm -v "$PWD":/repo -v android-sdk:/sdk -v streamhub-gradle:/root/.gradle -e ANDROID_HOME=/sdk \
  -w /repo/tv-hub eclipse-temurin:17-jdk \
  sh -c "./gradlew --no-daemon -q ${GRADLE_TASKS:-assembleRelease} -PpersonalAvatars=true; s=\$?; chown -R $(id -u):$(id -g) app/build .gradle .kotlin 2>/dev/null; exit \$s"
mkdir -p tv-hub/dist/pessoal
# move, para não sobrar um APK com as imagens no lugar de onde sai a release
mv tv-hub/app/build/outputs/apk/release/app-release.apk tv-hub/dist/pessoal/StreamHub-TV-pessoal.apk
ls -lh tv-hub/dist/pessoal/StreamHub-TV-pessoal.apk
