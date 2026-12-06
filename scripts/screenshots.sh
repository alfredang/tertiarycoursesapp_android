#!/bin/bash
# Google Play phone screenshots (1080x2400) of the real app, signed in as the App Review
# sample account. Needs a booted emulator; installs the debug build. Credentials come from
# APP_REVIEW_EMAIL / APP_REVIEW_PASSWORD in ENV_FILE (default .env, gitignored).
#   ENV_FILE=../../iOS/tertiarycoursesapp/.env scripts/screenshots.sh <out-dir> <emulator-serial>
# Play takes 2-8 phone screenshots: this makes 8, learner view first, then a trainer screen.
set -euo pipefail
cd "$(dirname "$0")/.."
OUT=${1:?out dir}; export ANDROID_SERIAL=${2:?emulator serial}
ADB=${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}
PKG=$(sed -n 's/.*applicationId = "\(.*\)"/\1/p' app/build.gradle.kts | head -1)
ACT=$PKG/com.tertiaryinfotech.tertiarycourses.MainActivity
EMAIL=$(grep '^APP_REVIEW_EMAIL=' "${ENV_FILE:-.env}" | cut -d= -f2)
PW=$(grep '^APP_REVIEW_PASSWORD=' "${ENV_FILE:-.env}" | cut -d= -f2)
mkdir -p "$OUT"
# Only this TC LMS app on the device: another variant left running would show through.
TC_PKGS="com.tertiaryinfotech.tertiarycoursesapp sg.com.tertiarycourses.tertiarycoursesmyapp sg.com.tertiarycourses.tertiarycoursesghapp"
for p in $TC_PKGS; do $ADB uninstall "$p" >/dev/null 2>&1 || true; done
trap '$ADB uninstall "$PKG" >/dev/null 2>&1 || true' EXIT
./gradlew -q :app:installDebug
$ADB shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
# Clean status bar: 9:41, full battery, no notifications.
$ADB shell settings put global sysui_demo_allowed 1
$ADB shell am broadcast -a com.android.systemui.demo -e command enter >/dev/null
$ADB shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 0941 >/dev/null
$ADB shell am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false >/dev/null
$ADB shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false >/dev/null
$ADB shell cmd uimode night no >/dev/null
shot() {  # name, then am-start extras
  local name=$1; shift
  $ADB shell am force-stop "$PKG"
  $ADB shell input keyevent KEYCODE_HOME; sleep 2
  $ADB shell am start -n "$ACT" --es UITEST_THEME light "$@" >/dev/null
  sleep "${WAIT:-12}"
  $ADB exec-out screencap -p > "$OUT/$name.png"
  echo "$name"
}
# adb shell re-parses on the device: quote the value or its | starts a pipe.
SIGN=(--es UITEST_SIGNIN "'$EMAIL|$PW'")
shot 01-classes "${SIGN[@]}" --es VIEW_AS learner --ei START_TAB 0
shot 02-browse "${SIGN[@]}" --es VIEW_AS learner --ei START_TAB 6
shot 03-class-detail "${SIGN[@]}" --es VIEW_AS learner --ei OPEN_RUN_ID 900001
shot 04-feedback "${SIGN[@]}" --es VIEW_AS learner --ei OPEN_RUN_ID 900001 --ez OPEN_SURVEY true
shot 05-calendar "${SIGN[@]}" --es VIEW_AS learner --ei START_TAB 1
shot 06-certificates "${SIGN[@]}" --es VIEW_AS learner --ei START_TAB 2
shot 07-trainer-class "${SIGN[@]}" --es VIEW_AS trainer --ei OPEN_RUN_ID 900005
shot 08-sign-in --ez UITEST_SIGNOUT true
$ADB shell am broadcast -a com.android.systemui.demo -e command exit >/dev/null
# The trap removes this debug build, leaving the emulator as it was.
