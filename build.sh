#!/usr/bin/env bash
# Requires Android SDK Platform 35 and Build Tools 35.0.0.
set -euo pipefail
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Set ANDROID_HOME}}
jar="$sdk/platforms/android-35/android.jar"
export PATH="$sdk/build-tools/35.0.0:$PATH"
mkdir -p out
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/classes"
aapt2 compile --dir res -o "$tmp/res.zip"
aapt2 link -I "$jar" --manifest AndroidManifest.xml -o "$tmp/app.apk" "$tmp/res.zip"
javac -encoding UTF-8 --release 8 -classpath "$jar" -d "$tmp/classes" src/top/jdyc/pa02/*.java
d8 --min-api 23 --lib "$jar" --output "$tmp" "$tmp"/classes/top/jdyc/pa02/*.class
(cd "$tmp" && zip -q app.apk classes.dex)
zipalign -f 4 "$tmp/app.apk" "$tmp/aligned.apk"
keytool -genkeypair -alias probe -keystore "$tmp/probe.jks" -storepass android -keypass android -keyalg RSA -keysize 3072 -validity 3650 -dname 'CN=PA02 Toolbox Development'
cd out
apksigner sign --ks "$tmp/probe.jks" --ks-pass pass:android --out PA02-Toolbox.apk "$tmp/aligned.apk"
apksigner verify --verbose --print-certs PA02-Toolbox.apk | tee certificate.txt
aapt2 dump badging PA02-Toolbox.apk
sha256sum PA02-Toolbox.apk | tee SHA256SUMS
