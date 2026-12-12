#!/usr/bin/env bash
set -euo pipefail
APP=$(cd -- "$(dirname -- "$0")/../.." && pwd)
: "${ANDROID_NDK_HOME:?Set NDK r27c path}"
: "${GIT_SOURCE:?Set verified Git v2.52.0 checkout}"
: "${RIPGREP_SOURCE:?Set verified ripgrep 15.1.0 checkout}"
test "$(git -C "$GIT_SOURCE" rev-parse HEAD)" = 9a2fb147f2c61d0cab52c883e7e26f5b7948e3ed
test "$(git -C "$RIPGREP_SOURCE" rev-parse HEAD)" = af60c2de9d85e7f3d81c78601669468cf02dabab
CC_ANDROID="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android33-clang"
AR_ANDROID="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-ar"
make -C "$GIT_SOURCE" -j4 CC="$CC_ANDROID" AR="$AR_ANDROID" CFLAGS='-O2 -fPIE' \
 LDFLAGS='-pie -Wl,-z,max-page-size=16384' NO_PTHREADS=1 NO_CURL=1 NO_OPENSSL=1 \
 NO_GETTEXT=1 NO_EXPAT=1 NO_ICONV=1 NO_TCLTK=1 NO_PERL=1 NO_PYTHON=1 \
 NO_INSTALL_HARDLINKS=1 NO_UNIX_SOCKETS=1 NO_REGEX=1 NO_STRCASESTR=1 git
CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CC_ANDROID" RUSTFLAGS='-C link-arg=-Wl,-z,max-page-size=16384' \
 cargo +1.91.1 build --manifest-path "$RIPGREP_SOURCE/Cargo.toml" --locked --release --target aarch64-linux-android -j4
mkdir -p "$APP/app/src/main/jniLibs/arm64-v8a"
cp "$GIT_SOURCE/git" "$APP/app/src/main/jniLibs/arm64-v8a/libgit.so"
cp "$RIPGREP_SOURCE/target/aarch64-linux-android/release/rg" "$APP/app/src/main/jniLibs/arm64-v8a/librg.so"
"$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" "$APP/app/src/main/jniLibs/arm64-v8a/libgit.so" "$APP/app/src/main/jniLibs/arm64-v8a/librg.so"
