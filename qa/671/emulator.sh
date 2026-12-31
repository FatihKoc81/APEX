#!/usr/bin/env bash
# Trusts a one-day certificate on the emulator, sends the app's own address to qa/671/host.mjs and runs qa/671/drive.py.
set -euo pipefail
F="$RUNNER_TEMP/fx"; mkdir -p "$F"; HOST=apex-owner-test-isolated.fatihkoc7.workers.dev
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj '/CN=APEX one day test CA' -addext 'basicConstraints=critical,CA:TRUE' -addext 'keyUsage=critical,keyCertSign' -keyout "$F/ca.key" -out "$F/ca.crt" 2>/dev/null
openssl req -newkey rsa:2048 -nodes -subj "/CN=apex-test" -keyout "$F/leaf.key" -out "$F/leaf.csr" 2>/dev/null
SAN=$(cd cloudflare/owner-test && node -e "import('./mcp-connectors.mjs').then(m=>console.log(['$HOST','github.com',...Object.values(m.SERVICES).map(x=>new URL(x.url).hostname)].map(h=>'DNS:'+h).join(',')))")
printf 'subjectAltName=%s\nextendedKeyUsage=serverAuth\nbasicConstraints=critical,CA:FALSE\n' "$SAN" > "$F/ext"
openssl x509 -req -in "$F/leaf.csr" -CA "$F/ca.crt" -CAkey "$F/ca.key" -CAcreateserial -days 1 -extfile "$F/ext" -out "$F/leaf.crt" 2>/dev/null
boot(){ timeout 120 adb wait-for-device; for _ in $(seq 90); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && return; sleep 3; done; exit 1; }
adb root; timeout 60 adb wait-for-device; adb disable-verity || true; adb reboot; sleep 3; boot; adb root; timeout 60 adb wait-for-device; adb remount
H=$(openssl x509 -subject_hash_old -in "$F/ca.crt" -noout | head -1); adb push "$F/ca.crt" "/system/etc/security/cacerts/$H.0" >/dev/null; adb shell chmod 0644 "/system/etc/security/cacerts/$H.0"; adb reboot; sleep 3; boot
adb shell settings put global stay_on_while_plugged_in 3; adb shell settings put system screen_off_timeout 1800000; adb shell cmd locale set-app-locales com.fatihkoc.apexassistant.test --locales tr-TR || true
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 0; done
# The permission pages open in the phone's own browser; its first-run screens are skipped, nothing else about it changes.
adb shell 'echo "_ --disable-fre --no-first-run --no-default-browser-check" > /data/local/tmp/chrome-command-line; chmod 644 /data/local/tmp/chrome-command-line'; adb shell am set-debug-app --persistent com.android.chrome || true
adb reverse tcp:18443 tcp:18443; adb shell settings put global http_proxy 127.0.0.1:18443; adb shell input keyevent KEYCODE_WAKEUP; adb shell wm dismiss-keyguard
node qa/671/host.mjs cloudflare/owner-test "$RUNNER_TEMP/olddir/cloudflare/owner-test" "$F/leaf.crt" "$F/leaf.key" > "$RUNNER_TEMP/shots/host.log" 2>&1 &
P=$!; trap 'kill $P 2>/dev/null || true' EXIT; sleep 4; kill -0 $P
python3 qa/671/drive.py "$RUNNER_TEMP/apk/692.apk" "$RUNNER_TEMP/apk/702.apk" "$RUNNER_TEMP/shots" "${1:-sonra}"
