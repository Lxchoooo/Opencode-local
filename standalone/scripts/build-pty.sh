#!/usr/bin/env bash
set -euo pipefail
abi=${ANDROID_ABI:-arm64-v8a}
case "$abi" in
  arm64-v8a) target=aarch64-linux-android ;;
  x86_64) target=x86_64-linux-android ;;
  *) exit 2 ;;
esac
APP=$(cd -- "$(dirname -- "$0")/../.." && pwd)
: "${ANDROID_NDK_HOME:?Set NDK r27c path}"
mkdir -p "$APP/app/src/main/jniLibs/$abi"
"$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/${target}33-clang" \
 -shared -fPIC -O2 -Wall -Wextra -Werror -Wl,-z,max-page-size=16384 \
 "$APP/standalone/native/pty.c" -o "$APP/app/src/main/jniLibs/$abi/libocpty.so"
