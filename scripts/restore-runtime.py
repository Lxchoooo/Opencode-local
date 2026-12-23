"""Restore only the eight native libraries from the original 1.3.0 release."""
import hashlib
import os
from pathlib import Path
import shutil
import sys
import tempfile
import zipfile

root = Path(__file__).resolve().parents[1] / "app/src/main"
manifest = root / "assets/standalone/runtime-arm64-v8a.properties"
libs = dict(line.split("=", 1) for line in manifest.read_text().splitlines())
if len(libs) != 8 or any(Path(n).name != n or not n.endswith(".so") for n in libs):
    sys.exit("Manifesto ARM64 inválido")
dest = root / "jniLibs/arm64-v8a"
dest.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(sys.argv[1]) as archive, tempfile.TemporaryDirectory(dir=dest) as tmp:
    for name, digest in libs.items():
        member = "OpenCode-Local-1.3.0/app/src/main/jniLibs/arm64-v8a/" + name
        staged = Path(tmp) / name
        with archive.open(member) as src, staged.open("wb") as out:
            shutil.copyfileobj(src, out)
        with staged.open("rb") as f:
            if hashlib.file_digest(f, "sha256").hexdigest() != digest:
                sys.exit("SHA-256 inválido para " + name)
    for name in libs:
        os.replace(Path(tmp) / name, dest / name)
print("8 bibliotecas ARM64 verificadas e restauradas")
