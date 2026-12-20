#!/usr/bin/env bash
# Seals the provider keys (from the environment) for the Cloudflare yedek Worker. Prints {"k":…,"d":…} on one line.
# k = RSA-OAEP-SHA256(aes key 32 B || iv 16 B), d = AES-256-CBC(JSON). Only the Worker's private key opens it.
set -euo pipefail
PUB="${1:-$(dirname "$0")/anahtar.pub.pem}"
python3 - > /tmp/keys.json <<'PY'
import json, os
names = ["GEMINI_API_KEY", "GROQ_API_KEY", "OPENROUTER_API_KEY", "OPENAI_API_KEY", "KIMI_API_KEY", "EVREN_API_KEY", "ELEVENLABS_API_KEY", "KLON_YEDEK_KEY"]
print(json.dumps({n: os.environ[n].strip() for n in names if os.environ.get(n, "").strip()}))
PY
KEY=$(openssl rand -hex 32); IV=$(openssl rand -hex 16)
K=$(printf '%s%s' "$KEY" "$IV" | python3 -c "import sys,binascii;sys.stdout.buffer.write(binascii.unhexlify(sys.stdin.read().strip()))" | openssl pkeyutl -encrypt -pubin -inkey "$PUB" \
  -pkeyopt rsa_padding_mode:oaep -pkeyopt rsa_oaep_md:sha256 -pkeyopt rsa_mgf1_md:sha256 | base64 -w 0)
D=$(openssl enc -aes-256-cbc -K "$KEY" -iv "$IV" -in /tmp/keys.json | base64 -w 0)
rm -f /tmp/keys.json
printf '{"k":"%s","d":"%s"}\n' "$K" "$D"
