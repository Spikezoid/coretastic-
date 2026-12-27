#!/bin/bash
# Baut die Test-APK ohne Gradle (Ubuntu: apt install android-sdk-platform-23 aapt dalvik-exchange apksigner zipalign)
set -e
cd "$(dirname "$0")"; rm -rf out; mkdir -p out/gen out/cls
JAR=/usr/lib/android-sdk/platforms/android-23/android.jar
V="--min-sdk-version 24 --target-sdk-version 34 --version-code 1 --version-name 0.1.0"
aapt package -f -m -J out/gen -M AndroidManifest.xml -S res -I $JAR $V
javac -nowarn -source 8 -target 8 -bootclasspath $JAR -encoding UTF-8 -d out/cls $(find src out/gen -name '*.java') 2>&1 | grep -v "^Picked\|warning\|^Note" || true
dalvik-exchange --dex --min-sdk-version=24 --output=out/classes.dex out/cls
aapt package -f -0 arsc -M AndroidManifest.xml -S res -I $JAR $V -F out/u.apk
(cd out && zip -q u.apk classes.dex)
zipalign -f -p 4 out/u.apk out/a.apk
[ -f test.keystore ] || keytool -genkeypair -keystore test.keystore -storepass coretastic -alias test -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Coretastic Test" 2>/dev/null
apksigner sign --ks test.keystore --ks-pass pass:coretastic --min-sdk-version 24 --out out/Coretastic-Test.apk out/a.apk
apksigner verify -v out/Coretastic-Test.apk | grep -v "^Picked" | head -5
