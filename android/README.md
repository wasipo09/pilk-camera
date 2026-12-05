# Pilk Camera — X-H1 JPEG importer

Android 10+ local debug build. Starts with a skippable connection guide, available again from the offline contact sheet; all gallery data comes from the camera. No server, account, photo picker, BLE pairing, camera deletion, shutter control or broad storage permission. This is an X-H1-targeted Java port of the legacy Wireless Communication path from libfuji/libpict, **not yet verified on a physical X-H1 or Android phone**. Pinned revisions, adaptations and original licenses are in `assets/licenses/` and ship in the APK.

## On the camera and phone

1. Turn **Resize image for smartphone** OFF in the camera wireless settings. In playback, start **Wireless Communication** (not PC Auto Save or selected-photo transfer).
2. In Android Wi-Fi settings join the camera hotspot and stay connected even if it reports no internet. Leave competing camera apps closed. Open Pilk Camera, tap **Connect**, and approve on the camera. Sockets are bound specifically to Wi-Fi; they do not use the cellular default route.
3. Browse the two-column contact sheet; pages cover 12 camera objects on the active card, so a RAW-only page can be empty. Select JPEGs over one or more pages and tap the amber **Copy selected** button. Leave the app open. The transfer summary reports copied, skipped, failed, and unattempted files. A failed connection stops the batch; reconnect and reselect to retry, not resume at a byte offset.
4. Copies appear in **Pictures/X-H1** as `camera-base-<SHA-256>.jpg`. The original JPEG bytes are copied without re-encoding; thumbnails are never saved as originals. You need phone space for the staging file and the new public copy.

## Integrity and duplicate policy

The app re-fetches object info with the Fuji correct-size session property enabled, checks the selected object's name/date/format, and reads the advertised byte count in bounded `GetPartialObject` requests. It validates JPEG start/end markers, fsyncs the private stage, and computes SHA-256 over every byte. It rehashes candidate **existing** album entries, skipping only a byte-identical copy, not a matching filename or a stale record. Missing or edited local copies can be imported again. Different content under one camera filename gets different destination names. Deduplication covers this installation's accessible imports, not the phone's entire library; identical content must still cross Wi-Fi to establish its digest.

MediaStore insertion is pending until the write, fsync, and readback hash succeed. Published rows aren't overwritten. The digest in the destination name allows recovery if the process exits between publication and recording the URI. Normal errors remove the pending row/stage. Reconnecting removes abandoned app-private stages and, on Android 11+, this app's abandoned pending album rows. On Android 10 unpublished orphans are left to MediaStore expiry. Camera session-mode and gallery negotiation writes are required; there is no card-mutation command.

## Build and test

Use JDK 17, Android platform 35 and Android build-tools 35.0.0; no Gradle, NDK, emulator or online dependency resolution is required. Set `JAVA_HOME` and `ANDROID_HOME` (or `ANDROID_JAR` and `BUILD_TOOLS` for unpacked SDK packages).

```sh
./test.sh
./build.sh
adb install -r build/pilk-camera-debug.apk  # on a connected test phone
```

The build script creates a local debug-only signing key under `build/private/`. Never ship the key. The host regression suite runs the production protocol, staging, and duplicate-decision code against an independent scripted TCP peer and a filesystem-backed test album. It is not a camera capture or an Android MediaStore instrumentation test. The first hardware acceptance test should copy a known card JPEG, compare SHA-256 to a card-reader copy, repeat to verify a skip, delete the phone copy and retry, then interrupt Wi-Fi mid-transfer and check the gallery contains no partial file. Confirm card contents are unchanged.
