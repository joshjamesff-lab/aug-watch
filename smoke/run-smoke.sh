#!/usr/bin/env bash
# Run the Phase 4 integration smoke tests on a connected watch (wireless ADB through the NUC is fine).
#   ./smoke/run-smoke.sh            all 8
#   ./smoke/run-smoke.sh 1,2,3      a subset
# Needs the debug build installed:  ./gradlew :wear-launcher:installDebug
set -euo pipefail
TESTS="${1:-1,2,3,4,5,6,7,8}"
PKG=net.marshalwatch.launcher.dev
LOG="smoke-$(date +%Y%m%d-%H%M%S).log"

adb get-state >/dev/null
echo "Granting runtime permissions (ignore errors on older OS levels)"
for p in android.permission.BODY_SENSORS android.permission.health.READ_HEART_RATE \
         android.permission.ACTIVITY_RECOGNITION android.permission.POST_NOTIFICATIONS; do
  adb shell pm grant "$PKG" "$p" 2>/dev/null || true
done
adb shell dumpsys deviceidle whitelist +"$PKG" >/dev/null || true
adb shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow 2>/dev/null || true
adb shell appops set "$PKG" USE_FULL_SCREEN_INTENT allow 2>/dev/null || true

adb logcat -c
adb shell am start -n "$PKG/net.marshalwatch.launcher.smoke.SmokeTestActivity" --es tests "$TESTS" >/dev/null
echo "Running tests $TESTS. Follow prompts on the watch. Log: $LOG"
adb logcat -v time -s MW-SMOKE:V MW-Bridge:V MW-Core:V | tee "$LOG" | while read -r line; do
  case "$line" in
    *" PASS "*)   printf '\033[32m%s\033[0m\n' "$line" ;;
    *" FAIL "*)   printf '\033[31m%s\033[0m\n' "$line" ;;
    *" MANUAL "*) printf '\033[33m%s\033[0m\n' "$line" ;;
    *DONE*)       echo "$line"; pkill -P $$ adb || true; break ;;
    *)            echo "$line" ;;
  esac
done
echo; echo "Summary:"; grep -E " T[1-8] (PASS|FAIL|MANUAL) " "$LOG" | sed -E 's/.*(T[1-8] (PASS|FAIL|MANUAL)).*/\1/' || true
