import hashlib
import importlib.util
import os
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import zipfile


script = Path(__file__).resolve().parents[1] / "scripts/v11-ci-gate.py"
spec = importlib.util.spec_from_file_location("private_gate", script)
gate = importlib.util.module_from_spec(spec)
spec.loader.exec_module(gate)


def sample(machine=183, alignment=16384):
    header = bytearray(64)
    header[:7] = b"\x7fELF\x02\x01\x01"
    struct.pack_into("<HH", header, 16, 3, machine)
    struct.pack_into("<Q", header, 32, 64)
    struct.pack_into("<HH", header, 54, 56, 1)
    return header + struct.pack("<IIQQQQQQ", 1, 5, 0, 0, 0, 120, 120, alignment)


def fixture(path, abi="arm64-v8a", binary=None, include=True, corrupt=False):
    blob = binary or sample()
    digest = "0" * 64 if corrupt else hashlib.sha256(blob).hexdigest()
    with zipfile.ZipFile(path, "w") as apk:
        apk.writestr("AndroidManifest.xml", "fixture")
        apk.writestr("classes.dex", "fixture")
        apk.writestr("classes2.dex", "L" + gate.TEST.replace(".", "/") + ";" + gate.METHOD + "\0")
        props = ""
        for name in gate.FIXTURE:
            props += f"{name}={digest}\n"
            apk.writestr(f"lib/{abi}/{name}", blob)
        apk.writestr(f"assets/standalone/runtime-{abi}.properties", props)
        apk.writestr(f"lib/{abi}/libocrustcheckpoint.so", blob)
        if include:
            apk.writestr(f"lib/{abi}/libocrustmock.so", blob)


class PrivateGate(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.apk = self.root / "fixture.apk"

    def test_native_checks(self):
        for abi, machine in gate.MACHINES.items():
            fixture(self.apk, abi, sample(machine))
            self.assertEqual(len(gate.payload(self.apk, abi, False)), 7)
        for change in [dict(binary=sample(62)), dict(binary=sample(alignment=4096)),
                       dict(binary=sample(alignment=24576)), dict(include=False), dict(corrupt=True),
                       dict(abi="x86_64"), dict(binary=b"truncated")]:
            fixture(self.apk, **change)
            with self.subTest(change=list(change)), self.assertRaises(ValueError):
                gate.payload(self.apk, "arm64-v8a", False)

    def test_arm17_pair_is_bound_to_the_same_slot(self):
        fixture(self.apk)
        test = self.root / "test.apk"
        fixture(test)
        name = gate.APP + ".p123456789012345678a1"
        app = (f'E: manifest\n A: package="{name}"'
               '\n E: activity\n A: name="ai.opencode.app.MainActivity"'
               '\n E: activity\n A: name="ai.opencode.app.local.RustPreviewActivity"')
        runner = (f'E: manifest\n A: package="{name}.test"\n E: instrumentation'
                  f'\n A: name="{gate.RUNNER}"\n A: targetPackage="{name}"')
        sig = "Verified using v2 scheme (APK Signature Scheme v2): true\nSigner #1 certificate SHA-256 digest: " + "a"*64
        def verify(tree, expected=name):
            with patch.object(gate, "run", side_effect=[sig, app, "", sig, tree, ""]):
                return gate.pair(self.apk, test, "arm64-v8a", self.root, expected)
        self.assertEqual(verify(runner)["apks"][1]["package"], name + ".test")
        for change in [runner.replace(name+".test", gate.APP+".test"), runner.replace(name+'"', gate.APP+'"'),
                       runner.replace(gate.RUNNER, "wrong.runner")]:
            with self.assertRaises(ValueError):
                verify(change)
        with self.assertRaises(ValueError):
            verify(runner, gate.APP)

    def test_old_test_apk(self):
        with zipfile.ZipFile(self.apk, "w") as apk:
            apk.writestr("AndroidManifest.xml", "fixture")
            apk.writestr("classes.dex", "L" + gate.TEST.replace(".", "/") + ";activityOnly\0")
        with self.assertRaisesRegex(ValueError, "Missing round-trip"):
            gate.payload(self.apk, "x86_64", True)

    def test_matching_signer_required(self):
        fixture(self.apk)
        def signed(digit):
            return "Verified using v2 scheme (APK Signature Scheme v2): true\nSigner #1 certificate SHA-256 digest: " + digit * 64
        with self.assertRaises(ValueError):
            gate.signer(signed("a").replace("true", "false"))
        with self.assertRaises(ValueError):
            gate.signer(signed("a") + "\n" + signed("b"))
        with patch.object(gate, "run", side_effect=[signed("a"), "", "", signed("b"), "", ""]), \
             patch.object(gate, "manifest", return_value="fixture"), self.assertRaisesRegex(ValueError, "Mismatched"):
            gate.pair(self.apk, self.apk, "arm64-v8a", self.root)

    def test_disposable_arm_slot_is_separate_from_instrumentation(self):
        slot = "p482a1"
        name = gate.APP + "." + slot
        fixture(self.apk)
        tree = (f'E: manifest\n A: package="{name}"\n E: activity\n A: name="ai.opencode.app.MainActivity"'
                '\n E: activity\n A: name="ai.opencode.app.local.RustPreviewActivity"')
        with self.assertRaises(ValueError):
            gate.manifest(tree, False)
        for lib in ("libocrustcheckpoint.so", "libocrustmock.so"):
            (self.root / lib).write_bytes(sample())
        signature = "Verified using v2 scheme (APK Signature Scheme v2): true\nSigner #1 certificate SHA-256 digest: " + "a"*64
        badge = "native-code: 'arm64-v8a'\napplication-label:'OpenCode Local (Rust Preview)'"
        def verify(selected=slot, info=badge, cert=signature):
            with patch.object(gate, "run", side_effect=[cert, tree, info, ""]):
                return gate.arm_preview(self.apk, selected, self.root, self.root)
        self.assertEqual(verify()["package"], name)
        for selected in ("", "p0a1", "p482a2"):
            with self.assertRaises(ValueError):
                verify(selected)
        with self.assertRaises(ValueError):
            verify(info=badge.replace("Rust Preview", "Other"))
        with self.assertRaises(ValueError):
            verify(cert=signature.replace("v2", "v3"))
        (self.root / "libocrustmock.so").write_bytes(b"different")
        with self.assertRaisesRegex(ValueError, "Staged binary"):
            verify()

    def test_avd(self):
        responses = {"getprop ro.kernel.qemu": "1", "getprop ro.product.cpu.abi": "x86_64",
                     "getprop ro.build.version.sdk": "37", "getprop sys.boot_completed": "1",
                     "service check package": "Service package: found", "service check activity": "Service activity: found",
                     "cmd package path android": "package:/system/framework/framework-res.apk",
                     "am get-current-user": "0", "pidof system_server": "77"}
        def probe(**override):
            values = {**responses, **override}
            return gate.stable(lambda *args: values[" ".join(args)], 37, lambda _: None)
        self.assertEqual(probe()["system_server"], 77)
        for service in ("package", "activity"):
            with self.assertRaises(ValueError):
                probe(**{f"service check {service}": f"Service {service}: not found"})
        for key in ("pidof system_server", "getprop sys.boot_completed", "cmd package path android"):
            with self.assertRaises(ValueError):
                probe(**{key: ""})
        with self.assertRaisesRegex(ValueError, "restarted"):
            gate.stable(lambda *args: responses[" ".join(args)], 37,
                        lambda _: responses.update({"pidof system_server": "78"}))

    def test_one_completed_round_trip(self):
        before = dict(serial="emulator-5554", api=35, system_server=77, samples=3)
        block = f"INSTRUMENTATION_STATUS: class={gate.TEST}\nINSTRUMENTATION_STATUS: test={gate.METHOD}\nINSTRUMENTATION_STATUS_CODE: "
        log = block + "1\n" + block + "0\nOK (1 test)\nINSTRUMENTATION_CODE: -1"
        self.assertIn(gate.METHOD, gate.report(before, before, log)["test"])
        for bad in (log.replace(": 0", ": -3"), log.replace(gate.METHOD, "activityOnly"), log + "\nfailed", log + log):
            with self.assertRaises(ValueError):
                gate.report(before, before, bad)
        with self.assertRaises(ValueError):
            gate.report(before, dict(before, system_server=78), log)

    @unittest.skipUnless(os.getenv("ANDROID_JAR") and all(shutil.which(tool) for tool in
                         ("aapt2", "apksigner", "zipalign")), "requires Android build tools")
    def test_android_tools_on_unsigned_resources(self):
        path = self.root / "AndroidManifest.xml"
        ns = 'xmlns:android="http://schemas.android.com/apk/res/android"'
        for test in (False, True):
            name = gate.APP + (".test" if test else "")
            body = (f'<instrumentation android:name="{gate.RUNNER}" android:targetPackage="{gate.APP}"/><application/>'
                    if test else '<application><activity android:name="ai.opencode.app.MainActivity"/>'
                    '<activity android:name="ai.opencode.app.local.RustPreviewActivity"/></application>')
            path.write_text(f'<manifest {ns} package="{name}">{body}</manifest>')
            gate.run("aapt2", "link", "-I", os.environ["ANDROID_JAR"], "--manifest", path, "-o", self.apk)
            tree = gate.run("aapt2", "dump", "xmltree", self.apk, "--file", "AndroidManifest.xml")
            self.assertEqual(gate.manifest(tree, test), name)
            with self.assertRaises(ValueError):
                gate.manifest(tree.replace(gate.APP, "wrong.app"), test)
            if test:
                with self.assertRaises(ValueError):
                    gate.manifest(tree.replace(gate.RUNNER, "wrong.runner"), True)
                with self.assertRaises(ValueError):
                    gate.manifest(tree.replace(f'"{gate.APP}"', '"wrong.target"'), True)
            aligned = self.root / "aligned.apk"
            gate.run("zipalign", "-f", "-P", "16", "4", self.apk, aligned)
            gate.run("zipalign", "-c", "-P", "16", "4", aligned)
            with self.assertRaises(subprocess.CalledProcessError):
                gate.run("apksigner", "verify", "--verbose", "--print-certs", aligned)


if __name__ == "__main__":
    unittest.main()
