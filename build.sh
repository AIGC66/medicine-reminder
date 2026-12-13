#!/bin/bash
# 吃药提醒 — 手工编译打包（javac + d8 + aapt2，不用 Gradle）
set -e
export LANG=C.UTF-8 LC_ALL=C.UTF-8
export JAVA_HOME="$HOME/workspace/jdk17"
export PATH="$JAVA_HOME/bin:$PATH"
cd "$(dirname "$0")"
SDK="${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}"
BT="$SDK/build-tools/34.0.0"
PLATFORM_JAR="$SDK/platforms/android-34/android.jar"
OUT="$HOME/workspace/your_files/吃药提醒.apk"
KEYSTORE="build/release.keystore"
# 签名密码放本地 build/keystore.pass（不进仓库）
[ -f build/keystore.pass ] || { mkdir -p build; head -c 18 /dev/urandom | base64 | tr -d '/+=
' > build/keystore.pass; }
STOREPASS="$(cat build/keystore.pass)"
KEYPASS="$STOREPASS"
rm -rf build/gen build/classes build/dex build/compiled.zip build/app-unsigned.apk build/app.apk build/app-aligned.apk
mkdir -p build/gen build/classes build/dex
echo "== 1/6 aapt2 compile =="
"$BT/aapt2" compile --dir res -o build/compiled.zip
echo "== 2/6 aapt2 link =="
"$BT/aapt2" link -o build/app-unsigned.apk --manifest AndroidManifest.xml -I "$PLATFORM_JAR" -R build/compiled.zip --auto-add-overlay --java build/gen
echo "== 3/6 javac =="
find src build/gen -name "*.java" > build/sources.txt
javac -encoding UTF-8 -source 8 -target 8 -nowarn -classpath "$PLATFORM_JAR" -d build/classes @build/sources.txt
echo "== 4/6 d8 =="
"$BT/d8" --min-api 23 --lib "$PLATFORM_JAR" --output build/dex $(find build/classes -name "*.class")
echo "== 5/6 打包+zipalign =="
cp build/app-unsigned.apk build/app.apk
cd build/dex && zip -q ../app.apk classes.dex && cd ../..
# v1.2 小体积版：不再打包语音模型(assets/jniLibs 留在工程里备查，不进 APK)
"$BT/zipalign" -f 4 build/app.apk build/app-aligned.apk
echo "== 6/6 签名 =="
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -noprompt -keystore "$KEYSTORE" -alias medicine -keyalg RSA -keysize 2048 -validity 10000 -storepass "$STOREPASS" -keypass "$KEYPASS" -dname "CN=nih, OU=medicine-reminder, O=nih, C=CN"
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "pass:$STOREPASS" --key-pass "pass:$KEYPASS" --out "$OUT" build/app-aligned.apk
rm -f "$OUT.idsig"
echo "== 验证 =="
"$BT/apksigner" verify --verbose "$OUT" | head -6
"$BT/aapt2" dump badging "$OUT" | grep -E "package:|sdkVersion|targetSdkVersion|application-label|uses-permission"
ls -lh "$OUT"
echo "完成：$OUT"
