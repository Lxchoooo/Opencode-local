#!/usr/bin/env bash
# Stage a verified PIE in the experimental source set only. Never alter main's manifest.
set -euo pipefail
repo="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$repo"
if [[ $# != 1 ]]; then
  echo 'Usage: stage-rust-checkpoint.sh arm64-v8a|x86_64' >&2
  exit 2
fi
abi="$1"
case "$abi" in
  arm64-v8a) rust_target=aarch64-linux-android; cargo_target=AARCH64_LINUX_ANDROID ;;
  x86_64) rust_target=x86_64-linux-android; cargo_target=X86_64_LINUX_ANDROID ;;
  *) echo "Unsupported checkpoint ABI: $abi" >&2; exit 2 ;;
esac
ndk="${OC_CHECKPOINT_NDK:-${ANDROID_HOME:?Set ANDROID_HOME or OC_CHECKPOINT_NDK}/ndk/27.2.12479018}"
ndk_bin="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
linker="$ndk_bin/${rust_target}33-clang"
readelf="$ndk_bin/llvm-readelf"
test -x "$linker"
test -x "$readelf"
export "CARGO_TARGET_${cargo_target}_LINKER=$linker"
export "CARGO_TARGET_${cargo_target}_RUSTFLAGS=-C link-arg=-Wl,-z,max-page-size=16384"
export CARGO_TARGET_DIR="$repo/work/rust-checkpoint-target"
rustup toolchain install 1.98.0 --profile minimal --target "$rust_target"
cargo +1.98.0 build --manifest-path standalone/rust-harness/Cargo.toml --locked --offline --release --target "$rust_target"
bin="$CARGO_TARGET_DIR/$rust_target/release/opencode-rust-harness"
headers="$("$readelf" -h -l -W "$bin")"
grep -Eq 'Type: +DYN' <<< "$headers"
grep -Fq 'Requesting program interpreter: /system/bin/linker64]' <<< "$headers"
python3 -c '
import sys
rows = [line.split() for line in sys.stdin if line.lstrip().startswith("LOAD ")]
if not rows or any(int(row[-1], 16) < 16384 for row in rows):
    raise SystemExit("ELF LOAD alignment below 16 KiB")
' <<< "$headers"
install -Dm0755 "$bin" "work/rust-checkpoint-jni/$abi/libocrustcheckpoint.so"
