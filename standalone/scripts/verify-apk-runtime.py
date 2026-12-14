#!/usr/bin/env python3
import argparse
import hashlib
import re
import struct
import zipfile


MANIFEST = "assets/standalone/runtime-arm64-v8a.properties"
RUNTIME = {
    "libopencode.so", "libocpty.so", "libocspake.so", "libgit.so", "librg.so",
    "libocwgcf.so", "libocwireproxy.so",
}


def verify_elf(library, name):
    header = library.read(64)
    if not header.startswith(b"\x7fELF\x02\x01\x01") or struct.unpack_from("<H", header, 18)[0] != 183:
        raise ValueError(f"Expected a little-endian AArch64 ELF in {name}")
    offset = struct.unpack_from("<Q", header, 32)[0]
    entry_size, count = struct.unpack_from("<HH", header, 54)
    if entry_size != 56 or not 1 <= count <= 128 or not 64 <= offset <= 65536:
        raise ValueError(f"Invalid ELF program header in {name}")
    library.seek(offset)
    load_segment = False
    for _ in range(count):
        kind, _, position, address, _, _, _, alignment = struct.unpack("<IIQQQQQQ", library.read(entry_size))
        if kind == 1:
            load_segment = True
            if alignment < 16384 or (position - address) % 16384 != 0:
                raise ValueError(f"Misaligned ELF load segment in {name}")
    if not load_segment:
        raise ValueError(f"Missing ELF load segments in {name}")


def verify(path):
    with zipfile.ZipFile(path) as apk:
        entries = apk.namelist()
        if entries.count(MANIFEST) != 1 or apk.getinfo(MANIFEST).file_size > 4096:
            raise ValueError("Missing, duplicated or oversized runtime manifest")
        expected = {}
        for entry in apk.read(MANIFEST).decode("ascii").splitlines():
            name, separator, digest = entry.partition("=")
            if not separator or name not in RUNTIME or name in expected or not re.fullmatch(r"[0-9a-f]{64}", digest):
                raise ValueError(f"Invalid runtime manifest entry for {name!r}")
            expected[name] = digest
        if expected.keys() != RUNTIME:
            raise ValueError(f"Missing runtime libraries: {sorted(RUNTIME - expected.keys())}")
        if any(name.startswith("lib/") and not name.startswith("lib/arm64-v8a/") for name in entries):
            raise ValueError("Unexpected native ABI in standalone APK")
        for name, digest in expected.items():
            entry = f"lib/arm64-v8a/{name}"
            if entries.count(entry) != 1:
                raise ValueError(f"Missing or duplicate APK entry: {entry}")
            with apk.open(entry) as library:
                verify_elf(library, name)
                library.seek(0)
                if hashlib.file_digest(library, "sha256").hexdigest() != digest:
                    raise ValueError(f"Runtime checksum mismatch: {name}")
    print(f"Verified {len(RUNTIME)} ARM64 runtime libraries against the APK manifest")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Verify the standalone ARM64 runtime inside an APK")
    parser.add_argument("apk")
    verify(parser.parse_args().apk)
