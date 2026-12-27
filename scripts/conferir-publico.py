#!/usr/bin/env python3
"""Recusa um APK (ou pasta com a interface web) que leve a chave do TorBox ou links pessoais de addons.
Uso: python3 -I scripts/conferir-publico.py <apk-ou-pasta>. Nunca mostra as chaves, só o arquivo em que apareceram."""
import json, os, re, sys, urllib.parse, zipfile

root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
secrets = set()
key = os.environ.get("TORBOX_KEY_FILE") or os.path.expanduser("~/.config/streamhub/torbox.key")
if os.path.isfile(key):
    secrets.add(open(key).read().strip())
for p in ("tv-hub/app/src/main/assets/personal-addons.json", "filmes-app/personal-addons.json"):
    p = os.path.join(root, p)
    if os.path.isfile(p):
        for a in json.load(open(p)):
            # a parte longa do caminho é a configuração pessoal do addon (chave, token ou usuário)
            path = urllib.parse.unquote(urllib.parse.urlsplit(a.get("url", "")).path)
            secrets.update(s for s in path.split("/") if len(s) >= 16)
secrets = {s for s in secrets if len(s) >= 16}


def files(target):
    if os.path.isdir(target):
        for d, _, names in os.walk(target):
            for n in names:
                yield os.path.join(d, n), open(os.path.join(d, n), "rb").read()
    else:
        with zipfile.ZipFile(target) as z:
            for n in z.namelist():
                if n.startswith("assets/"):
                    yield n, z.read(n)


bad = []
for name, data in files(sys.argv[1]):
    text = data.decode("utf-8", "ignore")
    text += urllib.parse.unquote(text) if "%" in text else ""
    if name.endswith("personal-addons.json") or re.search(r"froststream\.cc/[^\"'\s]*usr_", text) or any(s in text for s in secrets):
        bad.append(name)
if bad:
    sys.exit("RECUSADO, há chave ou link pessoal em: " + ", ".join(bad))
print("Conferido: sem chave do TorBox nem links pessoais.")
