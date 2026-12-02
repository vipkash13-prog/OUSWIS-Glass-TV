#!/usr/bin/env bash
# Remote test on an Android TV emulator: the OUSWIS home must take focus by itself, the arrows must move it, and
# OK must act. Keys go in with `adb shell input keyevent`, the same path a remote's keys take into the app.
# Usage: tools/remote-test.sh <apk> [out-dir]. Exits non-zero on the first failure, leaving the screen, the view
# tree and the log in out-dir.
set -u
APK=$1
OUT=${2:-remote-test-out}
PKG=io.ouswis.glasstv
HERE=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$OUT"

evidence() {
  adb shell dumpsys activity top > "$OUT/activity-top.txt" 2>&1
  adb shell dumpsys window windows > "$OUT/windows.txt" 2>&1
  adb exec-out screencap -p > "$OUT/screen.png" 2>/dev/null
  adb logcat -d > "$OUT/logcat.txt" 2>&1
  echo "--- focused view and its parents ---"
  python3 "$HERE/focus.py" chain < "$OUT/activity-top.txt"
  echo "--- settings panel shown: $(python3 "$HERE/focus.py" visible settingsScrim < "$OUT/activity-top.txt"), all apps shown: $(python3 "$HERE/focus.py" visible allApps < "$OUT/activity-top.txt")"
  echo "--- OUSWIS log lines and crashes ---"
  grep -E 'OUSWIS|Koolest|FATAL EXCEPTION|AndroidRuntime|^\\s+at ' "$OUT/logcat.txt" | head -80
}
fail() { echo "FAIL: $*"; evidence; exit 1; }
pass() { echo "ok: $*"; }

focus() { adb shell dumpsys activity top | python3 "$HERE/focus.py" focus; }
visible() { adb shell dumpsys activity top | python3 "$HERE/focus.py" visible "$1"; }
key() {
  adb shell input keyevent "$1"; sleep 1.2
  case "$(focus)" in dashRowScroll*|dashDock*|dashMatches*|dashHero\ *|dashRow\ *|NONE) fail "after $1 the focus is on $(focus), which does nothing" ;; esac
}
alive() { adb shell pidof $PKG > /dev/null || fail "the app is no longer running after $1 (crash?)"; }

adb install -r -g "$APK" || fail "install"
adb logcat -c
adb shell am start -W -n $PKG/dev.koolest.MainActivity || fail "start"
sleep 15
alive "start"

[ "$(visible settingsScrim)" = no ] || fail "the settings panel is open by itself at start (it takes the remote's focus)"
pass "no panel over the home at start"
f0=$(focus)
echo "start focus: $f0"
[ "$f0" != NONE ] || fail "nothing has focus when the home opens"
case "$f0" in dashPlay*|dashNavHome*) pass "focus starts on the featured spot or Home" ;; *) fail "focus starts on $f0, not on the home's first item" ;; esac

# Down, then Up: each must move the focus.
key KEYCODE_DPAD_DOWN; alive DOWN; f1=$(focus); echo "after DOWN: $f1"
[ "$f1" != NONE ] && [ "$f1" != "$f0" ] || fail "DOWN did not move the focus ($f0 -> $f1)"
pass "DOWN moves the focus"
key KEYCODE_DPAD_UP; alive UP; f2=$(focus); echo "after UP: $f2"
[ "$f2" != NONE ] && [ "$f2" != "$f1" ] || fail "UP did not move the focus ($f1 -> $f2)"
pass "UP moves the focus"

# Up to the top bar.
for i in 1 2 3 4 5; do case "$(focus)" in dashNav*) break ;; esac; key KEYCODE_DPAD_UP; alive UP; done
f=$(focus); echo "top bar: $f"
case "$f" in dashNav*) pass "UP reaches the top bar" ;; *) fail "UP never reached the top bar ($f)" ;; esac

# Left to the start of the sections, then Right one step: Films.
for i in 1 2 3 4 5 6 7; do case "$(focus)" in dashNavHome*) break ;; esac; key KEYCODE_DPAD_LEFT; alive LEFT; done
case "$(focus)" in dashNavHome*) pass "LEFT moves along the top bar" ;; *) fail "LEFT never reached Home ($(focus))" ;; esac
key KEYCODE_DPAD_RIGHT; alive RIGHT
case "$(focus)" in dashNavMovies*) pass "RIGHT moves along the top bar" ;; *) fail "RIGHT from Home went to $(focus), not Films" ;; esac

# OK on Settings opens the settings panel; Back closes it and focus comes back to the home.
for i in 1 2 3 4 5 6; do case "$(focus)" in dashNavSettings*) break ;; esac; key KEYCODE_DPAD_RIGHT; alive RIGHT; done
case "$(focus)" in dashNavSettings*) ;; *) fail "RIGHT never reached Settings ($(focus))" ;; esac
key KEYCODE_DPAD_CENTER; alive OK
[ "$(visible settingsScrim)" = yes ] || fail "OK on Settings did not open the settings panel"
pass "OK opens Settings"
key KEYCODE_BACK; alive BACK
[ "$(visible settingsScrim)" = no ] || fail "BACK did not close the settings panel"
f=$(focus); [ "$f" != NONE ] || fail "focus was lost after closing the settings"
pass "BACK closes Settings, focus back on $f"

# A minute on the featured spot: the home's own refresh must not move the focus away.
adb shell am start -n $PKG/dev.koolest.MainActivity > /dev/null; sleep 3
case "$(focus)" in dashPlay*) ;; *) fail "reopening focused $(focus), not the featured spot's button" ;; esac
sleep 65; alive "a minute's wait"
case "$(focus)" in dashPlay*) pass "focus stays put through the home's refresh" ;; *) fail "the home's refresh moved the focus to $(focus)" ;; esac

# Opening the app again (as the Home button does) brings focus back to the featured spot; OK on its button acts.
adb shell am start -n $PKG/dev.koolest.MainActivity > /dev/null; sleep 3; alive "reopen"
case "$(focus)" in dashPlay*) pass "reopening focuses the featured spot" ;; *) fail "reopening focused $(focus), not the featured spot's button" ;; esac
key KEYCODE_DPAD_CENTER; alive OK
[ "$(visible settingsScrim)" = yes ] || fail "OK on the featured spot's button did nothing"
pass "OK on the featured spot's button acts"
key KEYCODE_BACK

echo "ALL REMOTE CHECKS PASSED"
sleep 20 # let the matches and weather answer, for the log below
adb logcat -d > "$OUT/logcat.txt" 2>&1
echo "--- OUSWIS log lines (matches, Xtream, weather) ---"
grep -E 'OUSWIS|Koolest' "$OUT/logcat.txt" | head -60
