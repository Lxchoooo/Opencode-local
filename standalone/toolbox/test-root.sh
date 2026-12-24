set -eu
export ANDROID_NDK_HOME="$(ls -d "$ANDROID_HOME"/ndk/* | sort -V | tail -1)"
cd standalone/toolbox
curl --proto '=https' -fsSL --retry 3 https://dl-cdn.alpinelinux.org/alpine/v3.22/releases/x86_64/alpine-minirootfs-3.22.2-x86_64.tar.gz -o alpine.tar.gz
echo "412454ed98025ad9cd910d13f3d448b184e81502baa83180e89f98d0f13674be  alpine.tar.gz" | sha256sum -c -
python3 - <<'PY'
import os,root_image
from pathlib import Path
cc=Path(os.environ['ANDROID_NDK_HOME'])/'toolchains/llvm/prebuilt/linux-x86_64/bin/x86_64-linux-android29-clang'
root_image.compile_root(cc,'alpine.tar.gz',Path('../../linux-test'))
PY
