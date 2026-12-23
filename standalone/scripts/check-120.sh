#!/usr/bin/env bash
# Pin the public fingerprint independently from the maintainer's signing service.
set -euo pipefail
apk=${1:?Signed production APK required}
expected=${2:?Expected SHA256 of production certificate required}
[[ $expected =~ ^[a-f0-9]{64}$ ]]
[[ $expected != 3ceaf4d0d00cce5a4ed7d0ed8bf81d50b68b419e0b2e63bd192c6a26b69cd47f ]]
[[ $expected != 0bb1419dbb8fe3fdffe41c20edcb7c6f191abac7b14bcc744e63ab090ce5600b ]]
# Standard verification may skip v2 when minSdk is 33 and a v3 block is present.
apksigner verify "$apk"
sign=$(apksigner verify --min-sdk-version 24 --verbose --print-certs "$apk")
[[ $(grep '^Number of signers:' <<<"$sign") == 'Number of signers: 1' ]]
grep -Eq '^Verified using v2 scheme( \(APK Signature Scheme v2\))?: true$' <<<"$sign"
[[ $(grep -c ' certificate SHA-256 digest:' <<<"$sign") == 1 ]]
[[ $(sed -En 's/^(Signer #1|V2 Signer:) certificate SHA-256 digest: ([a-f0-9]{64})$/\2/p' <<<"$sign") == "$expected" ]]
report=$(aapt2 dump badging "$apk")
[[ $(grep '^package:' <<<"$report") == "package: name='ai.opencode.standalone.production' versionCode='102' versionName='1.2.0' "* ]]
[[ $(grep '^native-code:' <<<"$report") == "native-code: 'arm64-v8a'" ]]
[[ $(grep '^launchable-activity:' <<<"$report") == "launchable-activity: name='ai.opencode.app.MainActivity' "* ]]
if grep -q '^application-debuggable' <<<"$report"; then exit 1; fi
unzip -p "$apk" assets/standalone/runtime-arm64-v8a.properties | grep -E '^libcodex[.]so=[0-9a-f]{64}$'
zipalign -c -P 16 4 "$apk"
unzip -tq "$apk"
python3 "$(dirname "$0")/verify-apk-runtime.py" "$apk"
sha256sum "$apk"
