#!/usr/bin/env bash
# Usage: scripts/build.sh [release|debug]   Needs ANDROID_HOME, an Android NDK and a JDK.
set -euo pipefail
cd "$(dirname "$0")/.."
variant=${1:-release}
version=${VERSION:-$(cat VERSION)}
ndk=${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}}
jar=$(ls "${ANDROID_HOME:?set ANDROID_HOME}"/platforms/android-*/android.jar | sort -V | tail -n 1)
d8=$(ls "$ANDROID_HOME"/build-tools/*/d8 | sort -V | tail -n 1)
clang="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android31-clang++"

work=build/$variant
rm -rf "$work"
mkdir -p "$work/classes" "$work/module/zygisk" build/include dist

# The official Zygisk header, pinned to one commit and checked.
header=build/include/zygisk.hpp
[ -f "$header" ] || curl -fsSL -o "$header" \
  https://raw.githubusercontent.com/topjohnwu/zygisk-module-sample/8ce26128f81baaed0b969aaf7f52f886b61af4ab/module/jni/zygisk.hpp
[ "$(git hash-object "$header")" = 9749755fbc61d167fd2e0a2bd84a7cb63e821c7f ] || { echo "zygisk.hpp checksum mismatch"; exit 1; }

javac -encoding UTF-8 -source 11 -target 11 -Xlint:-options -cp "$jar" -d "$work/classes" java/dev/textstyler/*.java

dex_mode=--release
flags="-Os -Wl,--strip-all"
if [ "$variant" = debug ]; then dex_mode=--debug; flags="-O0 -g -DTS_DEBUG"; fi
"$d8" $dex_mode --min-api 31 --lib "$jar" --output "$work/module" "$work"/classes/dev/textstyler/*.class

"$clang" -std=c++17 $flags -Wall -Wextra -Wno-unused-parameter -shared -fPIC \
  -fno-exceptions -fno-rtti -fno-threadsafe-statics -fvisibility=hidden -nostdlib++ \
  -Wl,-z,max-page-size=16384 -Ibuild/include \
  -o "$work/module/zygisk/arm64-v8a.so" native/module.cpp -llog -landroid

IFS=. read -r major minor patch <<< "${version%%-*}"
cat > "$work/module/module.prop" <<PROP
id=textstyler
name=TextStyler
version=v$version
versionCode=$((major * 10000 + minor * 100 + patch))
author=Saife48
description=Type ||text||;; to format it. Runs inside Gboard via Zygisk, with no APK.
PROP
cp module/*.sh module/config.default.ini README.md "$work/module/"
(cd "$work/module" && zip -qr9 "../../../dist/TextStyler-v$version-$variant.zip" .)
echo "built dist/TextStyler-v$version-$variant.zip"
