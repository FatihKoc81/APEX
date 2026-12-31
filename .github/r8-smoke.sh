set -euo pipefail
P=com.fatihkoc.apexassistant
adb install "$1"
adb logcat -c
adb shell am start -W -n $P/com.apex.app.MainActivity | grep -F 'Status: ok'
sleep 15
adb shell dumpsys activity activities | grep -E 'ResumedActivity' | grep -F "$P"
adb shell pidof $P
if adb logcat -d | grep -E 'FATAL EXCEPTION|ClassNotFoundException|NoSuchMethodError|NoSuchFieldError|UnsatisfiedLinkError' ; then echo 'R8 crash or missing class'; exit 1; fi
adb exec-out screencap -p > /tmp/r8.png || true
echo 'minified Play app started and stayed open 15 s'
