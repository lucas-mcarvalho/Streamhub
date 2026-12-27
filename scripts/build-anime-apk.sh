#!/usr/bin/env bash
# Gera o APK do StreamHub Anime (app de celular independente) usando só Docker:
#   1. compila o app web (anime-app/) para android-anime/app/src/main/assets/www
#   2. compila e assina o APK (Android SDK no volume "android-sdk", Gradle no volume "streamhub-gradle")
# Resultado: android-anime/dist/StreamHub-Anime.apk
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$PWD"
UIDGID="$(id -u):$(id -g)"

echo "==> App web"
docker run --rm -v "$ROOT/anime-app":/app -v "$ROOT/android-anime":/android-anime -w /app node:22-alpine \
  sh -c "npm install --no-audit --no-fund --loglevel=error && npm run build && chown -R $UIDGID /app/node_modules /android-anime/app/src/main/assets"

# chave própria (criada uma vez). Guarde android-anime/keystore/: sem ela o celular não aceita atualizar o app.
if [ ! -f android-anime/keystore.properties ]; then
  echo "==> Criando a chave de assinatura (android-anime/keystore/)"
  PASS="$(head -c 24 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 20)"
  mkdir -p android-anime/keystore
  docker run --rm -v "$ROOT/android-anime/keystore":/ks eclipse-temurin:17-jdk \
    keytool -genkeypair -keystore /ks/release.jks -alias anime -keyalg RSA -keysize 2048 -validity 10000 \
      -storepass "$PASS" -keypass "$PASS" -dname "CN=StreamHub Anime"
  docker run --rm -v "$ROOT/android-anime/keystore":/ks alpine chown -R "$UIDGID" /ks
  printf 'storeFile=keystore/release.jks\nstorePassword=%s\nkeyAlias=anime\nkeyPassword=%s\n' "$PASS" "$PASS" > android-anime/keystore.properties
  chmod 600 android-anime/keystore.properties
fi

echo "==> APK"
docker run --rm -v "$ROOT/android-anime":/project -v android-sdk:/sdk -v streamhub-gradle:/root/.gradle \
  -e ANDROID_HOME=/sdk -w /project eclipse-temurin:17-jdk \
  sh -c "./gradlew --no-daemon -q clean assembleRelease ${GRADLE_ARGS:-}; s=\$?; chown -R $UIDGID /project/app/build /project/.gradle /project/.kotlin 2>/dev/null; exit \$s"

# o APK publicado tem de sair do R8 (minify): um build sem ele já foi para a release (0.12.0) com o player fechando
# o app ao abrir (AbstractMethodError no Player.Listener). Com o R8 há um único classes.dex.
if unzip -l android-anime/app/build/outputs/apk/release/app-release.apk | grep -q 'classes2.dex'; then
  echo "O APK não passou pelo R8 (tem classes2.dex): não publique este arquivo" >&2
  exit 1
fi

mkdir -p android-anime/dist
cp android-anime/app/build/outputs/apk/release/app-release.apk android-anime/dist/StreamHub-Anime.apk
ls -lh android-anime/dist/StreamHub-Anime.apk
