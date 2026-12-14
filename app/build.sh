#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}
if [[ ! -d "$SDK" ]]; then SDK=$HOME/workspace/toolchain/android-sdk; fi
if [[ -z ${JAVA_HOME:-} ]]; then
  for jdk in "$HOME/jdk17" "$HOME/workspace/toolchain/jdk17"; do
    if [[ -x "$jdk/bin/javac" ]]; then export JAVA_HOME=$jdk; break; fi
  done
fi
if [[ -n ${JAVA_HOME:-} ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
BT=$SDK/build-tools/35.0.0
JAR=$SDK/platforms/android-35/android.jar
rm -rf classes out/gen out/res.zip out/unsigned.apk out/aligned.apk
mkdir -p classes out/gen
if [[ ! -f out/debug.keystore ]]; then
  keytool -genkeypair -v -keystore out/debug.keystore -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US"
fi
$BT/aapt2 compile --dir res -o out/res.zip
$BT/aapt2 link -o out/unsigned.apk -I $JAR --manifest AndroidManifest.xml -A assets --java out/gen out/res.zip
javac -encoding UTF-8 -cp $JAR -d classes $(find src out/gen -name '*.java')
$BT/d8 --min-api 26 --lib $JAR --output out $(find classes -name '*.class')
cd out && zip -q unsigned.apk classes.dex && cd ..
$BT/zipalign -f 4 out/unsigned.apk out/aligned.apk
$BT/apksigner sign --ks out/debug.keystore --ks-pass pass:android --key-pass pass:android --out ../WifiChild.apk out/aligned.apk
$BT/apksigner verify --print-certs ../WifiChild.apk
ls -l ../WifiChild.apk
