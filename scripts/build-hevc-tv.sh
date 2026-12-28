#!/usr/bin/env bash
# Compila o decodificador HEVC das miniaturas da TV (tv-hub/native/hevcframe.c + FFmpeg só com o HEVC), usando só Docker.
# O resultado já está no repositório (tv-hub/app/src/main/jniLibs/): só rode de novo se mudar o hevcframe.c ou a versão.
# O NDK e o código do FFmpeg ficam no volume streamhub-ndk.
set -euo pipefail
cd "$(dirname "$0")/.."
docker run --rm -i -v "$PWD/tv-hub":/tv -v streamhub-ndk:/ndk -e OWNER="$(id -u):$(id -g)" eclipse-temurin:17-jdk bash -s <<'IN'
set -euo pipefail
NDK=r27c; NDK_SHA1=090e8083a715fdb1a3e402d0763c388abb03fb4e
FF=7.1.1; FF_SHA256=733984395e0dbbe5c046abda2dc49a5544e7e0e1e2366bba849222ae9e3a03b1
{ apt-get update && apt-get install -y gcc libc6-dev make unzip xz-utils curl; } >/tmp/apt.log 2>&1 || { tail /tmp/apt.log; exit 1; }
cd /ndk
if [ ! -d android-ndk-$NDK ]; then
  [ -f ndk.zip ] || curl -sSfLo ndk.zip https://dl.google.com/android/repository/android-ndk-$NDK-linux.zip
  echo "$NDK_SHA1  ndk.zip" | sha1sum -c -
  unzip -q ndk.zip "android-ndk-$NDK/toolchains/llvm/*" && rm ndk.zip
fi
[ -f ffmpeg.tar.xz ] || curl -sSfLo ffmpeg.tar.xz https://ffmpeg.org/releases/ffmpeg-$FF.tar.xz
echo "$FF_SHA256  ffmpeg.tar.xz" | sha256sum -c -
B=/ndk/android-ndk-$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
build() {  # pasta do APK, arquitetura do FFmpeg, prefixo do clang, opções
  abi=$1 arch=$2 cc=$B/$3-clang; shift 3
  mkdir -p /tmp/$abi && cd /tmp/$abi
  tar xJf /ndk/ffmpeg.tar.xz --strip-components=1
  ./configure --enable-cross-compile --target-os=android --arch=$arch --cc=$cc --ar=$B/llvm-ar --nm=$B/llvm-nm --ranlib=$B/llvm-ranlib --strip=$B/llvm-strip \
    --disable-everything --enable-decoder=hevc --disable-programs --disable-doc --disable-avdevice --disable-avformat --disable-avfilter \
    --disable-swscale --disable-swresample --disable-postproc --disable-network --disable-autodetect --disable-debug --enable-pic \
    --extra-cflags="-ffunction-sections -fdata-sections" "$@"
  make -j4
  mkdir -p /tv/app/src/main/jniLibs/$abi
  $cc -O2 -shared -fPIC -I. /tv/native/hevcframe.c -o /tv/app/src/main/jniLibs/$abi/libhevcframe.so \
    libavcodec/libavcodec.a libavutil/libavutil.a -lm \
    -Wl,--gc-sections,--exclude-libs,ALL,-Bsymbolic,-z,max-page-size=16384,-s
}
build arm64-v8a aarch64 aarch64-linux-android23 >/tmp/a.log 2>&1 & a=$!
build armeabi-v7a arm armv7a-linux-androideabi23 --cpu=armv7-a --enable-neon >/tmp/b.log 2>&1 & b=$!
build x86_64 x86_64 x86_64-linux-android23 --disable-x86asm >/tmp/c.log 2>&1 & c=$!
ok=0; wait $a || { tail -20 /tmp/a.log; ok=1; }; wait $b || { tail -20 /tmp/b.log; ok=1; }; wait $c || { tail -20 /tmp/c.log; ok=1; }
chown -R "$OWNER" /tv/app/src/main/jniLibs
exit $ok
IN
ls -lh tv-hub/app/src/main/jniLibs/*/libhevcframe.so
