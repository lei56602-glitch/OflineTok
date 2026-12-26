#!/usr/bin/env bash
# Fetch the FongMi QuickJS wrapper jar + native libraries from the TV repo.
# The binaries are kept out of this repository and pinned to one TV commit.
set -euo pipefail
TV_SHA="230763ca99d8f99d25f7674d6845210d01cbd397"
BASE="https://raw.githubusercontent.com/lei56602-glitch/TV/${TV_SHA}/quickjs/libs"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "${ROOT}/quickjs/libs" \
         "${ROOT}/quickjs/src/main/jniLibs/arm64-v8a" \
         "${ROOT}/quickjs/src/main/jniLibs/armeabi-v7a"
if [ ! -s "${ROOT}/quickjs/libs/wrapper-java.jar" ]; then
  curl -fsSL -o "${ROOT}/quickjs/libs/wrapper-java.jar" "${BASE}/wrapper-java.jar"
fi
if [ ! -s "${ROOT}/quickjs/src/main/jniLibs/arm64-v8a/libquickjs-wrapper.so" ] || \
   [ ! -s "${ROOT}/quickjs/src/main/jniLibs/armeabi-v7a/libquickjs-wrapper.so" ]; then
  TMP="$(mktemp -d)"
  curl -fsSL -o "${TMP}/runtime-release.aar" "${BASE}/runtime-release.aar"
  unzip -o -j -q "${TMP}/runtime-release.aar" 'jni/arm64-v8a/libquickjs-wrapper.so' -d "${ROOT}/quickjs/src/main/jniLibs/arm64-v8a"
  unzip -o -j -q "${TMP}/runtime-release.aar" 'jni/armeabi-v7a/libquickjs-wrapper.so' -d "${ROOT}/quickjs/src/main/jniLibs/armeabi-v7a"
  rm -rf "${TMP}"
fi
echo "QuickJS runtime libraries are ready."
