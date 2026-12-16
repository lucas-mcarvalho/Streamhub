#!/usr/bin/env bash
# Instala o app Animes só para o seu usuário (menu de aplicativos). Rode antes ./scripts/build-animes-linux.sh.
# Para remover: ./scripts/install-animes-linux.sh --remover
set -euo pipefail
cd "$(dirname "$0")/.."
BIN="$HOME/.local/bin/animes"
ICON="$HOME/.local/share/icons/hicolor/256x256/apps/animes.png"
ENTRY="$HOME/.local/share/applications/animes.desktop"

if [ "${1:-}" = "--remover" ]; then
  rm -f "$BIN" "$ICON" "$ENTRY"
  echo "Removido."
  exit 0
fi

{ command -v ffprobe && gst-inspect-1.0 avdec_h264; } >/dev/null 2>&1 || { echo "Instale o ffmpeg, gst-libav, gst-plugins-good e gst-plugins-bad antes." >&2; exit 1; }
install -Dm755 desktop/dist/animes "$BIN"
install -Dm644 desktop/src-tauri/icons/animes.png "$ICON"
mkdir -p "$(dirname "$ENTRY")"
cat > "$ENTRY" <<ENTRY
[Desktop Entry]
Type=Application
Name=Animes
Exec=$BIN
Icon=animes
Categories=AudioVideo;Video;
Terminal=false
ENTRY
echo "Instalado: procure por \"Animes\" no menu de aplicativos."
