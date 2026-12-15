#!/usr/bin/env bash
# Exporta os addons do StreamHub do PC (com os links pessoais) para dentro do APK de TV.
# Gera tv-hub/app/src/main/assets/personal-addons.json, que NÃO vai para o git (.gitignore): só o APK o contém.
# Usa o login do .env (APP_ADMIN_USER / APP_ADMIN_PASSWORD) e o servidor em http://localhost:8080.
set -euo pipefail
cd "$(dirname "$0")/.."
set -a; [ -f .env ] && . ./.env; set +a
out=tv-hub/app/src/main/assets/personal-addons.json
mkdir -p "$(dirname "$out")"
curl -fsS -u "${APP_ADMIN_USER:-admin}:${APP_ADMIN_PASSWORD:-admin}" "${STREAMHUB_URL:-http://localhost:8080}/api/addons/export" -o "$out"
chmod 600 "$out"
python3 -I -c 'import json,sys; d=json.load(open(sys.argv[1])); print(len(d), "addons exportados:", ", ".join(x.get("name","?") for x in d))' "$out"
