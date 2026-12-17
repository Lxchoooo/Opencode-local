import hashlib
import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
import release_receipts as releases


APK_DIGEST = hashlib.sha256(b"apk-data").hexdigest()


def metadata(tag="v0.9.0", code=13):
    return {
        "schemaVersion": 1,
        "tag": tag,
        "versionName": tag[1:],
        "versionCode": code,
        "applicationId": releases.APPLICATION_ID,
        "signerSha256": releases.EXPECTED_SIGNER_SHA256,
        "apkName": releases.expected_apk_name(tag),
        "apkSha256": APK_DIGEST,
        "apkSize": len(b"apk-data"),
        "commit": "a" * 40,
    }


def published(release_tag, code, start_id=100, **changes):
    receipt = metadata(release_tag, code) | changes
    data = json.dumps(receipt).encode()
    return {
        "tag_name": release_tag,
        "draft": False,
        "prerelease": True,
        "published_at": "2026-12-19T14:00:00Z",
        "assets": [
            {"name": releases.expected_apk_name(release_tag), "id": start_id, "state": "uploaded",
             "size": len(b"apk-data"), "digest": "sha256:" + APK_DIGEST},
            {"name": releases.RECEIPT_NAME, "id": start_id + 1, "state": "uploaded",
             "size": len(data), "digest": "sha256:" + hashlib.sha256(data).hexdigest()},
        ],
    }, data


class ReleaseReceiptTests(unittest.TestCase):
    def test_legacy_preview_needs_no_receipt_but_fixes_baseline_code(self):
        known = {
            "tag_name": releases.BASELINE_TAG, "draft": False, "prerelease": True,
            "published_at": releases.LEGACY_RELEASES[releases.BASELINE_TAG],
            "assets": [{"name": releases.expected_apk_name(releases.BASELINE_TAG)}],
        }

        def no_download(_asset_id):
            self.fail("The exact legacy publication does not require a receipt download")

        self.assertEqual(12, releases.validate_candidate(metadata(code=13), [[known]], no_download))
        self.assertEqual(12, releases.validate_candidate(metadata(code=13), [], no_download))
        for code in (11, 12):
            with self.assertRaisesRegex(releases.InvalidRelease, "greater than 12"):
                releases.validate_candidate(metadata(code=code), [known], no_download)
        known["published_at"] = "2026-12-19T14:00:00Z"
        with self.assertRaisesRegex(releases.InvalidRelease, "Expected one release-metadata"):
            releases.validate_candidate(metadata(), [known], no_download)

    def test_all_published_prerelease_receipts_form_the_floor(self):
        newer_by_code, high_data = published("v0.8.0-reprise", 27)
        newer_by_tag, newer_data = published("v0.9.1", 19, start_id=200)
        receipt_by_id = {101: high_data, 201: newer_data}
        pages = [[newer_by_tag], [newer_by_code]]
        self.assertEqual(27, releases.validate_candidate(
            metadata("v0.9.2", 28), pages, receipt_by_id.__getitem__,
        ))
        with self.assertRaisesRegex(releases.InvalidRelease, "greater than 27"):
            releases.validate_candidate(metadata("v0.9.2", 27), pages, receipt_by_id.__getitem__)

    def test_candidate_tag_already_on_any_draft_is_not_available(self):
        draft = {
            "tag_name": "v0.9.0", "published_at": None, "draft": True,
            "assets": [{"name": releases.RECEIPT_NAME, "state": "starter"}],
        }
        with self.assertRaisesRegex(releases.InvalidRelease, "already exists"):
            releases.validate_candidate(metadata(), [draft], self.fail)
        self.assertEqual(12, releases.validate_candidate(metadata("v0.9.1"), [draft], self.fail))

    def test_docs_release_without_matching_apk_is_not_part_of_this_lineage(self):
        docs = {
            "tag_name": "docs-v1", "published_at": "2026-12-19T14:00:00Z",
            "draft": False, "assets": [{"name": "source.zip"}],
        }
        self.assertEqual(12, releases.validate_candidate(metadata(), [docs], self.fail))

    def test_invalid_inventory_and_missing_or_ambiguous_assets_fail_closed(self):
        release, _ = published("v0.9.1", 14)
        apk, receipt = release["assets"]
        cases = [
            {},
            [release, release],
            [release | {"draft": "false"}],
            [release | {"published_at": "2026-02-30T14:00:00Z"}],
            [release | {"assets": [apk]}],
            [release | {"assets": [apk, receipt, receipt]}],
            [release | {"assets": [receipt]}],
            [release | {"assets": [apk, receipt | {"id": apk["id"]}]}],
            [release | {"assets": [apk, receipt | {"id": "101"}]}],
            [release | {"assets": [apk, receipt | {"digest": None}]}],
            [release | {"assets": [apk | {"digest": None}, receipt]}],
            [release | {"assets": [apk, receipt | {"state": "starter"}]}],
            [release | {"assets": [apk, receipt | {"size": releases.RECEIPT_MAX_SIZE + 1}]}],
        ]
        for inventory in cases:
            with self.subTest(inventory=inventory):
                with self.assertRaises(releases.InvalidRelease):
                    releases.release_inventory(inventory)

    def test_corrupt_receipt_does_not_fall_back_to_old_releases(self):
        release, data = published("v0.9.1", 14)
        candidate = metadata("v0.9.2", 20)
        for bad_data in (data[:-1], b"x" + data[1:]):
            with self.assertRaisesRegex(releases.InvalidRelease, "Receipt (size|SHA-256) mismatch"):
                releases.validate_candidate(candidate, [release], lambda _id: bad_data)
        def download_failed(_asset_id):
            raise FileNotFoundError("test receipt asset missing")
        with self.assertRaises(FileNotFoundError):
            releases.validate_candidate(candidate, [release], download_failed)

    def test_receipt_is_bound_to_exact_release_and_published_apk(self):
        candidate = metadata("v0.9.2", 20)
        conflicts = (
            {"tag": "v0.9.5", "versionName": "0.9.5", "apkName": "OpenCode-0.9.5-arm64.apk"},
            {"apkSize": 999},
            {"apkSha256": "b" * 64},
        )
        for fields in conflicts:
            release, body = published("v0.9.1", 14, **fields)
            with self.subTest(fields=fields), self.assertRaises(releases.InvalidRelease):
                releases.validate_candidate(candidate, [release], lambda _id: body)

    def test_receipt_type_identity_schema_and_version_are_strict(self):
        invalid = (
            {"schemaVersion": True}, {"schemaVersion": 2}, {"versionCode": 0},
            {"versionCode": True}, {"versionCode": 13.5}, {"versionCode": "13"},
            {"versionCode": releases.MAX_VERSION_CODE + 1},
            {"tag": "v0.9.0/../bad"}, {"versionName": "0.9.1"},
            {"apkName": "different.apk"}, {"apkSize": False},
            {"applicationId": releases.APPLICATION_ID + ".different"},
            {"apkSha256": "B" * 64}, {"signerSha256": "b" * 64}, {"commit": "b" * 39},
            {"extra": "unexpected"},
        )
        for fields in invalid:
            with self.subTest(fields=fields), self.assertRaises(releases.InvalidRelease):
                releases.validate_receipt(metadata() | fields)
        for value in (b'{"a":1,"a":2}', b'{"a":NaN}'):
            with self.assertRaises(releases.InvalidRelease):
                releases.parse_json(value)

    def test_cli_candidate_is_rechecked_against_exact_local_apk_bytes(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            candidate, inventory = root / releases.RECEIPT_NAME, root / "releases.json"
            apk = root / "OpenCode-0.9.0-arm64.apk"
            apk.write_bytes(b"apk-data")
            inventory.write_text("[[]]")
            releases.main([
                "create", "--tag", "v0.9.0", "--version-code", "13",
                "--signer-sha256", releases.EXPECTED_SIGNER_SHA256, "--commit", "a" * 40,
                "--apk", str(apk), "--output", str(candidate),
            ])
            self.assertEqual(metadata(), json.loads(candidate.read_text()))
            args = [
                "validate", "--releases", str(inventory), "--receipts-dir", directory,
                "--candidate", str(candidate), "--apk", str(apk),
            ]
            releases.main(args)
            apk.write_bytes(b"changed!")
            with self.assertRaises(SystemExit) as failed:
                releases.main(args)
            self.assertEqual(1, failed.exception.code)


if __name__ == "__main__":
    unittest.main()
