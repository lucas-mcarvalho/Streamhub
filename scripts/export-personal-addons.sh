#!/usr/bin/env bash
# Exporta os addons do StreamHub do PC (com os links pessoais) para dentro dos APKs.
# Gera tv-hub/app/src/main/assets/personal-addons.json (APK de TV, todos os addons) e filmes-app/personal-addons.json
# (APK de celular de filmes e séries, só os addons gerais). Nenhum dos dois vai para o git (.gitignore): só os APKs os contêm.
# Usa o login do .env (APP_ADMIN_USER / APP_ADMIN_PASSWORD) e o servidor em http://localhost:8080.
set -euo pipefail
cd "$(dirname "$0")/.."
set -a; [ -f .env ] && . ./.env; set +a
out=tv-hub/app/src/main/assets/personal-addons.json
mkdir -p "$(dirname "$out")"
curl -fsS -u "${APP_ADMIN_USER:-admin}:${APP_ADMIN_PASSWORD:-admin}" "${STREAMHUB_URL:-http://localhost:8080}/api/addons/export" -o "$out"
chmod 600 "$out"
# Brasil RD, só no APK de TV: o link dele leva a chave do TorBox (~/.config/streamhub/torbox.key), que nunca vai para o git
key="${TORBOX_KEY_FILE:-$HOME/.config/streamhub/torbox.key}"
if [ -s "$key" ]; then python3 -I - "$out" "$key" <<'PY'
import json, sys, urllib.parse
d = json.load(open(sys.argv[1]))
if not any(x.get("manifestId") == "org.brasilrd.addon" for x in d):
    key = urllib.parse.quote(open(sys.argv[2]).read().strip(), safe="")
    d.append({"name": "BrasilRD", "manifestId": "org.brasilrd.addon", "url": f"https://brasil-rd-oficial.oniko.org/torbox={key}/manifest.json",
              "enabled": True, "position": max([x.get("position") or 0 for x in d], default=0) + 1})
    json.dump(d, open(sys.argv[1], "w"), ensure_ascii=False)
PY
fi
python3 -I -c 'import json,sys; d=json.load(open(sys.argv[1])); print(len(d), "addons exportados:", ", ".join(x.get("name","?") for x in d))' "$out"

# app de celular de filmes e séries: os addons de uso geral (os de fontes só de anime ficam no app de anime)
python3 -I - "$out" filmes-app/personal-addons.json <<'PY'
import json, sys
KEEP = {"FrostStream", "Torrentio TB", "MediaFusion | ElfHosted", "Meteor", "Comet", "FenixFlix"}
d = [x for x in json.load(open(sys.argv[1])) if x.get("name") in KEEP]
json.dump(d, open(sys.argv[2], "w"), ensure_ascii=False)
print(len(d), "addons para o app de filmes:", ", ".join(x["name"] for x in d))
PY
chmod 600 filmes-app/personal-addons.json
