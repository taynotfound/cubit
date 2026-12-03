#!/usr/bin/env bash
# Makes the TikTok in promo/TIKTOK.md from the real app: installs the debug build on a running emulator (or a phone
# with USB debugging), lets the app play itself in its demo mode while screenrecord films it, then cuts the video
# with tools/tiktok.py.
#
#   tools/tiktok.sh [output.mp4] [--no-music]
#
# Needs: a booted emulator or a connected phone (a 1080×2400-ish portrait screen; a Pixel 7 emulator is ideal),
# adb, JDK 17+, ffmpeg and Python 3 with Pillow (pip install pillow). Run it from the repo root.
# The advent calendar only shows on the home screen from 1 to 24 December (device date).
set -euo pipefail
cd "$(dirname "$0")/.."
OUT=${1:-promo/cubit-tiktok.mp4}; shift || true
REC=${REC:-build/tiktok-rec}; mkdir -p "$REC" "$(dirname "$OUT")"
A=${ADB:-$(command -v adb || echo ~/Android/Sdk/platform-tools/adb)}

[ -x "$A" ] || [ -n "$(command -v "$A")" ] || { echo "adb not found: set ADB=/path/to/adb" >&2; exit 1; }
[ "$("$A" get-state 2>/dev/null)" = device ] || { echo "No emulator or phone connected (adb devices)." >&2; exit 1; }
command -v ffmpeg >/dev/null || { echo "ffmpeg not found" >&2; exit 1; }
python3 -c "import PIL" 2>/dev/null || { echo "Pillow not found: pip install pillow" >&2; exit 1; }
day=$("$A" shell date +%m%d | tr -d '\r')
if [ "${day:0:2}" != 12 ] || [ "${day:2:2}" -gt 24 ]; then echo "Note: the device date isn't 1–24 December, so the home screen won't show the advent calendar."; fi

echo "Installing the debug build (demo mode only exists there)…"
./gradlew -q installGithubDebug

# A tidy status bar: fixed clock, full battery, no notifications. Undone at the end.
"$A" shell settings put global sysui_demo_allowed 1
for c in "enter" "clock -e hhmm 0900" "battery -e level 100 -e plugged false" "network -e wifi show -e level 4 -e mobile show -e level 4 -e datatype none" "notifications -e visible false"; do
  set -- $c; cmd=$1; shift; "$A" shell am broadcast -a com.android.systemui.demo -e command "$cmd" "$@" >/dev/null
done
trap '"$A" shell am broadcast -a com.android.systemui.demo -e command exit >/dev/null 2>&1 || true' EXIT

rec() { # name seconds am-extras…
  local name=$1 secs=$2; shift 2
  echo "Recording $name (${secs}s)…"
  "$A" logcat -c
  "$A" shell am start -S -W -n de.taymaerz.cubit/com.cubit.game.MainActivity "$@" >/dev/null
  # 720×1600 keeps an emulator near 30 fps; tiktok.py scales it to 1080×1920.
  "$A" shell "date +%s.%N > /sdcard/start.txt; screenrecord --size 720x1600 --bit-rate 14000000 --time-limit $secs /sdcard/r.mp4"
  "$A" pull /sdcard/r.mp4 "$REC/raw_$name.mp4" >/dev/null
  "$A" shell cat /sdcard/start.txt | tr -d '\r' > "$REC/start_$name.txt"
  "$A" logcat -d -v epoch -s CubitDemo:I > "$REC/log_$name.txt"
}
rec level 40 --es demo level:14 --es mode NORMAL --ei taps 24 --ef pace 1.3
rec bombs 20 --es demo free:14:5:771 --es mode ZEN --ei taps 60 --ef pace 1.4
rec clean 16 --es demo level:12 --es mode CLEAN --ei taps 26 --ef pace 1.2
rec home 9 --es demo home

grep -q " win" "$REC/log_level.txt" || echo "Note: the level recording has no win; the last clip falls back to a fixed time. Try again or raise its seconds."
python3 tools/tiktok.py "$REC" "$OUT" . "$@"
echo "Done: $OUT (the recordings stay in $REC if you want to recut with: python3 tools/tiktok.py $REC $OUT .)"
