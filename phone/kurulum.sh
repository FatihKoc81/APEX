#!/data/data/com.termux/files/usr/bin/bash
# APEX telefon modeli kurulumu (Termux). Tek seferlik; tekrar çalıştırmak zararsız.
set -e
MODEL="${1:-huihui_ai/gemma3-abliterated:4b}"
pkg install -y ollama nodejs-lts openssl-tool >/dev/null
# Anahtar: yalnızca dosyada durur, ekrana yazılmaz.
[ -s ~/.apex-llm-key ] || { openssl rand -hex 24 > ~/.apex-llm-key; chmod 600 ~/.apex-llm-key; }
mkdir -p ~/.termux/boot
cat > ~/.termux/boot/30-apex-llm.sh <<'BOOT'
#!/data/data/com.termux/files/usr/bin/bash
termux-wake-lock
sleep 25
pgrep -x ollama >/dev/null || OLLAMA_HOST=127.0.0.1:11434 nohup ollama serve >/dev/null 2>&1 &
sleep 5
pgrep -f apex-llm-proxy.mjs >/dev/null || nohup node ~/apex-llm-proxy.mjs >/dev/null 2>&1 &
BOOT
chmod 700 ~/.termux/boot/30-apex-llm.sh
pgrep -x ollama >/dev/null || (OLLAMA_HOST=127.0.0.1:11434 nohup ollama serve >/dev/null 2>&1 &)
sleep 5
ollama pull "$MODEL"
pgrep -f apex-llm-proxy.mjs >/dev/null || (nohup node ~/apex-llm-proxy.mjs >/dev/null 2>&1 &)
sleep 2
code=$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $(cat ~/.apex-llm-key)" http://127.0.0.1:8088/v1/models)
echo "Vekil testi: HTTP $code (200 olmalı)"
