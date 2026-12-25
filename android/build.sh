#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
BT=deps/android-15
SDK=deps/android-35/android.jar
WORK=$(mktemp -d "$PWD/out.XXXXXX")
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK"/{classes,dex,lib,assets/licenses}
cp models/*.onnx "$WORK/assets"
cp licenses/* "$WORK/assets/licenses"
for arch in ${ARCHS:-arm64-v8a}; do cp -r "deps/ort/jni/$arch" "$WORK/lib"; done
java -jar deps/ecj.jar -1.8 -proc:none -encoding UTF-8 -cp "$SDK:deps/ort/classes.jar" -d "$WORK/classes" src/br/recovery/*.java
"$BT"/d8 --min-api 29 --lib "$SDK" --output "$WORK/dex" deps/ort/classes.jar $(find "$WORK/classes" -name '*.class')
"$BT"/aapt2 compile --dir src/res -o "$WORK/res.zip"
"$BT"/aapt2 link -o "$WORK/base.apk" --manifest src/AndroidManifest.xml -I "$SDK" "$WORK/res.zip"
cp "$WORK/dex/classes.dex" "$WORK/"
(cd "$WORK"; zip -q -r base.apk assets lib classes.dex)
"$BT"/zipalign -f -p 4 "$WORK/base.apk" "$WORK/aligned.apk"
if [ ! -f private/sign.jks ]; then
  mkdir -p -m 700 private
  openssl rand -hex 24 > private/keypass
  keytool -genkeypair -keystore private/sign.jks -alias recovery -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=Image Recovery" -storepass:file private/keypass -keypass:file private/keypass
fi
dest="${1:-Image_Recovery_5.0_beta01.apk}"
"$BT"/apksigner sign --ks private/sign.jks --ks-pass file:private/keypass --v4-signing-enabled false --out "$dest" "$WORK/aligned.apk"
"$BT"/apksigner verify -v "$dest"
"$BT"/aapt dump badging "$dest" | grep -E 'package:|native-code|sdkVersion|targetSdkVersion'
