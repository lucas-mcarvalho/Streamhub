# Compila o app Linux (Tauri) sem instalar Rust no PC, e serve para testá-lo numa tela virtual.
# Base Debian bookworm: o binário roda em distribuições mais novas que tenham webkit2gtk-4.1 e mpv.
FROM rust:bookworm
RUN apt-get update && apt-get install -y --no-install-recommends \
      libwebkit2gtk-4.1-dev libgtk-3-dev librsvg2-dev libayatana-appindicator3-dev cmake clang pkg-config \
      ffmpeg gstreamer1.0-plugins-good gstreamer1.0-plugins-bad gstreamer1.0-libav gstreamer1.0-alsa xvfb xauth xdotool imagemagick fonts-dejavu fonts-noto-color-emoji \
    && rm -rf /var/lib/apt/lists/*
