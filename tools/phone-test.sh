#!/bin/sh
# Runs SampleImagesTest on the connected phone: tools/phone-test.sh SAMPLE_DIR [ROTATION...]
# Updates the app in place, so scanned lists are kept.
set -e
cd "$(dirname "$0")/.."
A=${ADB:-$HOME/Android/Sdk/platform-tools/adb}
dir=$1; shift
rm -f app/build/outputs/apk/release/*.apk
./gradlew -q :app:assembleRelease :app:assembleReleaseAndroidTest -PsampleDir="$dir"
$A install -r app/build/outputs/apk/release/Fast-MTG-Scanner-*.apk >/dev/null
$A install -r app/build/outputs/apk/androidTest/release/app-release-androidTest.apk >/dev/null
for r in "${@:-0}"; do
    echo "== rotation $r"
    $A logcat -c
    $A shell am instrument -w -e class app.fastmtgscanner.SampleImagesTest -e rotate "$r" \
        app.fastmtgscanner.test/androidx.test.runner.AndroidJUnitRunner | grep -E '^Time|^OK|Error' || true
    $A logcat -d -s SampleTest:I | grep -E 'FAIL|RESULT' | sed 's/.*SampleTest: //'
done
$A uninstall app.fastmtgscanner.test >/dev/null
