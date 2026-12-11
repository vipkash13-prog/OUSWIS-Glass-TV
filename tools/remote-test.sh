#!/usr/bin/env bash
# Remote test on an Android TV emulator: the OUSWIS home must take focus by itself, the arrows must move it, and
# OK must act. Keys go in with `adb shell input keyevent`, the same path a remote's keys take into the app.
# Like the MECOOL: a fresh install without granted permissions, an update over the previous build, and a restart; in
# each, the first arrow press must move the focus with no Back first.
# Usage: tools/remote-test.sh <apk> [out-dir] [previous-apk]. Exits non-zero on the first failure, printing the
# focused view, the panels and the log.
set -u
APK=$1
OUT=${2:-remote-test-out}
PREV=${3:-}
LOCALE=${4:-}
PKG=io.ouswis.glasstv
HERE=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$OUT"

evidence() { # (each with a limit: with the emulator gone they would wait for ever)
  timeout 30 adb shell dumpsys activity top > "$OUT/activity-top.txt" 2>&1
  timeout 30 adb shell dumpsys window windows > "$OUT/windows.txt" 2>&1
  timeout 30 adb exec-out screencap -p > "$OUT/screen.png" 2>/dev/null
  timeout 60 adb logcat -d > "$OUT/logcat.txt" 2>&1
  echo "--- focused view and its parents ---"
  python3 "$HERE/focus.py" chain < "$OUT/activity-top.txt"
  echo "--- settings panel shown: $(python3 "$HERE/focus.py" visible settingsScrim < "$OUT/activity-top.txt"), all apps shown: $(python3 "$HERE/focus.py" visible allApps < "$OUT/activity-top.txt")"
  echo "--- OUSWIS log lines and crashes ---"
  grep -E 'OUSWIS|Koolest|FATAL EXCEPTION|AndroidRuntime|^\\s+at ' "$OUT/logcat.txt" | head -80
  echo "--- the app's own lines (no keys), the last 40 ---"
  grep -E ' OUSWIS +:|FATAL EXCEPTION' "$OUT/logcat.txt" | tail -40
}
fail() { echo "FAIL: $*"; evidence; exit 1; }
pass() { echo "ok: $*"; }

focus() { adb shell dumpsys activity top | python3 "$HERE/focus.py" focus; }
visible() { adb shell dumpsys activity top | python3 "$HERE/focus.py" visible "$1"; }
rect() { adb shell dumpsys activity top | python3 "$HERE/focus.py" rect "$@"; }
# The focus frame must show on screen: on the focused item (share >= 0.8 of its edges), and not on [2] (<= 0.3).
frame() {
  local what=$1 r; r=$(rect)
  adb exec-out screencap -p > "$OUT/shot.png"
  # (the bottom bar's round icons: their gold ring lies farther out, the circle grown and lifted)
  local wide=""; indock && wide=1
  local on; on=$(RING_WIDE=$wide python3 "$HERE/ring.py" "$OUT/shot.png" $r)
  echo "frame on $what ($r): $on"
  python3 -c "import sys; sys.exit(0 if float('$on') >= 0.8 else 1)" || fail "no visible focus frame on $what (edge share $on)"
  if [ -n "${2:-}" ]; then
    local off; off=$(python3 "$HERE/ring.py" "$OUT/shot.png" ${2})
    echo "frame on the item left before ($2): $off"
    python3 -c "import sys; sys.exit(0 if float('$off') <= 0.3 else 1)" || fail "the frame stays on the item focus left (edge share $off)"
  fi
  pass "focus frame visible on $what"
}
key() {
  adb shell input keyevent "$1"; sleep 1.2
  case "$(focus)" in dashRowScroll*|dashDock*|dashMatches*|dashHero\ *|dashRow\ *|NONE) fail "after $1 the focus is on $(focus), which does nothing" ;; esac
}
alive() { adb shell pidof $PKG > /dev/null || fail "the app is no longer running after $1 (crash?)"; }

waitboot() {
  adb wait-for-device
  for i in $(seq 1 120); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break; sleep 3; done
  sleep 20
}

start() { adb shell am start -W -n $PKG/dev.koolest.MainActivity > /dev/null || fail "start"; }

# The emulator has dropped off mid-test (adb: device offline): what the guest said before it went, in the job's log
# (its crashes, the system's warnings about memory, a dying system_server), and its free memory and the app's every
# 30 s. Both stop with the script.
( while :; do adb wait-for-device; adb logcat -T 1 -b crash -b system -b main -v brief '*:W' 2>/dev/null \
    | grep --line-buffered -iE 'FATAL|lowmemory|lmkd|watchdog|OutOfMemory|has died|surfaceflinger|system_server|Out of memory|kgsl|gralloc' \
    | sed -u 's/^/guest: /'; sleep 2; done ) &
GUESTLOG=$!
( while sleep 30; do echo "mem: $(timeout 10 adb shell grep MemAvailable /proc/meminfo 2>/dev/null | tr -s ' ' | tr -d '\r')  app: $(timeout 15 adb shell dumpsys meminfo $PKG 2>/dev/null | grep -m1 'TOTAL PSS' | tr -s ' ' | tr -d '\r')"; done ) &
MEMLOG=$!
trap 'kill $GUESTLOG $MEMLOG 2>/dev/null; pkill -P $GUESTLOG 2>/dev/null; pkill -P $MEMLOG 2>/dev/null' EXIT
# The bottom bar, and its first tile OUSWIS, which opens the sections (the design has no section bar).
indock() { adb shell dumpsys activity top | python3 "$HERE/focus.py" chain | grep -q '^  dashDock '; }
tomenu() {
  for i in $(seq 1 18); do indock && break; adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 0.6; done
  for i in $(seq 1 12); do case "$(focus)" in dashMenu*) break ;; esac; adb shell input keyevent KEYCODE_DPAD_LEFT; sleep 0.6; done
  case "$(focus)" in dashMenu*) ;; *) fail "the OUSWIS tile cannot be reached ($(focus))" ;; esac
}
# OUSWIS → the section on row $1 (0 الرئيسية, 1 الأفلام, 2 المسلسلات, 3 الرياضة, 4 التطبيقات, 5 الإعدادات)
section() {
  tomenu; adb shell input keyevent KEYCODE_DPAD_CENTER; sleep 1.5
  for i in $(seq 1 "$1"); do adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 0.5; done
  adb shell input keyevent KEYCODE_DPAD_CENTER; sleep 2
}
# From where the home starts to a match on the card (the matches card sits above the featured spot, on the right).
gotomatch() {
  for i in 1 2 3 4 5 6 7 8; do
    case "$(focus)" in
      dashMatch*) return 0 ;;
      dashNav*) adb shell input keyevent KEYCODE_DPAD_DOWN ;;
      dashPlay*|dashNext*|dashFirst*|FrameLayout*|ImageView*|dashHero*|LinearLayout*) adb shell input keyevent KEYCODE_DPAD_UP ;;
      *) adb shell input keyevent KEYCODE_DPAD_RIGHT ;;
    esac
    sleep 1
  done
}
# Up or down the card's matches to the one in $mid (dashMatch1 to 3).
tomid() {
  for i in 1 2 3; do
    local f; f=$(focus | cut -d' ' -f1)
    [ "$f" = "$mid" ] && return 0
    case "$f" in dashMatch*) [ "${f#dashMatch}" -lt "${mid#dashMatch}" ] && adb shell input keyevent KEYCODE_DPAD_DOWN || adb shell input keyevent KEYCODE_DPAD_UP ;; *) return 0 ;; esac
    sleep 1
  done
}

# The home as it opens: our window has the keys (no permission window or dialog over it), no panel is open, and the
# very first arrow press moves the focus, with its frame on screen.
opening() {
  local what=$1 win a b
  sleep 15; alive "$what"
  win=$(adb shell dumpsys window | grep -m1 'mCurrentFocus')
  echo "$what: window with the keys: $win"
  case "$win" in *"$PKG/dev.koolest.MainActivity"*) ;; *) fail "$what: another window has the remote's keys ($win)" ;; esac
  [ "$(visible settingsScrim)" = no ] || fail "$what: the settings panel opened by itself"
  [ "$(visible allApps)" = no ] || fail "$what: All apps opened by itself"
  a=$(focus); [ "$a" != NONE ] || fail "$what: nothing has focus"
  # Down, or Up when the focus already stands on the bottom bar (Down has nowhere to go from there)
  case "$a" in dashMenu*) adb shell input keyevent KEYCODE_DPAD_UP ;; *) adb shell input keyevent KEYCODE_DPAD_DOWN ;; esac
  sleep 1.5; alive "$what: first press"
  b=$(focus)
  [ "$b" != NONE ] && [ "$b" != "$a" ] || fail "$what: the first arrow press did not move the focus ($a -> $b)"
  frame "$what: after the first press ($b)"
  pass "$what: the first arrow press moves the focus ($a -> $b), no Back needed"
}

# The TV's language, for this app (Android 13+ per-app language), set again after every install, and checked.
applylocale() {
  [ -n "$LOCALE" ] || return 0
  adb shell cmd locale set-app-locales $PKG --locales "$LOCALE"
  local got; got=$(adb shell cmd locale get-app-locales $PKG | tr -d '\r')
  case "$got" in *"$LOCALE"*) pass "app language: $got" ;; *) fail "could not set the app's language to $LOCALE ($got)" ;; esac
}

# 1. Fresh install, permissions not granted (as installed on the TV).
adb uninstall $PKG > /dev/null 2>&1
adb install "$APK" || fail "install"
applylocale
adb logcat -c
start
opening "fresh install"

# 2. Update over the previous published build.
if [ -n "$PREV" ] && [ -f "$PREV" ]; then
  adb uninstall $PKG > /dev/null 2>&1
  adb install "$PREV" || fail "install of the previous build"
  applylocale
  start; sleep 12
  echo "previous build at start, window with the keys: $(adb shell dumpsys window | grep -m1 'mCurrentFocus')"
  adb shell input keyevent KEYCODE_HOME; sleep 3
  adb install -r "$APK" || fail "update over the previous build"
  start
  opening "update over the previous build"
else
  echo "no previous build given: update check skipped"
fi

# 3. After a restart of the TV.
adb reboot; waitboot
start
opening "after a restart"

# The rest from the featured spot, where reopening puts the focus.
adb logcat -c
start; sleep 4
f0=$(focus)
echo "start focus: $f0"
case "$f0" in dashPlay*|dashNavHome*) pass "focus starts on the featured spot or Home" ;; *) fail "focus starts on $f0, not on the home's first item" ;; esac
frame "the featured spot's button"
r0=$(rect)

# Down, then Up: each must move the focus.
key KEYCODE_DPAD_DOWN; alive DOWN; f1=$(focus); echo "after DOWN: $f1"
[ "$f1" != NONE ] && [ "$f1" != "$f0" ] || fail "DOWN did not move the focus ($f0 -> $f1)"
pass "DOWN moves the focus"
key KEYCODE_DPAD_UP; alive UP; f2=$(focus); echo "after UP: $f2"
[ "$f2" != NONE ] && [ "$f2" != "$f1" ] || fail "UP did not move the focus ($f1 -> $f2)"
pass "UP moves the focus"

# No section bar, as on the design: the bottom bar's first tile, OUSWIS (framed in gold), opens the sections.
tomenu
frame "the OUSWIS tile" "$r0"
# the focused app's whole name under it, and the wave's picture (wave.png)
adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
sleep 1; adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
lb=$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep 'dashDockLabel' | grep -o 'text="[^"]*"' | head -1)
[ -n "$lb" ] || lb=$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep 'class="android.widget.TextView"' | grep -o 'text="OUSWIS"' | head -1)
case "$lb" in 'text="OUSWIS"') pass "the focused app's name shows under it ($lb)" ;; *) echo "dock nodes:"; adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -E 'dashDock|OUSWIS' | head -8; adb shell dumpsys activity top | grep -E 'dashDockLabel|dashWave|dashMenu' | head -5; fail "the focused app's name is not under it ($lb)" ;; esac
adb exec-out screencap -p > "$OUT/wave.png" 2>/dev/null || true
adb shell input keyevent KEYCODE_DPAD_CENTER; sleep 2; alive OK
[ "$(visible settingsScrim)" = yes ] || fail "OK on the OUSWIS tile did not open the sections"
adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
for t in الأفلام المسلسلات الرياضة الإعدادات; do adb shell cat /sdcard/ui.xml | grep -q "text=\"$t\"" || fail "the sections lack «$t»"; done
pass "the OUSWIS tile opens the sections (الأفلام، المسلسلات، الرياضة، الإعدادات)"
adb shell input keyevent KEYCODE_BACK; sleep 1.5
[ "$(visible settingsScrim)" = no ] || fail "BACK did not close the sections"
case "$(focus)" in dashMenu*) pass "BACK closes the sections, focus back on the OUSWIS tile" ;; *) fail "after the sections, focus is on $(focus)" ;; esac
for i in $(seq 1 20); do case "$(focus)" in dashPlay*) break ;; esac; key KEYCODE_DPAD_UP; alive UP; done
case "$(focus)" in dashPlay*) pass "UP from the bottom bar reaches the featured spot" ;; *) fail "UP from the bottom bar never reached the featured spot ($(focus))" ;; esac

# A dock tile: down to the bottom bar.
# (from the matches card Down first walks through its matches, a dozen at most)
for i in $(seq 1 18); do indock && break; key KEYCODE_DPAD_DOWN; alive DOWN; done
indock || fail "Down never reached the bottom bar ($(focus))"
f=$(focus); echo "bottom: $f"
frame "the bottom bar ($f)"
for i in $(seq 1 20); do case "$(focus)" in dashPlay*) break ;; esac; key KEYCODE_DPAD_UP; alive UP; done

# The bottom bar: every app (OUSWIS, the apps, +) a circle of the same size, 95 px.
sizes=$(adb shell dumpsys activity top | python3 "$HERE/focus.py" kids dashDockRow)
echo "bottom bar tiles:"; echo "$sizes"
echo "$sizes" | awk '{split($2,d,"x"); if(NR==1){h=d[2]} if(d[2]!=h)bad=1} END{exit (bad||NR<2)}' || fail "the bottom bar's tiles are not all the same height"
pass "the bottom bar's $(echo "$sizes" | wc -l) tiles are all the same height"
adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
adb shell cat /sdcard/ui.xml | grep -q -e 'content-desc="الأفلام"' -e 'content-desc="المسلسلات"' -e 'content-desc="التطبيقات"' -e 'content-desc="Films"' -e 'content-desc="Series"' \
  && fail "the bottom bar still has the Films, Series or Apps tile (only OUSWIS, the chosen apps and + belong there)" \
  || pass "the bottom bar holds only OUSWIS, the chosen apps and +"
# How smoothly the home drew while the remote walked it (motion on): for the record (an emulator's GPU isn't a TV's).
adb shell dumpsys gfxinfo "$PKG" | grep -E 'Total frames rendered|Janky frames|90th percentile|99th percentile' | sed 's/^/frames: /'

# OUSWIS → الإعدادات opens the settings panel; Back closes it and focus comes back to the home.
section 5; alive OK
[ "$(visible settingsScrim)" = yes ] || fail "OUSWIS → Settings did not open the settings panel"
pass "OUSWIS → Settings opens the settings panel"
# The app is in Arabic on any TV until another language is picked (this emulator's own language is English), and
# Arabic is the language list's first choice: Settings → المظهر → اللغة.
if [ -z "$LOCALE" ]; then
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  # (the panel was opened from the bottom bar: the page has glided up, the cards are above the screen)
  adb shell cat /sdcard/ui.xml | grep -q -e 'text="مواقيت الصلاة"' -e 'text="المظهر"' || fail "the app is not in Arabic on an English TV"
  adb shell cat /sdcard/ui.xml | grep -q 'text="المظهر"' || fail "the settings are not in Arabic on an English TV"
  pass "on an English TV the app shows in Arabic (home and settings)"
  key KEYCODE_DPAD_DOWN; key KEYCODE_DPAD_CENTER; sleep 1   # المظهر
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  adb shell cat /sdcard/ui.xml | grep -q 'text="الحركة في الشاشة الرئيسية"' && pass "Look has the switch for the home's motion («الحركة في الشاشة الرئيسية»)" || fail "Look has no switch for the home's motion"
  key KEYCODE_DPAD_CENTER; sleep 1                          # اللغة
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  langs=$(adb shell cat /sdcard/ui.xml | grep -o 'text="[^"]*"' | grep -e 'العربية' -e 'مثل لغة التلفاز' -e 'English' -e 'Français' -e 'فارسی' | sed 's/text="//; s/"$//' | tr '\n' '|')
  echo "language list: $langs"
  case "$langs" in "العربية|مثل لغة التلفاز|English|Français|فارسی|"*) pass "«العربية» is the language list's first choice" ;;
    *) fail "the language list should start with «العربية»: $langs" ;; esac
  key KEYCODE_BACK; sleep 1; key KEYCODE_BACK; sleep 1
  [ "$(visible settingsScrim)" = yes ] || fail "BACK from the language list closed the settings panel"
  # Settings → الخلفية: the 13 pictures with their names; OK on one puts it behind the home and keeps it
  key KEYCODE_DPAD_DOWN; key KEYCODE_DPAD_CENTER; sleep 2
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  n=0; for t in الأصلية زمرّدي ملكي ليلي ناري رملي "الرخام الملكي" "الموج الأزرق" "الحرير القرمزي" المجرّة الدوّامة الشفق "الليل الذهبي"; do
    adb shell cat /sdcard/ui.xml | grep -q "content-desc=\"$t\"" && n=$((n+1)); done
  [ $n = 13 ] && pass "Settings → الخلفية shows the 13 backgrounds by name" || fail "Settings → الخلفية shows $n of the 13 backgrounds"
  sleep 1; adb exec-out screencap -p > "$OUT/backgrounds.png" 2>/dev/null || true
  key KEYCODE_DPAD_DOWN; key KEYCODE_DPAD_CENTER; sleep 2
  got=$(adb logcat -d -s OUSWIS:I | grep -o 'home bg: .*' | tail -1)
  case "$got" in "home bg: 0 "*|"") fail "OK on another background did not take it ($got)" ;; *) pass "OK on a background takes it at once ($got)" ;; esac
  # kept: the app closed and opened again shows it
  want=$(echo "$got" | sed -n 's/^home bg: \([0-9]*\).*/\1/p')
  adb shell am force-stop $PKG; start; sleep 6
  shown=$(adb logcat -d -s OUSWIS:I | grep -o 'home bg shown: [0-9]*' | tail -1)
  [ "$shown" = "home bg shown: $want" ] && pass "the chosen background is kept after a restart ($shown)" || fail "the chosen background is not kept after a restart (chose $want, $shown)"
  # back to the original for the pictures that follow: Settings → الخلفية, Up, OK
  section 5; key KEYCODE_DPAD_DOWN; key KEYCODE_DPAD_DOWN; key KEYCODE_DPAD_CENTER; sleep 2
  # Every one of the 13 with the arrows, OK on each: along the lines (Left on an Arabic screen goes on), down at a
  # line's end, back along the next (0 1 2 ↓ 5 4 3 ↓ 6 7 8 ↓ 11 10 9 ↓ 12)
  key KEYCODE_DPAD_UP; sleep 1
  picked=""
  for k in "" LEFT LEFT DOWN RIGHT RIGHT DOWN LEFT LEFT DOWN RIGHT RIGHT DOWN; do
    [ -n "$k" ] && { key KEYCODE_DPAD_$k; sleep 0.8; }
    key KEYCODE_DPAD_CENTER; sleep 1.5
    picked="$picked $(adb logcat -d -s OUSWIS:I | grep -o 'home bg: [0-9]*' | tail -1 | grep -o '[0-9]*$')"
  done
  echo "backgrounds picked with the arrows:$picked"
  [ "$(echo $picked | tr ' ' '\n' | sort -un | wc -l)" = 13 ] && pass "the arrows reach and OK picks each of the 13 backgrounds ($picked)" \
    || fail "with the arrows only these backgrounds could be picked:$picked"
  [ "$(focus | cut -d' ' -f1)" != NONE ] || fail "the focus left the backgrounds"
  # the last one, at the bottom, shown whole (a picture for the preview release: backgrounds2.png)
  sleep 1; seen=$(adb logcat -d -s OUSWIS:I | grep -o 'panel shows الليل الذهبي: .*' | tail -1)
  case "$seen" in *": whole "*) pass "the last background shows whole when chosen ($seen)" ;; *) fail "the last background is not shown whole ($seen)" ;; esac
  adb exec-out screencap -p > "$OUT/backgrounds2.png" 2>/dev/null || true
  # back to the original for the pictures that follow: Up to the first line, OK
  for i in 1 2 3 4; do key KEYCODE_DPAD_UP; sleep 0.6; done
  key KEYCODE_DPAD_CENTER; sleep 2
  case "$(adb logcat -d -s OUSWIS:I | grep -o 'home bg: .*' | tail -1)" in "home bg: 0 "*) pass "the original background is back" ;; *) fail "could not go back to the original background ($(adb logcat -d -s OUSWIS:I | grep -o 'home bg: .*' | tail -1))" ;; esac
  key KEYCODE_BACK; sleep 1
fi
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


n=$(adb logcat -d -s OUSWIS-KEY:I | grep -c ' down ')
echo "keys logged by the app: $n"
[ "$n" -ge 10 ] || fail "the app logged only $n key presses"
pass "every key reaching the app is logged"

echo "language: $(adb shell cmd locale get-app-locales $PKG 2>/dev/null | tr -d '\r')"
# The matches must load in this language too (an Arabic TV once sent Arabic digits in the request: HTTP 400).
# A fresh start of the app, so its first load of the matches is in this log.
adb shell am force-stop $PKG; adb logcat -c; start
for i in $(seq 1 18); do m=$(adb logcat -d -s OUSWIS:I | grep -o 'matches: [^ ]*' | tail -1); [ -n "$m" ] && break; sleep 5; done
echo "$m"
case "$m" in "matches: "[0-9]*) pass "matches loaded ($m)" ;; *) fail "matches did not load: ${m:-no answer}" ;; esac

# The built-in player, against a small fake Xtream panel (tools/fake-xtream.py) on this machine (10.0.2.2 from the
# emulator): an Arabic-tagged film and a French one, both a 60 s file with English and Arabic sound and Arabic
# subtitles.
if [ -f test-media.mp4 ]; then
  python3 "$HERE/fake-xtream.py" 8000 test-media.mp4 > "$OUT/fake-xtream.log" 2>&1 &
  FAKE=$!
  sleep 2
  for i in $(adb shell ime list -s | tr -d '\r'); do adb shell ime disable "$i" > /dev/null; done # no on-screen keyboard over the fields
  adb logcat -c
  start; sleep 4
  case "$(focus)" in dashPlay*) ;; *) fail "player test: focus is on $(focus), not the Xtream account button" ;; esac
  adb shell input keyevent KEYCODE_DPAD_CENTER; sleep 2
  [ "$(visible settingsScrim)" = yes ] || fail "the Xtream account page did not open"
  case "$(focus)" in EditText*) ;; *) fail "the server field has no focus ($(focus))" ;; esac
  # Where the on-screen keyboard still shows (it takes the arrows), Back hides it first, as on the TV.
  hideime() { sleep 1; adb shell dumpsys input_method | grep -q 'mInputShown=true' && { adb shell input keyevent KEYCODE_BACK; sleep 1; }; true; }
  xdump() { adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; adb shell cat /sdcard/ui.xml; }
  # 1. Save with the fields empty: no check, a word on what to type, the focus back in the first empty field
  for i in 1 2 3; do adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 0.4; done
  adb shell input keyevent KEYCODE_DPAD_CENTER; sleep 2
  x=$(xdump)
  echo "$x" | grep -qE 'اكتب عنوان الخادم واسم المستخدم وكلمة المرور|Type the server address' && ! echo "$x" | grep -qE 'جارٍ التحقق|Checking' \
    && pass "Save with empty fields asks for all three and checks nothing" || fail "Save with empty fields: no request to fill them, or a check started"
  case "$(focus)" in EditText*) ;; *) fail "after the empty Save the focus is not in a field ($(focus))" ;; esac
  # 2. A server that takes the connection and never answers (port 8998 here): the error itself at 15 s, the
  #    fields kept, «إعادة المحاولة»
  python3 -c 'import socket,time
s=socket.socket(); s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); s.bind(("0.0.0.0", 8998)); s.listen(8); c=[]
while True: c.append(s.accept()[0])' > /dev/null 2>&1 &
  HANG=$!; sleep 1
  adb shell input text "10.0.2.2:8998"; hideime; adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 0.5
  adb shell input text "u"; hideime; adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 0.5
  adb shell input text "p"; hideime; adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 1
  adb shell input keyevent KEYCODE_DPAD_CENTER
  t0=$(date +%s); x=""
  for i in $(seq 1 25); do sleep 1; x=$(xdump); echo "$x" | grep -qE 'الخطأ:|Error:' && break; done
  took=$(( $(date +%s) - t0 ))
  echo "$x" | grep -qE 'الخطأ:|Error:' && [ $took -le 21 ] && pass "a failed check shows its error in ${took}s ($(echo "$x" | grep -oE '(الخطأ|Error):[^"]*' | head -1))" || fail "a failed check showed no error within 21s"
  echo "$x" | grep -q 'text="10.0.2.2:8998"' && pass "the typed server stays in its field after the failure" || fail "the fields were emptied after the failure"
  echo "$x" | grep -qE 'إعادة المحاولة|Retry' && pass "«إعادة المحاولة» is offered" || fail "no «إعادة المحاولة» after the failure"
  # 3. Back while it checks closes the panel
  adb shell input keyevent KEYCODE_DPAD_CENTER; sleep 0.3   # (on «إعادة المحاولة»: checking again)
  adb shell input keyevent KEYCODE_BACK; sleep 1.5
  [ "$(visible settingsScrim)" = no ] && pass "Back while checking closes the panel" || fail "Back while checking did not close the panel"
  kill $HANG 2>/dev/null
  # back to the page, the server corrected (the user name and password are not kept: nothing was saved)
  adb shell input keyevent KEYCODE_DPAD_CENTER; sleep 2   # the home's Xtream account button, still in focus
  [ "$(visible settingsScrim)" = yes ] || { start; sleep 4; adb shell input keyevent KEYCODE_DPAD_CENTER; sleep 2; }
  case "$(focus)" in EditText*) ;; *) fail "the Xtream page has no field in focus again ($(focus))" ;; esac
  adb shell input text "10.0.2.2:8000"; hideime; adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 0.5
  adb shell input text "u"; hideime; adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 0.5
  adb shell input text "p"; hideime; adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 1
  case "$(focus)" in EditText*) fail "could not leave the fields for Save ($(adb shell dumpsys input_method | grep -m1 mInputShown))" ;; esac
  [ "$(visible settingsScrim)" = yes ] || fail "the Xtream page closed while typing"
  adb shell input keyevent KEYCODE_DPAD_CENTER; sleep 6
  for i in 1 2 3 4 5; do [ "$(visible settingsScrim)" = no ] && break; adb shell input keyevent KEYCODE_BACK; sleep 1.5; done
  [ "$(visible settingsScrim)" = no ] || fail "the settings panel did not close"
  case "$(focus)" in dash*|FrameLayout*|LinearLayout*|TextView*) pass "after the panel closed, focus is on the home ($(focus))" ;; *) fail "after the panel closed, focus went to $(focus)" ;; esac
  adb shell dumpsys activity top | python3 "$HERE/focus.py" chain | grep -qE ' flags=[GI]' && fail "focus sits inside a hidden part of the screen"
  h=""
  for i in $(seq 1 20); do h=$(adb logcat -d -s OUSWIS:I | grep -o 'hero: .* (1/[0-9]*)' | head -1); [ -n "$h" ] && break; sleep 3; done # the first featured title (it rotates)
  echo "$h"
  case "$h" in "hero: فيلم عربي "*) pass "Arabic first, shown without its tag ($h)" ;; *) fail "the first featured film should be the Arabic one, untagged: '$h' $(adb logcat -d -s OUSWIS:I | grep xtream | tail -2)" ;; esac
  # the posters' badges, from the panel's own data: the test series had an episode added today
  bd=""; for i in $(seq 1 10); do adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; bd=$(adb shell cat /sdcard/ui.xml | grep -oE 'content-desc="Series Test · [^"]*"' | head -1); [ -n "$bd" ] && break; sleep 2; done
  case "$bd" in *"حلقات جديدة"*|*"New episodes"*) pass "a series with an episode added this week wears «حلقات جديدة» ($bd)" ;; *) fail "the new-episodes badge is missing ($bd)" ;; esac
  adb shell cat /sdcard/ui.xml | grep -qE 'content-desc="AR - فيلم عربي \(2025\) · ' && fail "an old film wears a badge" || pass "an old film wears none"
  # a picture of the home with content, for the preview release (home.png)
  sleep 4; adb exec-out screencap -p > "$OUT/home.png" 2>/dev/null || true
  echo "city: $(adb logcat -d -s OUSWIS:* | grep -o 'city in Arabic.*' | tail -1)"
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  left=$(adb shell cat /sdcard/ui.xml | grep -o 'text="[^"]*\(بعد\|in\) [0-9][^"]*"' | head -1)
  [ -n "$left" ] && pass "the prayer card shows the time left to the coming prayer ($left)" || fail "the prayer card does not show the time left to the coming prayer"
  adb shell cat /sdcard/ui.xml | grep -q 'حلزون' && fail "a Persian-named film is on the home" || pass "no Persian-named film on the home"
  # Down to the posters: the page glides up so the poster in focus shows whole (the home is taller than the screen);
  # a second picture of the home for the preview release (home2.png)
  for i in 1 2 3; do case "$(focus)" in dashFirst*|FrameLayout*|LinearLayout*) case "$(adb shell dumpsys activity top | python3 "$HERE/focus.py" chain)" in *dashRow*) break ;; esac ;; esac; adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 1.2; done
  set -- $(rect)
  [ "${4:-9999}" -le 1080 ] && [ "${2:--1}" -ge 0 ] && pass "a poster in focus shows whole ($*)" || fail "the poster in focus is off the screen ($*)"
  sleep 2; adb exec-out screencap -p > "$OUT/home2.png" 2>/dev/null || true
  # The home at the viewer's pixel positions on 1920 × 1080 (x y right bottom, a pixel either way)
  near() { python3 -c "import sys; a=list(map(int,'$2'.split())); b=list(map(int,'$3'.split())); sys.exit(0 if len(a)==4 and all(abs(x-y)<=2 for x,y in zip(a,b)) else 1)"; }
  for want in "dashWeather|185 155 680 435" "dashPrayer|725 155 1220 435" "dashMatches|1265 155 1760 435" "dashHero|185 465 1760 690" "dashRowScroll|155 695 1765 935"; do
    id=${want%%|*}; r=$(rect "$id")
    near "$id" "$r" "${want#*|}" && pass "$id at ${want#*|}" || fail "$id is at $r, not ${want#*|}"
  done
  set -- $(rect dashDock)
  near dashDock "$*" "155 938 1765 1080" && pass "the bottom bar at $*" || fail "the bottom bar is at $*, not 155 938 1765 1080"

  # Watch now: our player opens at once (no "Open with"), Arabic sound by default.
  start; sleep 3
  case "$(focus)" in dashPlay*) ;; *) fail "the featured spot's Watch now has no focus ($(focus))" ;; esac
  # Right slides the next title into the same frame, Left brings the first back; the focus stays on the card
  # (the titles turn by themselves every 9 s while the focus is elsewhere: the one shown now is the starting point)
  h0=$(adb logcat -d -s OUSWIS:I | grep -o 'hero: .*' | tail -1)
  k=$(echo "$h0" | sed -n 's/.*(\([0-9]*\)\/\([0-9]*\)).*/\1/p'); n=$(echo "$h0" | sed -n 's/.*(\([0-9]*\)\/\([0-9]*\)).*/\2/p')
  [ -n "$k" ] && [ -n "$n" ] || fail "no featured title in the log ($h0)"
  next=$(( k % n + 1 ))
  adb shell input keyevent KEYCODE_DPAD_RIGHT; sleep 1.5
  h2=$(adb logcat -d -s OUSWIS:I | grep -o 'hero: .*' | tail -1)
  case "$h2" in *"($next/$n)"*) ;; *) fail "Right on the featured spot did not bring the next title ($h0 → $h2, not $next/$n)" ;; esac
  case "$(focus)" in dashPlay*) ;; *) fail "after Right the focus left the featured spot ($(focus))" ;; esac
  adb shell input keyevent KEYCODE_DPAD_LEFT; sleep 1.5
  h1=$(adb logcat -d -s OUSWIS:I | grep -o 'hero: .*' | tail -1)
  case "$h1" in *"($k/$n)"*) pass "Right and Left turn the featured titles in the same frame ($h0 → $h2 → $h1)" ;; *) fail "Left did not bring the title before back ($h1, not $k/$n)" ;; esac
  # OK on a series opens its episodes, not the player: turn to a film first
  for i in 1 2 3; do
    case "$(adb logcat -d -s OUSWIS:I | grep -o 'hero: .*' | tail -1)" in *"Series Test"*) adb shell input keyevent KEYCODE_DPAD_RIGHT; sleep 1.5 ;; *) break ;; esac
  done
  r1=$(rect)
  adb shell input keyevent KEYCODE_DPAD_CENTER; sleep 5
  win=$(adb shell dumpsys window | grep -m1 'mCurrentFocus'); echo "after OK: $win"
  case "$win" in *"$PKG/dev.koolest.PlayerActivity"*) pass "OK opens the built-in player directly" ;; *) fail "OK did not open the built-in player ($win)" ;; esac
  for i in $(seq 1 20); do adb logcat -d -s OUSWIS-PLAYER:I | grep -q ' ready' && break; sleep 2; done
  adb logcat -d -s OUSWIS-PLAYER:I | grep -q ' ready' || fail "the player never got ready: $(adb logcat -d -s OUSWIS-PLAYER:I | tail -3) $(tail -3 "$OUT/fake-xtream.log")"
  t=$(adb logcat -d -s OUSWIS-PLAYER:I | grep -o 'tracks: .*' | tail -1); echo "$t"
  case "$t" in *"audio=ar (2)"*"text=off (1)"*) pass "Arabic sound by default, no subtitles needed" ;; *) fail "wrong default tracks: $t" ;; esac
  adb shell input keyevent KEYCODE_DPAD_RIGHT; sleep 2
  sk=$(adb logcat -d -s OUSWIS-PLAYER:I | grep -o 'seek to [0-9]*' | tail -1); echo "RIGHT: $sk"
  [ "${sk#seek to }" -ge 10 ] 2>/dev/null || fail "RIGHT did not go forward ($sk)"
  pass "RIGHT goes forward"
  adb shell input keyevent KEYCODE_DPAD_LEFT; sleep 2
  sb=$(adb logcat -d -s OUSWIS-PLAYER:I | grep -o 'seek to [0-9]*' | tail -1); echo "LEFT: $sb"
  [ "${sb#seek to }" -lt "${sk#seek to }" ] 2>/dev/null || fail "LEFT did not go back ($sk -> $sb)"
  pass "LEFT goes back"
  adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 1.5
  m=$(adb logcat -d -s OUSWIS-PLAYER:I | grep -o 'menu: .*' | tail -1); echo "$m"
  case "$m" in "menu: 2 sound, 1 subtitles") pass "DOWN opens the sound and subtitles menu" ;; *) fail "DOWN: no sound and subtitles menu ($m)" ;; esac
  # Choose English sound: it becomes the default for the next film.
  adb shell input keyevent KEYCODE_DPAD_UP; sleep 0.5; adb shell input keyevent KEYCODE_DPAD_CENTER; sleep 1.5
  k=$(adb logcat -d -s OUSWIS-PLAYER:I | grep -o 'picked .*' | tail -1); echo "$k"
  [ "$k" = "picked sound en" ] || fail "could not pick the English sound ($k)"
  adb shell input keyevent KEYCODE_BACK; sleep 1.5
  case "$(adb shell dumpsys window | grep -m1 'mCurrentFocus')" in *PlayerActivity*) pass "BACK closes the menu first" ;; *) fail "BACK closed the player along with the menu" ;; esac
  adb shell input keyevent KEYCODE_BACK; sleep 3
  case "$(adb shell dumpsys window | grep -m1 'mCurrentFocus')" in *"dev.koolest.MainActivity"*) ;; *) fail "BACK did not leave the player" ;; esac
  [ "$(rect)" = "$r1" ] && case "$(focus)" in dashPlay*) true ;; *) false ;; esac || fail "after the player, focus is on $(focus), not back on Watch now"
  pass "BACK leaves the player with focus back on the same item"

  # A poster in the row: opens in the player with the saved English sound; Back returns to that poster.
  adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 1.5
  for i in 1 2 3; do case "$(focus)" in FrameLayout*|LinearLayout*|dashFirst*) break ;; esac; adb shell input keyevent KEYCODE_DPAD_RIGHT; sleep 1; done
  case "$(focus)" in FrameLayout*|LinearLayout*|dashFirst*) ;; *) fail "no poster in the row got the focus ($(focus))" ;; esac
  r2=$(rect); f2=$(focus)
  adb logcat -c
  adb shell input keyevent KEYCODE_DPAD_CENTER; sleep 5
  case "$(adb shell dumpsys window | grep -m1 'mCurrentFocus')" in *PlayerActivity*) ;; *) fail "OK on a poster did not open the player" ;; esac
  for i in $(seq 1 20); do t=$(adb logcat -d -s OUSWIS-PLAYER:I | grep -o 'tracks: .*' | tail -1); [ -n "$t" ] && break; sleep 2; done
  echo "$t"
  case "$t" in *"audio=en (2)"*) pass "the chosen sound is now the default" ;; *) fail "the chosen sound did not become the default ($t)" ;; esac
  adb shell input keyevent KEYCODE_BACK; sleep 3
  [ "$(focus)" = "$f2" ] && [ "$(rect)" = "$r2" ] || fail "after the player, focus is on $(focus), not back on the poster ($f2)"
  pass "BACK returns to the same poster"

  # A match plays the channel the Arabic match site names for it, found in the subscription, at once; the fake panel
  # stands in for Yallakora: on port 8000 every match is on beIN SPORTS 1 (four copies: the player's qualities), on
  # 8001 no match has a channel (then a line says so, never a list). American, adult and general channels never show.
  sites() { adb logcat -c; adb shell am start -W -n $PKG/dev.koolest.MainActivity --es ouswis_sites "http://10.0.2.2:$1" > /dev/null; sleep 2
    adb logcat -d -s OUSWIS:I | grep -q "channel hints: test pages at http://10.0.2.2:$1" || fail "the app did not take the test's stand-in for the match site ($1)"; }
  tomatch() {
    start; sleep 2
    gotomatch
    case "$(focus)" in dashMatch*) ;; *) fail "RIGHT never reached a match on the card ($(focus))" ;; esac
  }
  openmatch() {
    mid=$(focus | cut -d' ' -f1)
    adb logcat -c
    adb shell input keyevent KEYCODE_DPAD_CENTER
    mo=""
    for i in $(seq 1 40); do
      mo=$(adb logcat -d -s OUSWIS:I | grep -o 'match open: .*' | tail -1); [ -n "$mo" ] && break
      # pressed long before its kickoff: «تبدأ الساعة … على …» and a button that opens it now
      if adb logcat -d -s OUSWIS:I | grep -q 'match early: '; then
        sleep 1; adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
        adb shell cat /sdcard/ui.xml | grep -qE 'تبدأ الساعة [^"]* على [^"]+|Starts at [^"]* on [^"]+' || fail "pressed before its time: no «تبدأ الساعة … على …» ($(adb logcat -d -s OUSWIS:I | grep -o 'match early: .*' | tail -1))"
        [ -n "${early_seen:-}" ] || pass "pressed before its kickoff: «$(adb shell cat /sdcard/ui.xml | grep -oE 'text="(تبدأ الساعة|Starts at)[^"]*"' | head -1 | cut -d'"' -f2)», and a button to open it now"
        early_seen=yes
        adb logcat -c; adb shell input keyevent KEYCODE_DPAD_CENTER
      fi
      sleep 1
    done
    echo "$mo"
    [ -n "$mo" ] || fail "OK on a match found no answer $(adb logcat -d -s OUSWIS:W | tail -3)"
    case "$mo" in *Peacock*|*ESPN*|*XXX*|*"MBC 1"*) fail "a channel the site did not name was offered: $mo" ;; esac
  }
  # What the stand-in site names for a match (by its event id), as the app must find it in the subscription.
  want() { case $(( $1 % 4 )) in
    0|1) echo "site site=beIN SPORTS 1 names=AR| beIN SPORTS 1 HD / beIN SPORTS 1 FHD / AR| beIN SPORTS 1 SD / FR| beIN SPORTS 1 4K" ;;
    2) echo "site site=beIN SPORTS 4 names=AR| beIN SPORTS 4 HD" ;;
    3) echo "site site=ثمانية 1 names=SA| THMANYAH 1 HD" ;; esac; }
  # OK on the focused match: its own channel plays at once; [quality] also switches to FHD in the player; Back returns.
  playmatch() {
    openmatch
    ev=$(echo "$mo" | sed -n 's/.* id=[^ ]*:\([0-9]*\) .*/\1/p'); got=$(echo "$mo" | sed -n 's/.* source=//p')
    [ -n "$ev" ] || fail "no event id in: $mo"
    # (another match at the same time named on the same channel: moved within the network, the log says so)
    if [ "$got" != "$(want $ev)" ]; then
      case "$mo" in *"spread=unsure"*|*"spread=guide"*)
        case "$got" in *"names=AR| beIN SPORTS "*|*"names=beIN SPORTS "*|*"names=SA| THMANYAH"*|*"names=STC: THMANYAH"*|*"names=THMANYAH"*) pass "match $ev shares its time and the site's channel with another: moved within the network (${got#* names=})" ;;
          # (or to its competition's broadcaster in the table, when every channel of the site's shows another match)
          *"names=SPO: STC"*|*"names=STC: STC TV"*|*"names=STARZPLAY"*|*"names=STC: STARZPLAY"*|*"names=M: STARZ"*|*"names=MBC ACTION"*|*"names=SHAHID"*|*"names=F: SHAHID"*)
            pass "match $ev: the site's channel shows another match; its competition's broadcaster opens (${got#* names=})" ;;
          *) fail "match $ev was moved out of its network: $got" ;; esac ;;
        *) fail "match $ev opened \"$got\", the site names \"$(want $ev)\"" ;; esac
    fi
    [ "$(visible settingsScrim)" = no ] || fail "match $ev: a panel opened before the player"
    pass "match $ev opens its own channel: $(echo "$got" | sed -n 's/^site site=\([^=]*\) names=.*/\1/p')"
    sleep 5
    case "$(adb shell dumpsys window | grep -m1 'mCurrentFocus')" in *PlayerActivity*) ;; *) fail "match $ev: the channel did not open in the built-in player" ;; esac
    for i in $(seq 1 20); do adb logcat -d -s OUSWIS-PLAYER:I | grep -q ' ready' && break; sleep 2; done
    adb logcat -d -s OUSWIS-PLAYER:I | grep -q 'live' || fail "the player did not open it as a live channel"
    adb logcat -d -s OUSWIS-PLAYER:I | grep -q ' ready' || fail "the channel never got ready: $(adb logcat -d -s OUSWIS-PLAYER:I | tail -3)"
    if [ "${1:-}" = quality ]; then
      adb shell input keyevent KEYCODE_MENU; sleep 2   # (on a match ▲▼ go through the network's channels; the menu is Menu or OK held)
      adb logcat -d -s OUSWIS-PLAYER:I | grep -q 'menu: 4 qualities' || fail "the menu does not offer the four copies: $(adb logcat -d -s OUSWIS-PLAYER:I | grep menu | tail -1)"
      for i in 1 2 3 4 5 6 7 8; do adb shell input keyevent KEYCODE_DPAD_UP; done
      adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 1; adb shell input keyevent KEYCODE_DPAD_CENTER; sleep 6
      adb logcat -d -s OUSWIS-PLAYER:I | grep -q 'picked quality FHD' || fail "picking FHD did not switch: $(adb logcat -d -s OUSWIS-PLAYER:I | tail -3)"
      [ "$(adb logcat -d -s OUSWIS-PLAYER:I | grep -c ' ready')" -ge 2 ] || fail "after switching to FHD the channel did not get ready again"
      pass "beIN SPORTS 1: one channel, its four copies in the quality list; FHD picked and playing"
      # Up: the network's next channel, named on the bar (beIN SPORTS 1 → 2), and it plays (Back closes the menu first)
      adb shell input keyevent KEYCODE_BACK; sleep 1
      adb shell input keyevent KEYCODE_DPAD_UP; sleep 6
      sw=$(adb logcat -d -s OUSWIS-PLAYER:I | grep -o 'channel: .*' | tail -1)
      case "$sw" in *"2 ("*|*"٢ ("*) pass "Up in the player goes to the network's next channel ($sw)" ;; *) fail "Up in the player did not go to beIN SPORTS 2 ($sw)" ;; esac
      adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 3
      case "$(adb logcat -d -s OUSWIS-PLAYER:I | grep -o 'channel: .*' | tail -1)" in *"1 ("*|*"١ ("*) pass "Down goes back to beIN SPORTS 1" ;; *) fail "Down did not go back to beIN SPORTS 1" ;; esac
    fi
    adb shell input keyevent KEYCODE_BACK; sleep 3
    case "$(adb shell dumpsys window | grep -m1 'mCurrentFocus')" in *"dev.koolest.MainActivity"*) ;; *) fail "BACK did not leave the channel" ;; esac
    case "$(focus)" in "$mid "*) ;; *) fail "after the channel, focus is on $(focus), not the match ($mid)" ;; esac
  }
  sites 8000
  # The Sport tab: every match in a row; one after another, each must open the channel the site names for it.
  start; sleep 2
  section 3   # OUSWIS → الرياضة
  inrow() { adb shell dumpsys activity top | python3 "$HERE/focus.py" chain | grep -q '^  dashRow '; }
  for i in 1 2 3 4 5 6 7 8; do inrow && break; adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 0.7; done
  inrow || fail "the Sport tab's row of matches cannot be reached ($(focus))"
  # a picture of the match row (its glass cards, one in focus) for the preview release (matches.png)
  sleep 3; adb exec-out screencap -p > "$OUT/matches.png" 2>/dev/null || true
  seen=""; quality=""
  for n in 1 2 3 4 5 6 7 8 9 10; do
    playmatch
    # (beIN SPORTS 1 with its four copies; a match moved to another beIN channel, at the same time as one on it, isn't)
    case "$got" in *"names=AR| beIN SPORTS 1 HD / beIN SPORTS 1 FHD / AR| beIN SPORTS 1 SD / FR| beIN SPORTS 1 4K") [ -z "$quality" ] && { playmatch quality; quality=done; } ;; esac
    case " $seen " in *" $(( ev % 4 == 1 ? 0 : ev % 4 )) "*) ;; *) seen="$seen $(( ev % 4 == 1 ? 0 : ev % 4 ))" ;; esac
    [ "$quality" = done ] && [ $(echo $seen | wc -w) -ge 3 ] && break
    # the next match in the row
    # along the row: RIGHT, or LEFT for good once RIGHT goes nowhere (the row runs from the right in Arabic)
    r0=$(rect); adb shell input keyevent KEYCODE_DPAD_${rowdir:-RIGHT}; sleep 1
    if [ "$(rect)" = "$r0" ] && [ "${rowdir:-RIGHT}" = RIGHT ]; then rowdir=LEFT; adb shell input keyevent KEYCODE_DPAD_LEFT; sleep 1; fi
    [ "$(rect)" = "$r0" ] && break
    inrow || break
  done
  [ "$quality" = done ] || fail "no beIN SPORTS 1 match in the row to check the qualities"
  [ $(echo $seen | wc -w) -ge 2 ] || fail "every match opened the same channel; the site names different ones"
  pass "different matches open different channels, each the one the site names ($(echo $seen | wc -w) channels)"

  # The match card on Home: its own channel too.
  tomatch
  pass "a match on the card has the focus ($(focus))"
  # a picture of the card with a match in focus (its frame round whole names) for the preview release (card.png)
  sleep 2; adb exec-out screencap -p > "$OUT/card.png" 2>/dev/null || true
  playmatch
  played=$ev; played_names=$got
  # the card names the channel that carries the match
  chname=$(echo "$got" | sed -n 's/^site site=\([^=]*\) names=.*/\1/p')
  # (or the channel that opens, as the card now writes it: «SA| THMANYAH 1 HD» is THMANYAH 1)
  chalt=$(echo "$got" | sed -n 's/.* names=\([^/]*\).*/\1/p' | sed -E 's/^[A-Z]{2,3}\| ?//; s/ (HD|FHD|SD|4K) *$//')
  [ -n "$chalt" ] || chalt="(no channel name)"
  # (its number not sure, another match at the same time on the same channel: the card writes the network alone)
  case "$mo" in *"spread=unsure"*) chalt=$(echo "$chalt" | sed -E 's/ *[0-9]+$//') ;; esac
  # (a few tries: back from the player, the home may be redrawing its cards)
  named=no
  for i in 1 2 3 4 5; do
    d=$(adb shell uiautomator dump /sdcard/ui.xml 2>&1 | tr -d '\r')
    adb shell cat /sdcard/ui.xml | grep -q -e "text=\"[^\"]*$chname" -e "content-desc=\"[^\"]*$chname" -e "content-desc=\"[^\"]*$chalt\"" && { named=yes; break; }
    sleep 2
  done
  [ $named = yes ] && pass "the match card names its channel ($chname / $chalt)" || {
    echo "dump: $d"; echo "texts with ·: $(adb shell cat /sdcard/ui.xml | grep -o 'text="[^"]*·[^"]*"' | head -6 | tr '\n' ' ')"
    fail "the match card does not name its channel ($chname)"; }
  # Arabic screen (every run now: the app is Arabic by default): the teams as the site writes them
  if true; then
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    adb shell cat /sdcard/ui.xml | grep -q 'content-desc="نادي ' && pass "the teams are shown as the Arabic site writes them" || fail "the card does not show the site's Arabic team names"
  fi
  # After the app is closed and opened again: the same match gives the same channel (the site's answer is kept).
  adb shell am force-stop $PKG; adb logcat -c; start; sleep 3
  for i in $(seq 1 30); do [ "$(visible dashMatch1)" = yes ] && break; sleep 2; done
  [ "$(visible dashMatch1)" = yes ] || fail "no match on the card after a restart"
  for i in $(seq 1 30); do [ "$(visible dashPlay)" = yes ] && break; sleep 2; done
  tomatch
  tomid
  openmatch
  sleep 5
  for i in 1 2 3; do case "$(adb shell dumpsys window | grep -m1 'mCurrentFocus')" in *"dev.koolest.MainActivity"*) [ "$(visible settingsScrim)" = no ] && break ;; esac; adb shell input keyevent KEYCODE_BACK; sleep 2; done
  case "$mo" in *":$played "*) ;; *) fail "after a restart, another match was opened ($mo), not $played" ;; esac
  again=$(echo "$mo" | sed -n 's/.* source=//p')
  ms=$(echo "$mo" | sed -n 's/match open: \([0-9]*\) ms.*/\1/p')
  [ -n "$ms" ] && [ "$ms" -le 300 ] || fail "after a restart, the match's channel was not known ahead (${ms:-?} ms)"
  pass "after a restart, the channel was known ahead: the player opened in $ms ms"
  [ "$again" = "$played_names" ] || fail "match $played gave \"$played_names\", and after a restart \"$again\""
  pass "after a restart, the same match gives the same channel ($again)"

  # The site names no channel: the line says so, nothing plays, no list; Back returns to the match.
  sites 8001
  tomatch
  tomid
  openmatch
  case "$mo" in *"source=none site= names=") ;; *) fail "no channel named, yet: $mo" ;; esac
  sleep 2
  [ "$(visible settingsScrim)" = yes ] || fail "no channel named, but no line saying so"
  case "$(adb shell dumpsys window | grep -m1 'mCurrentFocus')" in *PlayerActivity*) fail "no channel named, yet something plays" ;; esac
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  adb shell cat /sdcard/ui.xml | grep -q -e 'الموقع لم يذكر القناة' -e 'The site did not name the channel' || fail "the reason 'the site did not name the channel' is not on screen"
  pass "no channel named: «الموقع لم يذكر القناة», no list, nothing plays"
  adb shell input keyevent KEYCODE_BACK; sleep 2
  case "$(focus)" in "$mid "*) pass "BACK returns to the same match" ;; *) fail "after the line, focus is on $(focus), not the match ($mid)" ;; esac

  # The site names a channel the subscription lacks: the line names it and says it isn't in the subscription.
  sites 8002
  tomatch
  tomid
  openmatch
  case "$mo" in *"source=none site=AD Sports 7 names=") ;; *) fail "a channel the subscription lacks, yet: $mo" ;; esac
  sleep 2
  case "$(adb shell dumpsys window | grep -m1 'mCurrentFocus')" in *PlayerActivity*) fail "the channel isn't in the subscription, yet something plays" ;; esac
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  adb shell cat /sdcard/ui.xml | grep -q -e 'القناة حسب الموقع: AD Sports 7' -e 'Channel per the site: AD Sports 7' || fail "the line does not name the site's channel"
  adb shell cat /sdcard/ui.xml | grep -q -e 'غير موجودة في اشتراكك' -e 'Not in your subscription' || fail "the line does not say it isn't in the subscription"
  pass "the site's channel isn't in the subscription: «القناة حسب الموقع: AD Sports 7 — غير موجودة في اشتراكك»"
  adb shell input keyevent KEYCODE_BACK; sleep 2
  case "$(focus)" in "$mid "*) pass "BACK returns to the same match" ;; *) fail "after the line, focus is on $(focus), not the match ($mid)" ;; esac

  # Not announced yet, in the Saudi league: its rights holder (ثمانية), marked as expected on the card, plays at once.
  sites 8003
  tomatch
  # (short, in Arabic: «ثمانية ١»; the whole name in its description)
  # (or «ثمانية» alone: Saudi matches at the same time, all on the rights holder, leave its number unsure)
  for i in $(seq 1 20); do adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; adb shell cat /sdcard/ui.xml | grep -qE 'text="ثمانية( ١)?"' && break; sleep 2; done
  adb shell cat /sdcard/ui.xml | grep -qE 'text="ثمانية( ١)?"' && pass "the card names the rights holder, short and in Arabic: «$(adb shell cat /sdcard/ui.xml | grep -oE 'text="ثمانية( ١)?"' | head -1 | cut -d'"' -f2)»" || fail "the card does not name the rights holder as expected"
  tomid
  openmatch
  case "$mo" in *"source=rights site=ثمانية 1 names=SA| THMANYAH 1 HD") ;; *) fail "the Saudi league's rights holder was not used: $mo" ;; esac
  sleep 5
  case "$(adb shell dumpsys window | grep -m1 'mCurrentFocus')" in *PlayerActivity*) pass "channel not announced: the rights holder (ثمانية 1) plays at once" ;; *) fail "the rights holder's channel did not open in the player" ;; esac
  # A live channel whose stream stops (as a panel restarting it at midnight): the player stays and opens it again,
  # never back to the home (the stand-in stream is a 60 s file)
  sleep 70
  case "$(adb shell dumpsys window | grep -m1 'mCurrentFocus')" in *PlayerActivity*) ;; *) fail "the player closed when the live stream stopped" ;; esac
  adb logcat -d -s OUSWIS-PLAYER:I | grep -q 'live ended: reconnecting' && pass "a live stream that stops is opened again; the player stays" || fail "the stopped live stream was not opened again"
  adb shell input keyevent KEYCODE_BACK; sleep 3

  # Not announced, in the Italian league: its rights holder STC TV SPORTS 1, which this panel has only as «SPO: STC 1 ᴿᴬᵂ»
  # (SPORT 4K section), never the heading «##### STARZPLAY SPORT F #####» beside it.
  sites 8004
  tomatch
  tomid
  openmatch
  case "$mo" in *"source=rights site=STC TV SPORTS 1 names=SPO: STC 1 ᴿᴬᵂ"*) pass "an Italian match opens STC's channel «SPO: STC 1 ᴿᴬᵂ», not the heading ($mo)" ;;
    *) fail "the Italian match did not open «SPO: STC 1 ᴿᴬᵂ»: $mo" ;; esac
  case "$mo" in *"#####"*) fail "a section heading was offered as a channel: $mo" ;; esac
  sleep 5
  case "$(adb shell dumpsys window | grep -m1 'mCurrentFocus')" in *PlayerActivity*) pass "the Italian match plays at once" ;; *) fail "the Italian match's channel did not open in the player" ;; esac
  adb shell input keyevent KEYCODE_BACK; sleep 3

  # The six broadcasters of the viewer's table (Settings → OUSWIS → «ناقلو البطولات»), one match each (the stand-in
  # site on 8005, fake-xtream.py's SIX): the table gives the broadcaster, the site the number, the guides have the last
  # word. Each match's check is in the log: the channel that opens, whether its guide confirmed it, what the card
  # writes, and why each other channel was left.
  sites 8005
  start; sleep 3
  for i in $(seq 1 45); do [ "$(adb logcat -d -s OUSWIS:I | grep -oE 'match check: 99000[1-7] ' | sort -u | wc -l)" -ge 7 ] && break; sleep 2; done
  six() { # event id, broadcaster, the copy that must open first, sure (yes/no), what the trace must say (or "")
    l=$(adb logcat -d -s OUSWIS:I | grep -o "match check: $1 .*" | tail -1)
    [ -n "$l" ] || fail "$2: match $1 was never checked ($(adb logcat -d -s OUSWIS:I | grep 'match check' | tail -3))"
    case "$l" in *" sure=$4 "*) ;; *) fail "$2: match $1 should be sure=$4: $l" ;; esac
    case "$l" in *" names=$3"*) ;; *) fail "$2: match $1 did not open «$3»: $l" ;; esac
    [ -z "$5" ] || case "$l" in *"$5"*) ;; *) fail "$2: match $1's check does not say «$5»: $l" ;; esac
    case "$l" in *"names=M: STARZPLAY SPORT "*|*"names=M: STARZPLAY SPORT"|*"#####"*" ✓"*) fail "$2: a section's name opened as a channel: $l" ;; esac
    pass "$2: match $1 opens «$3» (sure=$4)${5:+, its check says «$5»}"
  }
  six 990001 Thmanyah "STC: THMANYAH.2 ᴴᴰ" yes "يعرض غيرها"
  six 990002 "beIN SPORTS" "AR| beIN SPORTS 3 HD" yes ""
  six 990003 STARZPLAY "M: STARZ SPORT A" yes "رياضة أخرى"
  six 990004 "STC TV" "STC: STC TV SPORTS 2 ᴴᴰ" yes ""
  six 990005 "MBC ACTION" "MBC ACTION ᴴᴰ" yes ""
  six 990006 Shahid "F: SHAHID SPORT 1" yes "لا تعمل"
  # no guide names it: the card writes the broadcaster alone, the nearest beIN channel opens
  l=$(adb logcat -d -s OUSWIS:I | grep -o "match check: 990007 .*" | tail -1)
  case "$l" in *" sure=no label=beIN SPORTS source="*" names=AR| beIN SPORTS "*|*" sure=no label=beIN SPORTS source="*" names=beIN SPORTS "*) pass "not confirmed: the card writes «beIN SPORTS» alone and a beIN channel opens (${l#* names=})" ;;
    *) fail "an unconfirmed match: $l" ;; esac
  # the card writes the confirmed channel with its number (the card's own text, as the check logs it: matches still
  # on from the earlier list stay first on the home's card, so the Sport row is looked at too)
  case "$(adb logcat -d -s OUSWIS:I | grep -o 'match check: 990002 .*' | tail -1)" in *" label=beIN SPORTS 3 "*) ;; *) fail "the card's text for the confirmed match is not «beIN SPORTS 3»" ;; esac
  start; sleep 2
  section 3   # OUSWIS → الرياضة
  for i in 1 2 3 4 5 6 7 8; do inrow && break; adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 0.7; done
  named=no
  # along the row to Brighton × Fulham's card (the earlier list's matches still on come first)
  for i in $(seq 1 14); do
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    # (in Arabic the card writes it short: «بي إن سبورت ٣»; the whole name in its description)
    # (any of the confirmed ones: beIN SPORTS 3, THMANYAH 2, SHAHID SPORT 1, STC TV SPORTS 2)
    adb shell cat /sdcard/ui.xml | grep -q -e 'content-desc="[^"]*beIN SPORTS 3"' -e 'text="بي إن سبورت ٣"' -e 'text="ثمانية ٢"' -e 'text="شاهد سبورت ١"' -e 'text="إس تي سي ٢"' && { named=yes; break; }
    r0=$(rect); adb shell input keyevent KEYCODE_DPAD_${rowdir:-RIGHT}; sleep 1
    [ "$(rect)" = "$r0" ] && { adb shell input keyevent KEYCODE_DPAD_LEFT; sleep 1; rowdir=LEFT; }
  done
  [ $named = yes ] && pass "the card writes a confirmed channel with its number ($(adb shell cat /sdcard/ui.xml | grep -oE 'text="(بي إن سبورت ٣|ثمانية ٢|شاهد سبورت ١|إس تي سي ٢)"' | head -2 | tr '\n' ' '))" || fail "the card does not write «beIN SPORTS 3» (its texts: $(adb shell cat /sdcard/ui.xml | grep -oE '(text|content-desc)="[^"]+"' | grep -iE 'bein|سبورت|ثمانية|THMANYAH|نادي' | head -12 | tr '\n' ' '))"
  # and a match on the card plays its own channel at once
  tomatch
  tomid
  openmatch
  ev=$(echo "$mo" | sed -n 's/.* id=[^ ]*:\([0-9]*\) .*/\1/p')
  case "$ev:$mo" in 990001:*"names=STC: THMANYAH.2 ᴴᴰ"*|990002:*"names=AR| beIN SPORTS 3 HD"*|990006:*"names=F: SHAHID SPORT 1"*) ;; 99000*) fail "the card's match did not open its checked channel: $mo" ;; esac
  sleep 5
  case "$(adb shell dumpsys window | grep -m1 'mCurrentFocus')" in *PlayerActivity*) pass "match $ev plays its checked channel at once" ;; *) fail "match $ev's channel did not open in the player" ;; esac
  adb shell input keyevent KEYCODE_BACK; sleep 3

  # The adhan bar (shown at any hour by the test's «ouswis_adhan»): at the top, clear of the cards (they begin at 155)
  adb shell am start -W -n $PKG/dev.koolest.MainActivity --ez ouswis_adhan true > /dev/null; sleep 3
  set -- $(rect dashAdhan)
  [ -n "$4" ] && [ "$4" -le 155 ] && [ "$2" -ge 95 ] && pass "the adhan bar shows at the top, clear of the cards ($*)" || fail "the adhan bar is missing or over the cards ($*)"
  adb exec-out screencap -p > "$OUT/adhan.png" 2>/dev/null || true
  adb shell am start -W -n $PKG/dev.koolest.MainActivity --ez ouswis_adhan false > /dev/null; sleep 1

  # A match whose look-up never answers (the test's «ouswis_stall»): the waiting page gives up after 10 s, with the
  # reason and «إعادة المحاولة»
  adb shell am start -W -n $PKG/dev.koolest.MainActivity --ez ouswis_stall true > /dev/null; sleep 2
  tomatch
  adb logcat -c; adb shell input keyevent KEYCODE_DPAD_CENTER; sleep 4
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  adb shell cat /sdcard/ui.xml | grep -qE 'جارٍ فتح|Opening' && pass "the waiting page shows while the channel is looked up" || fail "no waiting page"
  sleep 9
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  w=$(adb logcat -d -s OUSWIS:I | grep -o 'match wait: .*' | tail -1)
  # (a competition in the table: its broadcaster, never «لم يُعرف الناقل»)
  case "$w" in *"carrier=,"*) ;; *"carrier="?*) adb shell cat /sdcard/ui.xml | grep -q 'لم يُعرف الناقل' && fail "the table names the broadcaster, yet «لم يُعرف الناقل»: $w"
    pass "the waiting page names the table's broadcaster, never «لم يُعرف الناقل» ($w)" ;; esac
  adb shell cat /sdcard/ui.xml | grep -qE 'إعادة المحاولة|Retry' && [ -n "$w" ] && pass "after 10 s the waiting page gives the reason and «إعادة المحاولة» ($w)" \
    || fail "the waiting page did not give up after 10 s ($w)"
  adb shell input keyevent KEYCODE_BACK; sleep 1
  adb shell am start -W -n $PKG/dev.koolest.MainActivity --ez ouswis_stall false > /dev/null; sleep 2
  adb shell am force-stop $PKG; sleep 1

  # A series opened while the subscription's sports channels are still loading (a slow panel: its live list answers
  # 25 s late) shows its episodes within 10 seconds: they're read on their own threads, never queued behind that.
  # (an Arabic screen writes «الحلقة ١», in Arabic digits)
  curl -s "http://127.0.0.1:8000/slow/on" > /dev/null
  adb shell am force-stop $PKG; start
  b=""
  for i in $(seq 1 20); do
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    b=$(adb shell cat /sdcard/ui.xml | grep -oE 'content-desc="Series Test( · [^"]*)?"[^>]*bounds="[^"]*"' | grep -o 'bounds="[^"]*"' | head -1)
    [ -n "$b" ] && break; sleep 1
  done
  [ -n "$b" ] || { curl -s "http://127.0.0.1:8000/slow/off" > /dev/null; fail "the series is not on the home"; }
  set -- $(echo "$b" | grep -o '[0-9]\+')
  t0=$(date +%s); adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
  got=no
  for i in $(seq 1 20); do
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    adb shell cat /sdcard/ui.xml | grep -q 'text="الحلقة [1١]"\|text="Episode 1"' && { got=yes; break; }
    [ $(( $(date +%s) - t0 )) -ge 10 ] && break
    sleep 1
  done
  took=$(( $(date +%s) - t0 ))
  curl -s "http://127.0.0.1:8000/slow/off" > /dev/null
  [ $got = yes ] && [ $took -le 10 ] && pass "a series opened while the sports channels load shows its episodes in ${took} s" \
    || fail "a series opened while the sports channels load showed no episodes within 10 s (${took} s; $(adb shell cat /sdcard/ui.xml | grep -o 'text="[^"]\+"' | head -12 | tr '\n' ' '); $(adb logcat -d -s OUSWIS:I | grep 'series ' | tail -2))"
  adb shell input keyevent KEYCODE_BACK; sleep 2

  # A panel the size of the viewer's (6,000 channels with STC's sections and PPV ones, 20,000 films, 5,000 series, a
  # guide for every channel): for two minutes after a fresh start the app stays up, never freezes, the remote moves
  # the focus, and the posters come.
  curl -s "http://127.0.0.1:8000/big/on" > /dev/null
  adb shell am force-stop $PKG; adb logcat -c; start
  alive=yes; moved=0; tries=0
  for i in $(seq 1 12); do
    sleep 9
    [ -n "$(adb shell pidof $PKG | tr -d '\r')" ] || { alive=no; break; }
    tries=$((tries + 1))
    f1=$(focus); adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 1; f2=$(focus); adb shell input keyevent KEYCODE_DPAD_UP
    [ "$f1" != "$f2" ] && moved=$((moved + 1))
  done
  anr=$(adb logcat -d | grep -c "ANR in $PKG")
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  posters=$(adb shell cat /sdcard/ui.xml | grep -o 'content-desc="[^"]*رقم [0-9]*[^"]*"' | wc -l)
  echo "big panel: alive=$alive, the remote moved the focus $moved of $tries times, ANR $anr, posters $posters"
  adb logcat -d -s OUSWIS:I | grep -E 'xtream:|live:|match channels|hero:' | tail -6
  echo "mem: $(adb shell dumpsys meminfo $PKG 2>/dev/null | grep -m1 'TOTAL PSS' | tr -s ' ')"
  echo "crash file: $(adb shell run-as $PKG cat files/crash-last.txt 2>/dev/null | head -12)"
  curl -s "http://127.0.0.1:8000/big/off" > /dev/null
  [ $alive = yes ] && [ "$anr" = 0 ] && [ $moved -ge $(( tries - 1 )) ] && [ "$posters" -gt 0 ] \
    && pass "a panel the size of the viewer's: up for two minutes, no freeze, the remote answers, the posters come" \
    || fail "with a panel the size of the viewer's: alive=$alive, ANR $anr, remote $moved of $tries, posters $posters"
  adb shell am force-stop $PKG; start; sleep 5
  kill $FAKE 2>/dev/null
else
  echo "no test-media.mp4: player test skipped"
fi

echo "ALL REMOTE CHECKS PASSED"
adb logcat -d > "$OUT/logcat.txt" 2>&1
echo "--- OUSWIS log lines (matches, Xtream, weather) ---"
grep -E 'OUSWIS|Koolest' "$OUT/logcat.txt" | head -60
