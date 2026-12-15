#!/usr/bin/env python3
import hashlib
import json
from pathlib import Path
import subprocess

root = Path(__file__).resolve().parents[1]
metadata = json.loads(subprocess.check_output(["cargo", "metadata", "--format-version", "1"], cwd=root))
parts = ["OpenCode Local Rust — third-party notices\n", (root.parent / "LICENSE").read_text()]
seen = set()
for package in sorted(metadata["packages"], key=lambda p: (p["name"], p["version"])):
    if package.get("source") is None:
        continue
    parts.append("\n" + package["name"] + " " + package["version"] + "\nDeclared license: " + str(package.get("license")) + "\n")
    directory = Path(package["manifest_path"]).parent
    candidates = [p for p in directory.iterdir() if p.is_file() and p.name.upper().startswith(("LICENSE", "COPYING", "NOTICE"))]
    if package.get("license_file"):
        candidates.append(directory / package["license_file"])
    for path in sorted(set(candidates)):
        if path.stat().st_size > 1024 * 1024:
            raise RuntimeError("Oversized license file: " + str(path))
        data = path.read_text(errors="replace")
        digest = hashlib.sha256(data.encode()).hexdigest()
        if digest in seen:
            parts.append("License text shared with SHA-256 " + digest + "\n")
        else:
            seen.add(digest)
            parts.append("\n" + path.name + " — SHA-256 " + digest + "\n" + data + "\n")
destination = root / "android/app/src/main/assets/third-party-notices.txt"
destination.parent.mkdir(parents=True, exist_ok=True)
destination.write_text("\n".join(parts))
(root / "build-cargo-metadata.json").write_text(json.dumps(metadata, indent=2))
print("Packaged license notices for", len(metadata["packages"]), "packages")
