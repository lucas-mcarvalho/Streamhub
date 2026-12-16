#!/usr/bin/env bash
# Instala o app Filmes e Séries só para o seu usuário (menu de aplicativos). Rode antes ./scripts/build-filmes-linux.sh.
# Para remover: ./scripts/install-filmes-linux.sh --remover
set -euo pipefail
cd "$(dirname "$0")/.."
BIN="$HOME/.local/bin/filmes-e-series"
ICON="$HOME/.local/share/icons/hicolor/256x256/apps/filmes-e-series.png"
ENTRY="$HOME/.local/share/applications/filmes-e-series.desktop"

if [ "${1:-}" = "--remover" ]; then
  rm -f "$BIN" "$ICON" "$ENTRY"
  echo "Removido."
  exit 0
fi

{ command -v ffprobe && gst-inspect-1.0 avdec_h264; } >/dev/null 2>&1 || { echo "Instale o ffmpeg, gst-libav, gst-plugins-good e gst-plugins-bad antes." >&2; exit 1; }
install -Dm755 desktop/dist/filmes-e-series "$BIN"
install -Dm644 desktop/src-tauri/icons/icon.png "$ICON"
mkdir -p "$(dirname "$ENTRY")"
cat > "$ENTRY" <<ENTRY
[Desktop Entry]
Type=Application
Name=Filmes e Séries
Exec=$BIN
Icon=filmes-e-series
Categories=AudioVideo;Video;
Terminal=false
ENTRY
echo "Instalado: procure por \"Filmes e Séries\" no menu de aplicativos."
