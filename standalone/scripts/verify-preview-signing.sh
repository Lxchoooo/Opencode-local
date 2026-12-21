#!/usr/bin/env bash
set -euo pipefail

apk=${1:?Provide the signed ARM64 preview APK}
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
apksigner=${APKSIGNER:-"${sdk:?Set ANDROID_HOME or APKSIGNER}/build-tools/36.0.0/apksigner"}
expected=3ceaf4d0d00cce5a4ed7d0ed8bf81d50b68b419e0b2e63bd192c6a26b69cd47f
report=$("$apksigner" verify --verbose --print-certs "$apk")
[[ $(grep '^Number of signers:' <<<"$report") == 'Number of signers: 1' ]]
grep -Eq '^Verified using v2 scheme( \(APK Signature Scheme v2\))?: true$' <<<"$report"
[[ $(grep -c ' certificate SHA-256 digest:' <<<"$report") == 1 ]]
certificate=$(sed -En 's/^(Signer #1|V2 Signer:) certificate SHA-256 digest: ([a-f0-9]{64})$/\2/p' <<<"$report")
if [[ "$certificate" != "$expected" ]]; then
    printf '%s\n' 'The APK does not use the existing OpenCode Local preview certificate.' >&2
    exit 1
fi
