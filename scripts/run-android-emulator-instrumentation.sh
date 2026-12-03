#!/usr/bin/env bash

set +e
# Install, then run the runner directly instead of through
# `connectedDebugAndroidTest`. The Gradle task uninstalls the app when it
# finishes, and that removes the app's external files directory -- which
# is where the snapshot harness writes the actual image and the magenta
# diff of a failure. Running the runner by hand keeps the app installed
# long enough to pull the evidence. The same commands work locally; see
# docs/android-testing.md.
mkdir -p app/build/outputs/androidTest-artifacts
log=app/build/outputs/androidTest-artifacts/am-instrument.log
./gradlew --no-daemon --console=plain :app:installDebug :app:installDebugAndroidTest
install_status=$?
if [ "$install_status" -ne 0 ]; then
  exit "$install_status"
fi
if [ -n "${INSTRUMENTATION_CLASSES:-}" ]; then
  adb shell am instrument -w -r -e class "$INSTRUMENTATION_CLASSES" \
    me.shirazu.dshmizar.test/androidx.test.runner.AndroidJUnitRunner 2>&1 | tee "$log"
else
  adb shell am instrument -w -r \
    me.shirazu.dshmizar.test/androidx.test.runner.AndroidJUnitRunner 2>&1 | tee "$log"
fi
# Failure artefacts and (on a record run) the goldens themselves. Pulling
# while the app is still installed is the whole point of this arrangement.
# The other androidTest render classes write their evidence into their own
# directories under the same app files dir; they are collected too, so a
# red run comes back with every picture it produced.
mkdir -p app/build/outputs/androidTest-artifacts
for dir in snapshots screenshots features-shell; do
  adb pull "/sdcard/Android/data/me.shirazu.dshmizar/files/$dir/." \
    "app/build/outputs/androidTest-artifacts/$dir/" || true
done
failures=$(grep -c 'INSTRUMENTATION_STATUS_CODE: -2' "$log")
errors=$(grep -c 'INSTRUMENTATION_STATUS_CODE: -1' "$log")
# `am instrument -w` returns 0 even when assertions failed; the runner's
# own verdict is the only failure signal, so both forms are checked.
broken=$(grep -c '^FAILURES!!!' "$log")
echo "instrumentation: ${failures:-0} failure line(s), ${errors:-0} error line(s), ${broken:-0} FAILURES marker(s)"
if [ "${failures:-0}" -gt 0 ] || [ "${errors:-0}" -gt 0 ] || [ "${broken:-0}" -gt 0 ]; then
  exit 1
fi
exit 0
