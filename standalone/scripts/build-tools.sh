#!/usr/bin/env bash
set -euo pipefail
abi=${ANDROID_ABI:-arm64-v8a}
case "$abi" in
  arm64-v8a) target=aarch64-linux-android; cargo_arch=AARCH64 ;;
  x86_64) target=x86_64-linux-android; cargo_arch=X86_64 ;;
  *) exit 2 ;;
esac
APP=$(cd -- "$(dirname -- "$0")/../.." && pwd)
: "${ANDROID_NDK_HOME:?Set NDK r27c path}"
: "${GIT_SOURCE:?Set verified Git v2.52.0 checkout}"
: "${RIPGREP_SOURCE:?Set verified ripgrep 15.1.0 checkout}"
test "$(git -C "$GIT_SOURCE" rev-parse HEAD)" = 9a2fb147f2c61d0cab52c883e7e26f5b7948e3ed
test "$(git -C "$RIPGREP_SOURCE" rev-parse HEAD)" = af60c2de9d85e7f3d81c78601669468cf02dabab
CC_ANDROID="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/${target}33-clang"
AR_ANDROID="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-ar"
make -C "$GIT_SOURCE" -j4 CC="$CC_ANDROID" AR="$AR_ANDROID" CFLAGS='-O2 -fPIE' \
 LDFLAGS='-pie -Wl,-z,max-page-size=16384' NO_PTHREADS=1 NO_CURL=1 NO_OPENSSL=1 \
 NO_GETTEXT=1 NO_EXPAT=1 NO_ICONV=1 NO_TCLTK=1 NO_PERL=1 NO_PYTHON=1 \
 NO_INSTALL_HARDLINKS=1 NO_UNIX_SOCKETS=1 NO_REGEX=1 NO_STRCASESTR=1 git
export "CARGO_TARGET_${cargo_arch}_LINUX_ANDROID_LINKER=$CC_ANDROID"
RUSTFLAGS='-C link-arg=-Wl,-z,max-page-size=16384' \
 cargo +1.91.1 build --manifest-path "$RIPGREP_SOURCE/Cargo.toml" --locked --release --target "$target" -j4
mkdir -p "$APP/app/src/main/jniLibs/$abi"
cp "$GIT_SOURCE/git" "$APP/app/src/main/jniLibs/$abi/libgit.so"
cp "$RIPGREP_SOURCE/target/$target/release/rg" "$APP/app/src/main/jniLibs/$abi/librg.so"
"$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" "$APP/app/src/main/jniLibs/$abi/libgit.so" "$APP/app/src/main/jniLibs/$abi/librg.so"
