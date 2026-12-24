#!/usr/bin/env bash
# Confere identidade, SDK, manifesto, runtime, alinhamento e assinatura v2 de um APK 2.0.0-beta.2.
set -euo pipefail
apk=${1:?Caminho do APK 2.0.0-beta.2 assinado obrigatório}
expected=${2:?SHA-256 do certificado de produção obrigatório}
[[ -f "$apk" && "$expected" =~ ^[a-f0-9]{64}$ ]]
[[ "$expected" != 313e9a6ab6545b3fd9106b5d260e4f338268c60aca1d89b7ccb73ce7bf7e0a3a ]] || { echo "Certificado antigo de produção recusado; a 2.0.0-beta.2 usa chave nova"; exit 1; }
[[ "$expected" != 0bb1419dbb8fe3fdffe41c20edcb7c6f191abac7b14bcc744e63ab090ce5600b ]]
[[ "$expected" != 3ceaf4d0d00cce5a4ed7d0ed8bf81d50b68b419e0b2e63bd192c6a26b69cd47f ]]
[[ "$expected" != 0a7b48fd4a3992594d25a4ba1e62e39d24a0d2f3ce4775f0464f400fcb5c3d2a ]]
export PATH="${ANDROID_HOME:?Defina ANDROID_HOME}/build-tools/36.0.0:${ANDROID_HOME}/cmdline-tools/latest/bin:$PATH"
for tool in apksigner aapt2 zipalign apkanalyzer; do command -v "$tool" >/dev/null || { echo "Ferramenta ausente: $tool"; exit 1; }; done
sign=$(apksigner verify --verbose --print-certs "$apk")
[[ $(grep -c '^Number of signers: 1$' <<<"$sign") == 1 ]]
digests=$(sed -nE 's/^.* certificate SHA-256 digest: ([0-9a-f]{64})$/\1/p' <<<"$sign" | sort -u)
[[ "$digests" == "$expected" ]]
v2=$(apksigner verify --verbose --print-certs --min-sdk-version 24 --max-sdk-version 27 "$apk")
grep -Eq '^Verified using v2 scheme( \(APK Signature Scheme v2\))?: true$' <<<"$v2"
v2digests=$(sed -nE 's/^.* certificate SHA-256 digest: ([0-9a-f]{64})$/\1/p' <<<"$v2" | sort -u)
[[ "$v2digests" == "$expected" ]]
report=$(aapt2 dump badging "$apk")
package_line=$(grep '^package:' <<<"$report")
if [[ "$package_line" == "package: name='ai.opencode.standalone.compat10.v200b2fix2' versionCode='201' versionName='2.0.0-beta.2-android10-fix2' "* ]]; then
  expected_min=29
elif [[ "$package_line" == "package: name='ai.opencode.standalone.shared.v200b2' versionCode='201' versionName='2.0.0-beta.2' "* ]]; then
  expected_min=33
else
  echo "Pacote ou versão inesperados: $package_line"; exit 1
fi
[[ $(grep '^native-code:' <<<"$report") == "native-code: 'arm64-v8a'" ]]
[[ $(grep '^launchable-activity:' <<<"$report") == "launchable-activity: name='ai.opencode.app.MainActivity'"* ]]
! grep -Eq '^application-debuggable' <<<"$report"
min_sdk=$(apkanalyzer manifest min-sdk "$apk")
[[ "$min_sdk" == "$expected_min" ]]
zipalign -c -P 16 4 "$apk"
unzip -tq "$apk" >/dev/null
python3 standalone/scripts/verify-apk-runtime.py "$apk"
echo "OK $package_line minSdk=$min_sdk v2=$expected"
