"""Move executable mappings into the APK's native-library directory."""
import hashlib
import struct
import sys
from pathlib import Path, PurePosixPath
from zipfile import ZipFile, ZIP_DEFLATED

archive, abi, main = sys.argv[1:]
machine = {"arm64-v8a": 183, "armeabi-v7a": 40, "x86": 3, "x86_64": 62}[abi]
main = Path(main)
native = main / "jniLibs" / abi
assets = main / "assets" / "runtime"
native.mkdir(parents=True, exist_ok=True)
assets.mkdir(parents=True, exist_ok=True)
links = []
found = set()
with ZipFile(archive) as source, ZipFile(assets / f"{abi}.zip", "w", ZIP_DEFLATED) as output:
    for entry in source.infolist():
        path = PurePosixPath(entry.filename)
        if path.is_absolute() or ".." in path.parts:
            raise ValueError(entry.filename)
        name = path.as_posix()
        if entry.is_dir():
            continue
        data = source.read(entry)
        if name == "SYMLINKS.txt":
            for line in data.decode().splitlines():
                target, link = line.split("←", 1)
                links.append((target, PurePosixPath(link).as_posix()))
        elif data.startswith(b"\x7fELF") and name.startswith(("bin/", "lib/", "libexec/")):
            if data[5] != 1 or struct.unpack_from("<H", data, 18)[0] != machine:
                raise ValueError(f"ELF ABI mismatch: {name}")
            alias = {"bin/node": "libnode_exec.so", "bin/git": "libgit_exec.so",
                     "bin/setsid": "libsetsid_exec.so"}.get(name)
            alias = alias or "libkyn_" + hashlib.sha256(name.encode()).hexdigest()[:24] + ".so"
            (native / alias).write_bytes(data)
            links.append(("@native/" + alias, name))
            found.add(name)
        else:
            output.writestr(name, data)
            found.add(name)
    output.writestr("KYNHOST-LINKS", "\n".join(f"{a}←{b}" for a, b in links))
required = {"bin/node", "bin/git", "bin/setsid", "lib/node_modules/npm/bin/npm-cli.js"}
if not required <= found:
    raise ValueError(f"Missing runtime files: {sorted(required - found)}")
