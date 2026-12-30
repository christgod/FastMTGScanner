# Fast MTG Scanner

Android app that recognises Magic: The Gathering cards from the live camera. Lay cards under the
phone one after another; they are counted automatically, without pressing anything.

- Works offline; the app has no internet permission
- Reads cards in English, German, French, Italian, Spanish, Portuguese, Japanese, Chinese and Korean,
  and newer Russian ones. Lists use English names and keep the language of each card
- Cards may lie in any direction
- Several lists; send them to Moxfield or Archidekt, copy or share them as text and CSV
- Deleted lists wait in the graveyard until you restore or exile them

## Install

Download the APK from the [latest release](../../releases/latest) and open it on the phone (Android 8
or newer, 64-bit). Android asks to allow installs from this source.

The app recognises card names, not the exact edition.

## Build and install

    export JAVA_HOME=~/.local/share/android-dev/jdk21
    ./gradlew :app:testReleaseUnitTest :app:assembleRelease
    ~/Android/Sdk/platform-tools/adb install -r app/build/outputs/apk/release/Fast-MTG-Scanner-*.apk

## Release a new version

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Build as above and share `app/build/outputs/apk/release/Fast-MTG-Scanner-<version>.apk`.

Release builds need a signing key; without it the APK is unsigned. The key and its password are in `~/.local/share/fast-mtg-scanner-signing/`. Back that folder
up and keep it private: updates only install if they are signed with the same key.

## Update card names (new sets)

    python3 tools/build_index.py      # downloads ~220 MB from Scryfall, then rebuild the app

## How it works

- `CardReader` (Scanner.kt): ML Kit text recognition, one recogniser per script.
- `CardIndex`: fuzzy lookup of printed names in all languages -> English card.
- `Detector`: decides which text lines are card titles, using the type line and layout.
- `Tracker`: counts each physical card once.
- `CardStore`, `Export`, `MainActivity`: named lists, export of one or all lists, UI.

Accuracy check with card images on a connected phone, optionally turned: `tools/phone-test.sh DIR 0 90 180`
(see `SampleImagesTest` for the folder format). It updates the app in place and keeps the lists.

## Limits

- Russian: only cards with set code and "RU" at the bottom (about 2015 on); ML Kit can't read Cyrillic.
- Split cards with two sideways halves are untested.

## Credits

Card names come from [Scryfall](https://scryfall.com). Text recognition: Google ML Kit.

Fast MTG Scanner is unofficial Fan Content permitted under the Fan Content Policy. Not
approved/endorsed by Wizards. Portions of the materials used are property of Wizards of the Coast.
©Wizards of the Coast LLC. The MIT licence covers the code of this project, not the card names.
