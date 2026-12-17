#!/usr/bin/env python3
"""Verify identity in successful aapt2 badging and apksigner verification output."""

import argparse
import hmac
from pathlib import Path
import re

PACKAGE = "ai.opencode.standalone.recovery"
MIN_CODE = 12
MAX_CODE = 2_100_000_000
MAX_REPORT = 256 * 1024

VERSION = re.compile(r"[0-9][A-Za-z0-9]*(?:[._+-][A-Za-z0-9]+)*")
CODE = re.compile(r"[1-9][0-9]{0,9}")
ATTRIBUTE = re.compile(r" ([A-Za-z][A-Za-z0-9_]*)='([^'\x00-\x1f\x7f]*)'")
CERTIFICATE = re.compile(r"Signer #1 certificate SHA-256 digest: ([A-Fa-f0-9]{64})")


def certificate_digest(value):
    if re.fullmatch(r"[A-Fa-f0-9]{64}", value):
        return value.lower()
    if re.fullmatch(r"(?:[A-Fa-f0-9]{2}:){31}[A-Fa-f0-9]{2}", value):
        return value.replace(":", "").lower()
    raise ValueError("Expected signer certificate SHA-256 must contain 32 hexadecimal bytes")


def validate_version_code(value):
    if not CODE.fullmatch(value) or not MIN_CODE <= int(value) <= MAX_CODE:
        raise ValueError(f"versionCode must be a decimal integer from {MIN_CODE} to {MAX_CODE}")
    return int(value)


def validate_version_name(value):
    if len(value) > 64 or not VERSION.fullmatch(value):
        raise ValueError("versionName must start with a digit and use up to 64 ASCII alphanumeric characters with ., _, + or - separators")
    return value


def read_report(file):
    with file.open("rb") as stream:
        content = stream.read(MAX_REPORT + 1)
    if len(content) > MAX_REPORT:
        raise ValueError("APK identity tool report exceeds the size limit")
    return content.decode("utf-8")


def parse_badging(report):
    lines = [line for line in report.splitlines() if line.startswith("package:")]
    if len(lines) != 1:
        raise ValueError("Expected exactly one aapt2 package record")
    attributes = {}
    line = lines[0]
    cursor = len("package:")
    while cursor < len(line):
        if not line[cursor:].strip(" "):
            break
        match = ATTRIBUTE.match(line, cursor)
        if match is None or match[1] in attributes:
            raise ValueError("Malformed or duplicate aapt2 package attributes")
        attributes[match[1]] = match[2]
        cursor = match.end()
    if not {"name", "versionCode", "versionName"}.issubset(attributes):
        raise ValueError("aapt2 package record is missing name, versionCode or versionName")
    return attributes["name"], validate_version_code(attributes["versionCode"]), validate_version_name(attributes["versionName"])


def parse_signer(report):
    lines = report.splitlines()
    counts = [line for line in lines if line.startswith("Number of signers:")]
    digests = [line for line in lines if line.startswith("Signer #") and " certificate SHA-256 digest:" in line]
    if counts != ["Number of signers: 1"]:
        raise ValueError("Expected exactly one APK signer")
    match = CERTIFICATE.fullmatch(digests[0]) if len(digests) == 1 else None
    if match is None:
        raise ValueError("Expected exactly one certificate SHA-256 record for signer #1")
    return match[1].lower()


def verify(badging, signer, expected_code, expected_name, expected_certificate):
    code = validate_version_code(expected_code)
    name = validate_version_name(expected_name)
    digest = certificate_digest(expected_certificate)
    package, actual_code, actual_name = parse_badging(badging)
    if package != PACKAGE:
        raise ValueError("APK applicationId is not the recovery update package")
    if actual_code != code:
        raise ValueError("APK versionCode disagrees with the requested version")
    if actual_name != name:
        raise ValueError("APK versionName disagrees with the requested version")
    if not hmac.compare_digest(parse_signer(signer), digest):
        raise ValueError("APK signer certificate differs from the known recovery signer")
    return package, code, name


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--badging", type=Path, required=True)
    parser.add_argument("--signer", type=Path, required=True)
    parser.add_argument("--expected-code", required=True)
    parser.add_argument("--expected-name", required=True)
    parser.add_argument("--expected-certificate-sha256", required=True)
    args = parser.parse_args()
    try:
        package, code, name = verify(
            read_report(args.badging), read_report(args.signer),
            args.expected_code, args.expected_name, args.expected_certificate_sha256,
        )
    except (ValueError, OSError) as error:
        parser.exit(1, f"APK update identity rejected: {error}\n")
    print(f"Verified APK update identity: {package} versionCode={code} versionName={name}")


if __name__ == "__main__":
    main()
