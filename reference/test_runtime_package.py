import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile, ZipInfo

PACKAGER = Path(__file__).resolve().parents[1] / "runtime/package.py"


@unittest.skipUnless(shutil.which("cc") and shutil.which("readelf"), "requires cc and readelf")
class RuntimePackageTest(unittest.TestCase):
    def test_bootstrap_links_permissions_and_abi(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            source = root / "fixture.c"
            source.write_text("void _start(void) {}")
            binary = root / "fixture"
            subprocess.run([
                "cc", "-x", "c", "-nostdlib", "-pie", "-Wl,-z,max-page-size=16384",
                "-Wl,--dynamic-linker=/system/bin/linker64", "-o", binary, source,
            ], check=True)
            archive = root / "bootstrap.zip"
            with ZipFile(archive, "w") as zip_file:
                for name in ("bin/node", "bin/git", "bin/bash", "bin/setsid",
                             "libexec/git-core/git-remote-http", "lib/libtermux-exec-ld-preload.so"):
                    zip_file.write(binary, name)
                npm = ZipInfo("lib/node_modules/npm/bin/npm-cli.js")
                npm.external_attr = 0o100755 << 16
                zip_file.writestr(npm, "#!/usr/bin/env node\n")
                zip_file.writestr("SYMLINKS.txt",
                                  "../lib/node_modules/npm/bin/npm-cli.js←./bin/npm\n"
                                  "git-remote-http←./libexec/git-core/git-remote-https\n")

            if binary.read_bytes()[18:20] != b"\x3e\x00":
                self.skipTest("fixture requires x86_64 host compiler")
            subprocess.run(["python3", PACKAGER, archive, "x86_64", root / "main"], check=True)
            with ZipFile(root / "main/assets/runtime/x86_64.zip") as result:
                self.assertIn("lib/node_modules/npm/bin/npm-cli.js",
                              result.read("KYNHOST-EXECUTABLES").decode())
                self.assertIn("@native/libnode_exec.so←bin/node", result.read("KYNHOST-LINKS").decode())
                self.assertNotIn("bin/node", result.namelist())

            failed = subprocess.run(["python3", PACKAGER, archive, "arm64-v8a", root / "wrong"],
                                    capture_output=True, text=True)
            self.assertNotEqual(failed.returncode, 0)
            self.assertIn("ELF ABI mismatch", failed.stderr)
            self.assertFalse((root / "wrong/assets/runtime/arm64-v8a.zip").exists())


class ApkPackageTest(unittest.TestCase):
    def test_missing_runtime_mapping_and_foreign_abi_are_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            bootstrap = root / "runtime.zip"
            with ZipFile(bootstrap, "w") as archive:
                archive.writestr("KYNHOST-LINKS", "@native/libkyn_extra.so←bin/bash")
                archive.writestr("KYNHOST-EXECUTABLES", "")
            apk = root / "fixture.apk"
            verify = Path(__file__).resolve().parents[1] / "runtime/verify_apk.py"
            with ZipFile(apk, "w") as archive:
                archive.write(bootstrap, "assets/runtime/arm64-v8a.zip")
                archive.writestr("assets/baileys/kynhost-link.mjs", "")
                for library in ("libtermux.so", "libnode_exec.so", "libgit_exec.so", "libsetsid_exec.so"):
                    archive.writestr(f"lib/arm64-v8a/{library}", "")

            failed = subprocess.run(["python3", verify, apk, "arm64-v8a"], capture_output=True, text=True)
            self.assertNotEqual(failed.returncode, 0)
            self.assertIn("Missing APK entries: ['lib/arm64-v8a/libkyn_extra.so']", failed.stderr)

            with ZipFile(apk, "a") as archive:
                archive.writestr("lib/arm64-v8a/libkyn_extra.so", "")
            subprocess.run(["python3", verify, apk, "arm64-v8a"], check=True)

            with ZipFile(apk, "a") as archive:
                archive.write(bootstrap, "assets/runtime/x86_64.zip")
            failed = subprocess.run(["python3", verify, apk, "arm64-v8a"], capture_output=True, text=True)
            self.assertNotEqual(failed.returncode, 0)
            self.assertIn("Unexpected APK ABI entries: ['assets/runtime/x86_64.zip']", failed.stderr)
