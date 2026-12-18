#!/usr/bin/env bash
# Records the two screen videos that Google Play asks for with the foreground service declarations (App content ›
# Foreground service permissions): a download with its notification (dataSync) and playback with its media controls
# (mediaPlayback), and a scan with its notification (mediaProcessing). It runs on an emulator in the Play videos workflow. Each step finds the screen's text with
# uiautomator, so that it does not depend on the screen's size.
set -euo pipefail
APK=${1:?apk}
OUT=${2:?output folder}
FEED=${FEED:-https://feeds.npr.org/510289/podcast.xml}
PKG=com.biskyt.mypodplayer
mkdir -p "$OUT"

# The centre of the first node whose text or description has $1, from a dump of the screen.
find_node() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
  adb shell cat /sdcard/ui.xml | python3 -c '
import re, sys
want = sys.argv[1]
nodes = re.findall(r"<node [^>]*>", sys.stdin.read())
def field(n, name):
    m = re.search(name + r"=\"([^\"]*)\"", n)
    return m.group(1) if m else ""
# A node whose text or description is exactly the words first, then one that starts with them.
for exact in (True, False):
    hit = next((n for n in nodes for v in (field(n, "text"), field(n, "content-desc"))
                if (v == want if exact else v.startswith(want))), None)
    if hit:
        x1, y1, x2, y2 = map(int, re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", hit).groups())
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
' "$1"
}

# Taps the first node with $1, waiting up to $2 seconds (default 30) for it.
tap() {
  for _ in $(seq 1 "${2:-30}"); do
    xy=$(find_node "$1")
    if [ -n "$xy" ]; then adb shell input tap $xy; echo "Tapped: $1"; return 0; fi
    sleep 1
  done
  echo "Not found: $1"; adb shell cat /sdcard/ui.xml | head -c 4000; return 1
}

# Waits up to $2 seconds for a node with $1.
wait_for() {
  for _ in $(seq 1 "${2:-60}"); do [ -n "$(find_node "$1")" ] && return 0; sleep 1; done
  echo "Not seen: $1"; return 1
}

# Types $1 in short pieces: the emulator loses characters of a long text sent at once.
type_text() {
  local text=$1
  for ((i = 0; i < ${#text}; i += 6)); do adb shell input text "'${text:i:6}'"; sleep 0.3; done
}

# Closes the keyboard, if it shows: it covers the tabs.
hide_keyboard() {
  if adb shell dumpsys input_method | grep -q "mInputShown=true"; then adb shell input keyevent KEYCODE_BACK; sleep 1; fi
}

record() { adb shell screenrecord --time-limit "$2" "/sdcard/$1.mp4" & echo $! > "/tmp/rec-$1"; sleep 1; }
# Stops the recording on the emulator, so that screenrecord writes the file's index, then copies the video.
stop() {
  adb shell pkill -INT screenrecord || true
  for _ in $(seq 1 20); do adb shell pidof screenrecord >/dev/null || break; sleep 1; done
  wait "$(cat "/tmp/rec-$1")" 2>/dev/null || true
  adb pull "/sdcard/$1.mp4" "$OUT/$1.mp4"
}

adb install -r "$APK"
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true
adb shell settings put system screen_off_timeout 1800000
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard || true

# 1. A download (dataSync): the user subscribes to a podcast. Its newest episode goes into Up next and downloads, with
# a notification that shows its progress.
adb shell am start -W -n "$PKG/.MainActivity"
sleep 5
record download 180
tap "Discover"
tap "Search podcasts"
type_text "$FEED"
wait_for "$FEED" 20
tap "Subscribe to this feed"
wait_for "Subscribed" 15 || true
# The runner's network downloads an episode in seconds: a slow network keeps the download's notification on screen.
adb emu network speed edge || true
sleep 3
hide_keyboard
tap "Up next"
sleep 4
adb shell cmd statusbar expand-notifications
sleep 8
adb shell cmd statusbar collapse
# Back in the app while the download goes on.
sleep 4
adb shell input keyevent KEYCODE_HOME
sleep 2
adb shell cmd statusbar expand-notifications
sleep 8
adb shell cmd statusbar collapse
adb shell am start -n "$PKG/.MainActivity"
sleep 3
stop download
adb emu network speed full || true

# The episode must be on the phone before it plays: nothing in Up next streams.
for _ in $(seq 1 120); do
  adb shell dumpsys notification --noredact | grep -q "Download:" || break
  sleep 5
done

# 2. Playback (mediaPlayback): the episode plays, the app goes to the home screen, and the player's media controls stay
# in the notification shade and on the lock screen.
record playback 120
tap "Play" 30
sleep 8
adb shell input keyevent KEYCODE_HOME
sleep 3
adb shell cmd statusbar expand-notifications
sleep 10
adb shell cmd statusbar collapse
sleep 2
adb shell input keyevent KEYCODE_SLEEP
sleep 2
adb shell input keyevent KEYCODE_WAKEUP
sleep 8
adb shell wm dismiss-keyguard || true
adb shell am start -n "$PKG/.MainActivity"
sleep 5
stop playback

# 3. A scan (mediaProcessing on Android 15 and later): the app finds the adverts in the downloaded episode on the phone.
# Its notification shows the step and how far it is. The scan waits for its models' first download.
adb shell input keyevent KEYCODE_MEDIA_PAUSE
record scan 150
adb shell am start -n "$PKG/.MainActivity"
sleep 3
tap "Planet Money" 20 || true
sleep 3
tap "Scan for ads" 10 || true
for _ in $(seq 1 60); do
  adb shell dumpsys notification --noredact | grep -q "Scan\|Transcript\|Download" && break
  sleep 2
done
sleep 5
adb shell cmd statusbar expand-notifications
sleep 12
adb shell cmd statusbar collapse
sleep 3
stop scan
ls -la "$OUT"
