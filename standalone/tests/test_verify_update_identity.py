from pathlib import Path
import runpy
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / "scripts" / "verify-update-identity.py"
VERIFY = runpy.run_path(str(SCRIPT))
CERT = "ab" * 32
PACKAGE = "ai.opencode.standalone.recovery"
BADGING = f"package: name='{PACKAGE}' versionCode='13' versionName='0.9.0-next.1' compileSdkVersion='37'\n"
SIGNER = f"Verifies\nVerified using v2 scheme: true\nNumber of signers: 1\nSigner #1 certificate DN: CN=Fixture\nSigner #1 certificate SHA-256 digest: {CERT}\n"


class UpdateIdentityTests(unittest.TestCase):
    def verify(self, badging=BADGING, signer=SIGNER, code="13", name="0.9.0-next.1", cert=CERT):
        return VERIFY["verify"](badging, signer, code, name, cert)

    def test_happy_path_normalizes_expected_fingerprint(self):
        colon_fingerprint = ":".join(["AB"] * 32)
        self.assertEqual(self.verify(cert=colon_fingerprint), (PACKAGE, 13, "0.9.0-next.1"))

    def test_rejects_package_version_and_certificate_mismatches(self):
        invalid = [
            (BADGING.replace(PACKAGE, PACKAGE + ".debug"), SIGNER),
            (BADGING.replace("Code='13'", "Code='130'"), SIGNER),
            (BADGING.replace("next.1", "next.10"), SIGNER),
            (BADGING, SIGNER.replace(CERT, "cd" * 32)),
            (BADGING.replace(f"name='{PACKAGE}'", f"label='{PACKAGE}'"), SIGNER),
        ]
        for badging, signer in invalid:
            with self.subTest(badging=badging, signer=signer), self.assertRaises(ValueError):
                self.verify(badging, signer)

    def test_requires_exact_unambiguous_package_and_signer_lines(self):
        for badging in (BADGING + BADGING, BADGING.rstrip() + " versionCode='13'\n",
                        BADGING.replace("versionName", "androidVersionName"),
                        BADGING.rstrip() + " trailing garbage\n"):
            with self.subTest(badging=badging), self.assertRaises(ValueError):
                self.verify(badging=badging)
        for signer in (SIGNER + f"Signer #2 certificate SHA-256 digest: {CERT}\n",
                       SIGNER + f"Signer #1 certificate SHA-256 digest: {CERT}\n",
                       SIGNER.replace("Number of signers: 1", "Number of signers: 2"),
                       SIGNER.replace("SHA-256 digest:", "public key SHA-256 digest:"),
                       SIGNER.replace("Signer #1 certificate SHA-256", "unrelated Signer #1 certificate SHA-256")):
            with self.subTest(signer=signer), self.assertRaises(ValueError):
                self.verify(signer=signer)

    def test_version_validation_enforces_bounds_and_safe_name(self):
        parse_code = VERIFY["validate_version_code"]
        parse_name = VERIFY["validate_version_name"]
        self.assertEqual((parse_code("12"), parse_code("2100000000")), (12, 2_100_000_000))
        for value in ("11", "2100000001", "2147483648", "013", "+13", "13\n", "١٣", "9" * 200):
            with self.subTest(code=value), self.assertRaises(ValueError):
                parse_code(value)
        for value in ("", "0.9/next", "../0.9", "0.9..next", "0.9\nmasked", "0.9$(touch)",
                      "0.9\x1b[0m", "0.9-prévia", "0" * 65, "0.9-"):
            with self.subTest(name=value), self.assertRaises(ValueError):
                parse_name(value)

    def test_cli_reads_reports_and_fails_closed_on_oversize(self):
        with TemporaryDirectory() as tmp:
            badging, signer = Path(tmp) / "badging", Path(tmp) / "signer"
            badging.write_text(BADGING)
            signer.write_text(SIGNER)
            command = [sys.executable, str(SCRIPT), "--badging", str(badging), "--signer", str(signer),
                       "--expected-code", "13", "--expected-name", "0.9.0-next.1",
                       "--expected-certificate-sha256", CERT]
            result = subprocess.run(command, text=True, capture_output=True, check=True)
            self.assertIn("versionCode=13", result.stdout)
            signer.write_bytes(b"X" * (VERIFY["MAX_REPORT"] + 1))
            result = subprocess.run(command, text=True, capture_output=True)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("size limit", result.stderr)
            self.assertEqual(result.stdout, "")


if __name__ == "__main__":
    unittest.main()
