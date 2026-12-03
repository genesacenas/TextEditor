#!/bin/sh
# Fleet build for TextEditor v1.3 (v1.2 plus the navigation rail).
# Pure framework, no library jars, plain build tools.
# Pipeline: aapt2 -> javac -> d8 -> zipalign -> apksigner.
# minSdk 29 / targetSdk 34, signed with the fleet debug key.
set -e
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-$HOME/android-sdk}
BT="$SDK/build-tools/34.0.0"
JAR="$SDK/platforms/android-34/android.jar"
export PATH="$HOME/workspace/tooling/jdk-17.0.20.1+1/bin:$PATH"
export LANG=C.UTF-8
export _JAVA_OPTIONS=-Xmx1400m
# Reuse the local key when it exists; on a fresh machine (including the
# GitHub runner) mint a debug key instead of copying a local path that
# does not exist there. The keystore never goes into the repo (.gitignore).
if [ ! -f debug.keystore ]; then
  keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
rm -rf build gen
mkdir -p build/classes build/dex gen
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$JAR" --manifest AndroidManifest.xml \
  --min-sdk-version 29 --target-sdk-version 34 \
  --version-code 7 --version-name 1.3 --java gen build/res.zip
javac -encoding UTF-8 -source 8 -target 8 -classpath "$JAR" -d build/classes \
  $(find src gen -name '*.java')
"$BT/d8" --min-api 29 --output build/dex --lib "$JAR" \
  $(find build/classes -name '*.class')
cp build/base.apk build/app.apk
(cd build/dex && zip -q ../app.apk *.dex)
"$BT/zipalign" -f 4 build/app.apk build/aligned.apk
"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android \
  --ks-key-alias androiddebugkey --key-pass pass:android \
  --out texteditor.apk build/aligned.apk
echo "Built texteditor.apk"
