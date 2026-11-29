"""Check that KynHost's bootstrap and every matching native library made it into the APK."""
import shutil
import sys
import tempfile
from zipfile import ZipFile


def verify(path, abi):
    asset = f"assets/runtime/{abi}.zip"
    lib = f"lib/{abi}/"
    with ZipFile(path) as apk:
        names = set(apk.namelist())
        required = {asset, "assets/baileys/kynhost-link.mjs"}
        required.update(lib + name for name in (
            "libtermux.so", "libnode_exec.so", "libgit_exec.so", "libsetsid_exec.so",
        ))
        with apk.open(asset) as source, tempfile.TemporaryFile() as archive:
            shutil.copyfileobj(source, archive)
            archive.seek(0)
            with ZipFile(archive) as bootstrap:
                bootstrap.getinfo("KYNHOST-EXECUTABLES")
                for row in bootstrap.read("KYNHOST-LINKS").decode().splitlines():
                    target, _ = row.split("←", 1)
                    if target.startswith("@native/"):
                        required.add(lib + target.removeprefix("@native/"))
        missing = required - names
        if missing:
            raise ValueError(f"Missing APK entries: {sorted(missing)}")
        foreign = {name for name in names if
                   (name.startswith("lib/") and not name.startswith(lib) and not name.endswith("/")) or
                   (name.startswith("assets/runtime/") and name.endswith(".zip") and name != asset)}
        if foreign:
            raise ValueError(f"Unexpected APK ABI entries: {sorted(foreign)}")


if __name__ == "__main__":
    verify(*sys.argv[1:])
