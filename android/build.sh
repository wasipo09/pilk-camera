#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
: "${JAVA_HOME:?Set JAVA_HOME to JDK 17}"
export PATH="$JAVA_HOME/bin:$PATH"
B=${BUILD_TOOLS:-${ANDROID_HOME:-}/build-tools/35.0.0}; J=${ANDROID_JAR:-${ANDROID_HOME:-}/platforms/android-35/android.jar}
mkdir -p build/{classes,dex,private}; chmod 700 build/private
"$B/aapt2" compile --dir res -o build/resources.zip
"$B/aapt2" link -I "$J" --manifest AndroidManifest.xml --debug-mode -A assets build/resources.zip -o build/base.apk
javac --release 8 -cp "$J" -d build/classes src/dev/pilk/camera/*.java
jar cf build/classes.jar -C build/classes .
"$B/d8" --min-api 29 --lib "$J" --output build/dex build/classes.jar
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)
"$B/zipalign" -f 4 build/unsigned.apk build/aligned.apk
K=${DEBUG_KEYSTORE:-build/private/debug.keystore}; if [ ! -f "$K" ]; then keytool -genkeypair -keystore "$K" -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Android Debug,O=Android,C=US';fi
"$B/apksigner" sign --ks "$K" --ks-pass pass:android --out build/pilk-camera-debug.apk build/aligned.apk
"$B/apksigner" verify --verbose build/pilk-camera-debug.apk
"$B/aapt" dump badging build/pilk-camera-debug.apk
