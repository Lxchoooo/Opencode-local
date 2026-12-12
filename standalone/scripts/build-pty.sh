#!/usr/bin/env bash
set -euo pipefail
APP=$(cd -- "$(dirname -- "$0")/../.." && pwd)
: "${ANDROID_NDK_HOME:?Set NDK r27c path}"
mkdir -p "$APP/app/src/main/jniLibs/arm64-v8a"
"$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android33-clang" \
 -shared -fPIC -O2 -Wall -Wextra -Werror -Wl,-z,max-page-size=16384 \
 "$APP/standalone/native/pty.c" -o "$APP/app/src/main/jniLibs/arm64-v8a/libocpty.so"
