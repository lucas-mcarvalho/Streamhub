#!/usr/bin/env bash
# Compila a versão da TV sem addons pessoais e só instala no AVD StreamHubTV.
set -euo pipefail
cd "$(dirname "$0")"
export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
avd=StreamHubTV
mkdir -p dist
if [[ "${1:-}" == "--instalar" ]]; then
    apk=dist/StreamHub-TV.apk
else
    ./gradlew -PpublicApk=true :app:testReleaseUnitTest :app:assembleRelease
    apk=app/build/outputs/apk/release/app-release.apk
fi
[[ -s "$apk" ]] || { echo "APK ausente em $apk"; exit 1; }
assets=$(unzip -Z1 "$apk")
if grep -Fx 'assets/personal-addons.json' >/dev/null <<< "$assets"; then
    echo "O APK inclui dados pessoais. Confira os assets."
    exit 1
fi
if [[ "$apk" != dist/StreamHub-TV.apk ]]; then cp "$apk" dist/StreamHub-TV.apk; fi
if ! emulator -list-avds | grep -Fx "$avd" >/dev/null; then
    avdmanager create avd -n "$avd" -k 'system-images;android-34;android-tv;x86' -d tv_1080p <<< no
fi
adb start-server
find_tv() {
    local device
    while read -r device; do
        if [[ "$(adb -s "$device" emu avd name 2>/dev/null | head -1 | tr -d '\r')" == "$avd" ]]; then
            echo "$device"
            return
        fi
    done < <(adb devices | awk '/^emulator-.*[[:space:]]device$/ {print $1}')
}
serial=$(find_tv)
if [[ -z "$serial" ]]; then
    options=(-avd "$avd" -no-snapshot -gpu auto)
    if [[ ! -r /dev/kvm || ! -w /dev/kvm ]]; then
        export ANDROID_I_WANT_MY_TCG=yes
        options+=(-accel off)
    fi
    nohup emulator "${options[@]}" >dist/emulador.log 2>&1 </dev/null &
    pid=$!
    for i in {1..240}; do
        sleep 2
        serial=$(find_tv)
        [[ -n "$serial" ]] && break
        if ! kill -0 "$pid" 2>/dev/null; then tail -25 dist/emulador.log; exit 1; fi
    done
fi
[[ -n "$serial" ]] || { echo "O emulador não respondeu. Veja dist/emulador.log."; exit 1; }
tv() { adb -s "$serial" "$@"; }
for i in {1..240}; do
    [[ "$(tv shell getprop sys.boot_completed | tr -d '\r')" == 1 ]] && break
    sleep 2
done
[[ "$(tv shell getprop sys.boot_completed | tr -d '\r')" == 1 ]] || exit 1
tv install -r dist/StreamHub-TV.apk
tv shell am start -W -S -n com.streamhub.hub/com.streamhub.hub.HubActivity
sleep 3
if tv shell dumpsys window | grep 'mCurrentFocus.*com.streamhub.hub.*HubActivity' >/dev/null; then
    tv shell input keyevent KEYCODE_DPAD_CENTER
fi
echo "O StreamHub está instalado em $serial. O emulador continuará aberto."
