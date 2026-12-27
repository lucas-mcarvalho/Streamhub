#!/usr/bin/env bash
# Mostra imagens suas na rede de casa para a TV usar como avatar dos perfis. Só as imagens indicadas ficam visíveis, e só
# enquanto o script estiver aberto. Na TV: Gerenciar perfis → um perfil → "+ Imagem" → digite o endereço mostrado aqui.
# Uso: ./scripts/avatares-da-tv.sh imagem.jpg [outra.png ...]
set -euo pipefail
[ $# -gt 0 ] || { echo "Uso: $0 imagem.jpg [outra.png ...]" >&2; exit 1; }
port="${PORTA:-8099}"
dir=$(mktemp -d)
trap 'rm -rf "$dir"' EXIT
for f in "$@"; do
  case "${f,,}" in
    *.jpg|*.jpeg|*.png|*.webp) cp -- "$f" "$dir/" ;;
    *) echo "Ignorado (não é JPG, PNG nem WebP): $f" >&2 ;;
  esac
done
ip=$(ip -4 route get 1.1.1.1 2>/dev/null | grep -oP 'src \K\S+' || true)
echo "Digite na TV: ${ip:-IP-DO-PC}:$port"
echo "Se a TV não conectar, libere a porta no firewall (ex.: sudo ufw allow $port/tcp). Ctrl+C encerra."
python3 -I -m http.server "$port" --directory "$dir"
