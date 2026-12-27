#!/usr/bin/env bash
# The proof run: everything v1.6 claims, exercised on the emulator the caller started.
# The emulator runner executes each line of its `script:` in a separate shell, so this lives in a
# file and is run as one script; that is the only way the variables survive.
#
# Usage: bash scripts/emulator-proof.sh [apk] [evidence-dir]
set -uo pipefail

APK="${1:-app/build/outputs/apk/debug/app-debug.apk}"
OUT="${2:-evidence}"
TEST_APK="${TEST_APK:-app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk}"
SDK="${ANDROID_HOME:-/usr/local/lib/android/sdk}"
BT=$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)
mkdir -p "$OUT"
fail=0

echo "build tools: ${BT:-none}" | tee "$OUT/0-package.txt"
echo "apk: $APK" | tee -a "$OUT/0-package.txt"

adb wait-for-device
adb install -r "$APK" 2>&1 | tee -a "$OUT/0-package.txt"
# The instrumented tests live in their own APK; without it every am instrument call below
# answers "Unable to find instrumentation info" and proves nothing.
adb install -r "$TEST_APK" 2>&1 | tee -a "$OUT/0-package.txt"

PKG=""
if [ -n "$BT" ] && [ -x "$BT/aapt2" ]; then
  PKG=$("$BT/aapt2" dump badging "$APK" 2>/dev/null | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | head -1)
fi
if [ -z "$PKG" ]; then
  PKG=$(adb shell pm list packages 2>/dev/null | tr -d '\r' | sed 's/^package://' | grep -i soulmind | grep -v '\.test' | head -1)
fi
echo "package: $PKG" | tee -a "$OUT/0-package.txt"
if [ -z "$PKG" ]; then echo "no package installed, stopping"; exit 1; fi

RUN="$PKG.test/androidx.test.runner.AndroidJUnitRunner"
adb shell pm list instrumentation | tr -d '\r' | tee "$OUT/instrumentation.txt"
adb shell am start -n "$PKG/com.androidharness.app.MainActivity" >/dev/null 2>&1 || true
sleep 6

run_test() {
  local class="$1" file="$2"
  adb shell am instrument -w -e class "$class" "$RUN" | tee "$file"
  # A proof only counts when the runner says the test passed. A missing runner, a crashed
  # process or an empty output is a failure, not a pass.
  if ! grep -q "^OK (" "$file"; then
    echo "PROOF FAILED (no passing result): $class"
    fail=1
  fi
  if grep -qE "FAILURES!!!|INSTRUMENTATION_FAILED|shortMsg|Process crashed" "$file"; then
    echo "PROOF FAILED: $class"
    fail=1
  fi
}

# 1. With app control off there are no hands.
run_test "com.androidharness.app.agent.AgentProofDeviceTest#appControlIsOffUntilHeTurnsItOn" "$OUT/1-app-control-off.txt"

# 2. App control on. Android does not hand an accessibility service to a process under
# instrumentation, so the screen tools are driven here through the debug-only receiver, from a
# normally running app, exactly as the model would call them.
adb shell settings put secure enabled_accessibility_services "$PKG/com.androidharness.app.access.AppControlService"
adb shell settings put secure accessibility_enabled 1
sleep 6
adb shell dumpsys accessibility | grep -i "$PKG" | head -5 | tee "$OUT/2-accessibility-enabled.txt"
adb shell am start -n "$PKG/com.androidharness.app.MainActivity" >/dev/null 2>&1 || true
sleep 6
adb shell am start -a android.settings.SETTINGS >/dev/null 2>&1 || true
sleep 4
proof() { adb shell am broadcast -a com.soultechnologies.soulmind.PROOF -p "$PKG" "$@" >/dev/null 2>&1; sleep 2; }
read_proof() { adb exec-out run-as "$PKG" cat "files/proof-$1.txt" 2>/dev/null; }

proof --es cmd read
read_proof read | tee "$OUT/2-app-control-read.txt"
grep -q "^ok=true" "$OUT/2-app-control-read.txt" || { echo "PROOF FAILED: reading another app's screen"; fail=1; }
grep -qi "com.android.settings" "$OUT/2-app-control-read.txt" || { echo "PROOF FAILED: the read did not see Settings"; fail=1; }

FIELD=$(grep -P "\tfield\t" "$OUT/2-app-control-read.txt" | head -1 | cut -f1)
if [ -z "$FIELD" ]; then
  SEARCH=$(grep -iE "search|بحث" "$OUT/2-app-control-read.txt" | head -1 | cut -f1)
  if [ -n "$SEARCH" ]; then
    proof --es cmd tap --es index "$SEARCH"
    sleep 2
    proof --es cmd read
    read_proof read > "$OUT/2-app-control-read2.txt"
    FIELD=$(grep -P "\tfield\t" "$OUT/2-app-control-read2.txt" | head -1 | cut -f1)
  fi
fi
if [ -n "$FIELD" ]; then
  proof --es cmd tap --es index "$FIELD"
  proof --es cmd type --es index "$FIELD" --es text wifi
  sleep 2
  proof --es cmd read
  read_proof read > "$OUT/2-app-control-typed.txt"
  adb exec-out screencap -p > "$OUT/2-app-control-typed.png" || true
  grep -qi "wifi" "$OUT/2-app-control-typed.txt" || { echo "PROOF FAILED: typed text did not reach the field"; fail=1; }
else
  echo "PROOF FAILED: no text field found in Settings to type into"; fail=1
fi

# The stop square: it appears while the tools work, one tap ends it, and every later action refuses.
proof --es cmd stop
read_proof stop | tee "$OUT/2b-app-control-stop.txt"
grep -q "stopped=true" "$OUT/2b-app-control-stop.txt" || { echo "PROOF FAILED: stop did not take"; fail=1; }
proof --es cmd read
read_proof read > "$OUT/2b-app-control-after-stop.txt"
grep -q "^ok=false" "$OUT/2b-app-control-after-stop.txt" || { echo "PROOF FAILED: a tool still ran after stop"; fail=1; }
grep -qi "stop" "$OUT/2b-app-control-after-stop.txt" || { echo "PROOF FAILED: the refusal does not mention the stop"; fail=1; }
adb exec-out screencap -p > "$OUT/2c-after-stop.png" || true
# A stop stays stopped until he lifts it; lifting it puts the hands back.
proof --es cmd resume
read_proof resume | tee "$OUT/2d-app-control-resumed.txt"
grep -q "stopped=false" "$OUT/2d-app-control-resumed.txt" || { echo "PROOF FAILED: the stop did not lift"; fail=1; }
proof --es cmd read
read_proof read > "$OUT/2e-after-resume.txt"
grep -q "^ok=true" "$OUT/2e-after-resume.txt" || { echo "PROOF FAILED: the tools did not work again after lifting the stop"; fail=1; }

# 3. A reminder scheduled, then the app process killed outright.
adb root >/dev/null 2>&1 || true
sleep 4
adb wait-for-device
run_test "com.androidharness.app.agent.AgentProofDeviceTest#schedulesAReminderThatOutlivesTheProcess" "$OUT/3-reminder-scheduled.txt"
run_test "com.androidharness.app.agent.AgentProofDeviceTest#schedulesAReminderForAfterAReboot" "$OUT/3b-reminder-for-reboot.txt"
adb shell dumpsys alarm | grep -i "$PKG" | head -20 | tee "$OUT/3c-alarms-set.txt"
PID=$(adb shell pidof "$PKG" | tr -d '\r')
echo "pid before kill: $PID" | tee "$OUT/3d-process-killed.txt"
adb shell kill -9 "$PID" || true
sleep 5
echo "pid after kill: $(adb shell pidof "$PKG" | tr -d '\r')" | tee -a "$OUT/3d-process-killed.txt"
sleep 130
run_test "com.androidharness.app.agent.AgentProofDeviceTest#theReminderFiredWhileTheAppWasDead" "$OUT/4-reminder-fired-app-dead.txt"
adb shell cmd statusbar expand-notifications || true
sleep 3
adb exec-out screencap -p > "$OUT/4b-reminder-notification.png" || true
adb shell cmd statusbar collapse || true

# 4. Reboot: the alarm is restored from disk and still fires.
adb reboot
adb wait-for-device
for i in $(seq 1 60); do
  [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && break
  sleep 5
done
sleep 100
run_test "com.androidharness.app.agent.AgentProofDeviceTest#theReminderFiredAfterAReboot" "$OUT/5-reminder-after-reboot.txt"

# 5. A memory written, the process killed, then read back and deleted in a fresh process.
run_test "com.androidharness.app.agent.AgentProofDeviceTest#writesAMemoryThatOutlivesTheProcess" "$OUT/6-memory-written.txt"
adb root >/dev/null 2>&1 || true
sleep 4
adb wait-for-device
PID=$(adb shell pidof "$PKG" | tr -d '\r')
adb shell kill -9 "$PID" || true
sleep 4
echo "pid after kill: $(adb shell pidof "$PKG" | tr -d '\r')" | tee "$OUT/6b-process-killed.txt"
run_test "com.androidharness.app.agent.AgentProofDeviceTest#readsAndDeletesThatMemoryInAFreshProcess" "$OUT/7-memory-after-kill.txt"

# 6. What he sees: the memory screen and the app control entry.
adb shell am start -n "$PKG/com.androidharness.app.MainActivity" --es telegram_settings memory >/dev/null 2>&1 || true
sleep 8
adb exec-out screencap -p > "$OUT/8-memory-screen.png" || true
adb shell am start -n "$PKG/com.androidharness.app.MainActivity" --es telegram_settings appcontrol >/dev/null 2>&1 || true
sleep 8
adb exec-out screencap -p > "$OUT/9-app-control-entry.png" || true

for f in proof-app-control-read.txt proof-app-control-typed.txt proof-reminder-alarm.txt proof-reminder-notification.txt proof-stop.txt; do
  adb exec-out run-as "$PKG" cat "files/$f" > "$OUT/$f" 2>/dev/null || true
done
for p in proof-app-control-typed.png proof-reminder-fired.png proof-app-control-stop-visible.png; do
  adb pull "/sdcard/Android/data/$PKG/files/$p" "$OUT/" >/dev/null 2>&1 || true
done
adb logcat -d > "$OUT/logcat.txt" || true

ls -l "$OUT"
if [ "$fail" = "0" ]; then echo "ALL PROOFS PASSED"; else echo "SOME PROOFS FAILED"; fi
exit "$fail"
