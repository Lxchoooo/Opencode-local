#!/usr/bin/env python3
"""Fail-closed versionCode guard for the signed ARM64 release workflow."""

import argparse
from dataclasses import dataclass
from datetime import datetime
import hashlib
import json
from pathlib import Path
import re
import sys

APPLICATION_ID = "ai.opencode.standalone.recovery"
EXPECTED_SIGNER_SHA256 = "0bb1419dbb8fe3fdffe41c20edcb7c6f191abac7b14bcc744e63ab090ce5600b"
BASELINE_VERSION_CODE = 12
BASELINE_TAG = "v0.8.2-warp-preview"
MAX_VERSION_CODE = 2_100_000_000
RECEIPT_NAME = "release-metadata.json"
RECEIPT_MAX_SIZE = 16_384
INVENTORY_MAX_SIZE = 16 * 1024 * 1024
LEGACY_RELEASES = {
    BASELINE_TAG: "2026-12-17T14:07:42Z",
    "v0.7.0-rust-preview": "2026-12-15T04:16:55Z",
    "v0.6.0-rust-preview": "2026-12-15T04:11:19Z",
    "v0.5.0-rust-preview": "2026-12-15T04:02:33Z",
    "v0.4.0-rust-preview": "2026-12-15T03:45:08Z",
    "v0.3.0-rust-preview": "2026-12-15T03:32:13Z",
    "v0.2.0-rust-preview": "2026-12-15T03:14:35Z",
    "v0.8.8-harness-preview": "2026-12-14T18:54:01Z",
    "v0.8.7-harness-preview": "2026-12-14T16:54:37Z",
    "v0.8.6-harness-preview": "2026-12-14T15:46:53Z",
    "v0.8.5-harness-preview": "2026-12-14T15:23:28Z",
    "v0.8.1": "2026-12-13T20:39:41Z",
    "v0.8.0": "2026-12-13T19:43:51Z",
    "v0.7.2": "2026-12-13T06:13:35Z",
    "v0.7.1": "2026-12-13T06:13:26Z",
    "v0.7.0": "2026-12-13T06:13:19Z",
    "v0.6.0": "2026-12-13T06:13:07Z",
}
VERSION = re.compile(r"[0-9]+\.[0-9]+\.[0-9]+(?:-[A-Za-z0-9]+(?:[.-][A-Za-z0-9]+)*)?")
RECEIPT_FIELDS = {
    "schemaVersion", "tag", "versionName", "versionCode", "applicationId",
    "signerSha256", "apkName", "apkSha256", "apkSize", "commit",
}


class InvalidRelease(ValueError):
    pass


def require(condition, reason):
    if not condition:
        raise InvalidRelease(reason)


def positive_int(value, maximum=None):
    return type(value) is int and 0 < value and (maximum is None or value <= maximum)


def hex_string(value, length):
    return isinstance(value, str) and re.fullmatch(r"[0-9a-f]{" + str(length) + "}", value) is not None


def version_valid(value):
    return isinstance(value, str) and len(value) <= 80 and VERSION.fullmatch(value) is not None


def version_tag_valid(value):
    return isinstance(value, str) and value.startswith("v") and version_valid(value[1:])


def expected_apk_name(tag):
    return f"OpenCode-{tag[1:]}-arm64.apk"


def validate_receipt(receipt, expected_signer=EXPECTED_SIGNER_SHA256):
    require(hex_string(expected_signer, 64), "Invalid expected signer SHA-256")
    require(isinstance(receipt, dict) and receipt.keys() == RECEIPT_FIELDS, "Invalid receipt fields")
    require(type(receipt["schemaVersion"]) is int and receipt["schemaVersion"] == 1, "Unsupported receipt schema")
    require(version_tag_valid(receipt["tag"]), "Invalid receipt tag")
    require(receipt["versionName"] == receipt["tag"][1:], "Version name does not match tag")
    require(positive_int(receipt["versionCode"], MAX_VERSION_CODE), "Invalid Android versionCode")
    require(receipt["applicationId"] == APPLICATION_ID, "Incorrect applicationId")
    require(receipt["signerSha256"] == expected_signer, "Incorrect APK signer")
    require(receipt["apkName"] == expected_apk_name(receipt["tag"]), "APK name does not match tag")
    require(hex_string(receipt["apkSha256"], 64), "Invalid APK SHA-256")
    require(positive_int(receipt["apkSize"]), "Invalid APK size")
    require(hex_string(receipt["commit"], 40), "Invalid commit SHA")
    return receipt


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, "Duplicate JSON field")
        result[key] = value
    return result


def invalid_constant(_value):
    raise InvalidRelease("Non-finite value in JSON")


def read_bytes(path, limit):
    with Path(path).open("rb") as handle:
        payload = handle.read(limit + 1)
    require(0 < len(payload) <= limit, "Unexpected JSON file size")
    return payload


def parse_json(data):
    return json.loads(data, object_pairs_hook=unique_object, parse_constant=invalid_constant)


def read_json(path, limit):
    return parse_json(read_bytes(path, limit))


def is_publication_timestamp(value):
    if not isinstance(value, str) or not re.fullmatch(r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z", value):
        return False
    try:
        datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ")
    except ValueError:
        return False
    return True


@dataclass(frozen=True)
class Asset:
    id: int
    name: str
    size: int
    sha256: str

    @classmethod
    def read(cls, source, size_limit=None):
        require(positive_int(source.get("id")), "Invalid release asset ID")
        require(source.get("state") == "uploaded", "Release asset is not uploaded")
        require(positive_int(source.get("size"), size_limit), "Invalid release asset size")
        digest = source.get("digest")
        require(isinstance(digest, str) and digest.startswith("sha256:") and hex_string(digest[7:], 64),
                "Missing or invalid GitHub release asset SHA-256")
        return cls(source["id"], source["name"], source["size"], digest[7:])


@dataclass(frozen=True)
class PublishedReceipt:
    tag: str
    receipt: Asset
    apk: Asset


def release_inventory(raw_releases):
    require(isinstance(raw_releases, list), "Expected a complete JSON releases array")
    if raw_releases and all(isinstance(page, list) for page in raw_releases):
        releases = [release for page in raw_releases for release in page]
    else:
        releases = raw_releases
    tags, asset_ids, managed = set(), set(), []
    for release in releases:
        require(isinstance(release, dict), "Malformed release inventory entry")
        tag, draft, assets = release.get("tag_name"), release.get("draft"), release.get("assets")
        require(isinstance(tag, str) and bool(tag) and type(draft) is bool and isinstance(assets, list),
                "Incomplete release inventory entry")
        require(tag not in tags, "Duplicate release tag in inventory")
        tags.add(tag)
        require(all(isinstance(asset, dict) and isinstance(asset.get("name"), str) for asset in assets),
                "Malformed release asset inventory")
        if draft:
            continue
        published = release.get("published_at")
        require(is_publication_timestamp(published), "Published release is missing a valid publication date")
        official_apks = [asset for asset in assets
                         if asset["name"].startswith("OpenCode-") and asset["name"].lower().endswith("-arm64.apk")]
        receipts = [asset for asset in assets if asset["name"] == RECEIPT_NAME]
        if not receipts and LEGACY_RELEASES.get(tag) == published:
            continue
        if not official_apks and not receipts:
            continue
        require(version_tag_valid(tag), "Official ARM64 APK found on an invalid release tag")
        require(len(official_apks) == 1 and official_apks[0]["name"] == expected_apk_name(tag),
                f"Expected one matching APK asset for {tag}")
        require(len(receipts) == 1, f"Expected one {RECEIPT_NAME} asset for {tag}")
        metadata, apk = Asset.read(receipts[0], RECEIPT_MAX_SIZE), Asset.read(official_apks[0])
        require(metadata.id != apk.id and metadata.id not in asset_ids and apk.id not in asset_ids,
                "Duplicate release asset ID in inventory")
        asset_ids.update((metadata.id, apk.id))
        managed.append(PublishedReceipt(tag, metadata, apk))
    return tags, managed


def highest_version_code(published, load_receipt, expected_signer=EXPECTED_SIGNER_SHA256):
    highest = BASELINE_VERSION_CODE
    for entry in published:
        data = load_receipt(entry.receipt.id)
        require(isinstance(data, bytes) and len(data) == entry.receipt.size,
                f"Receipt size mismatch for {entry.tag}")
        require(hashlib.sha256(data).hexdigest() == entry.receipt.sha256,
                f"Receipt SHA-256 mismatch for {entry.tag}")
        receipt = validate_receipt(parse_json(data), expected_signer)
        require(receipt["tag"] == entry.tag, "Receipt does not match its published release")
        require(receipt["apkName"] == entry.apk.name and receipt["apkSize"] == entry.apk.size
                and receipt["apkSha256"] == entry.apk.sha256, f"APK evidence mismatch for {entry.tag}")
        highest = max(highest, receipt["versionCode"])
    return highest


def validate_candidate(candidate, raw_releases, load_receipt, expected_signer=EXPECTED_SIGNER_SHA256):
    proof = validate_receipt(candidate, expected_signer)
    tags, published = release_inventory(raw_releases)
    require(proof["tag"] not in tags, f"Release {proof['tag']} already exists")
    highest = highest_version_code(published, load_receipt, expected_signer)
    require(proof["versionCode"] > highest, f"versionCode must be greater than {highest}")
    return highest


def apk_proof(path):
    digest, size = hashlib.sha256(), 0
    with Path(path).open("rb") as handle:
        while chunk := handle.read(1024 * 1024):
            digest.update(chunk)
            size += len(chunk)
    return size, digest.hexdigest()


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    create = commands.add_parser("create")
    create.add_argument("--tag", required=True)
    create.add_argument("--version-code", required=True, type=int)
    create.add_argument("--signer-sha256", required=True)
    create.add_argument("--commit", required=True)
    create.add_argument("--apk", required=True, type=Path)
    create.add_argument("--output", required=True, type=Path)
    ids = commands.add_parser("asset-ids")
    ids.add_argument("--releases", required=True, type=Path)
    check = commands.add_parser("validate")
    check.add_argument("--releases", required=True, type=Path)
    check.add_argument("--receipts-dir", required=True, type=Path)
    check.add_argument("--candidate", required=True, type=Path)
    check.add_argument("--expected-signer-sha256", default=EXPECTED_SIGNER_SHA256)
    check.add_argument("--apk", type=Path)
    args = parser.parse_args(argv)

    try:
        if args.command == "create":
            size, digest = apk_proof(args.apk)
            receipt = validate_receipt({
                "schemaVersion": 1, "tag": args.tag, "versionName": args.tag[1:],
                "versionCode": args.version_code, "applicationId": APPLICATION_ID,
                "signerSha256": args.signer_sha256, "apkName": args.apk.name, "apkSha256": digest,
                "apkSize": size, "commit": args.commit,
            })
            with args.output.open("x", encoding="utf-8") as handle:
                json.dump(receipt, handle, indent=2, sort_keys=True)
                handle.write("\n")
        elif args.command == "asset-ids":
            _, published = release_inventory(read_json(args.releases, INVENTORY_MAX_SIZE))
            for entry in published:
                print(entry.receipt.id)
        else:
            inventory = read_json(args.releases, INVENTORY_MAX_SIZE)
            candidate = read_json(args.candidate, RECEIPT_MAX_SIZE)
            highest = validate_candidate(candidate, inventory, lambda asset_id: read_bytes(
                args.receipts_dir / f"{asset_id}.json", RECEIPT_MAX_SIZE,
            ), args.expected_signer_sha256)
            if args.apk:
                require(args.apk.name == candidate["apkName"]
                        and apk_proof(args.apk) == (candidate["apkSize"], candidate["apkSha256"]),
                        "Local APK does not match candidate receipt")
            print(f"Validated candidate versionCode {candidate['versionCode']} above published floor {highest}")
    except (OSError, ValueError) as error:
        parser.exit(1, f"Release guard: {error}\n")


if __name__ == "__main__":
    main()
