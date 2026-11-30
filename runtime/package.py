"""Move Android executable mappings into the APK's native library directory."""
import hashlib
import posixpath
import re
import stat
import struct
import subprocess
import sys
from pathlib import Path, PurePosixPath
from zipfile import ZipFile, ZIP_DEFLATED

ABIS = {"arm64-v8a": (183, 2), "armeabi-v7a": (40, 1), "x86": (3, 1), "x86_64": (62, 2)}
EXECUTABLES = {"bin/node", "bin/git", "bin/setsid", "bin/bash", "libexec/git-core/git-remote-https"}
REQUIRED = EXECUTABLES | {
    "bin/npm", "lib/node_modules/npm/bin/npm-cli.js", "lib/libtermux-exec-ld-preload.so",
}
ALIASES = {"bin/node": "libnode_exec.so", "bin/git": "libgit_exec.so", "bin/setsid": "libsetsid_exec.so"}
PREFIX = "/data/data/com.kynx.kynhost/files/usr"
SYSTEM_LIBS = {"libandroid.so", "libc.so", "libdl.so", "liblog.so", "libm.so", "libz.so"}


def archive_path(value):
    path = PurePosixPath(value)
    if path.is_absolute() or ".." in path.parts or not path.parts or any(c in value for c in "\r\n←"):
        raise ValueError(f"Invalid bootstrap path: {value!r}")
    return path.as_posix()


def resolve(name, links):
    seen = set()
    while name in links:
        if name in seen:
            raise ValueError(f"Symlink cycle: {name}")
        seen.add(name)
        target = links[name]
        if target.startswith(PREFIX + "/"):
            name = target.removeprefix(PREFIX + "/")
        else:
            name = posixpath.normpath(posixpath.join(posixpath.dirname(name), target))
    return name


def verify_runtime(native, elfs, links, files, executable_files, elf_class):
    for required in REQUIRED:
        if resolve(required, links) not in files:
            raise ValueError(f"Missing runtime file: {required}")
    if resolve("bin/npm", links) not in executable_files:
        raise ValueError("npm CLI is not executable in the bootstrap")
    interpreter = "/system/bin/linker64" if elf_class == 2 else "/system/bin/linker"
    inspected = {}

    def inspect(name, executable=False):
        name = resolve(name, links)
        if name not in elfs:
            raise ValueError(f"Expected Android ELF: {name}")
        if name in inspected:
            return
        path = native / elfs[name]
        report = subprocess.run(["readelf", "-lWd", str(path)], check=True, text=True, capture_output=True).stdout
        loaded = {row.split()[-1] for row in report.splitlines() if row.lstrip().startswith("LOAD ")}
        if not loaded:
            raise ValueError(f"Missing ELF load segments: {name}")
        if executable and f"[Requesting program interpreter: {interpreter}]" not in report:
            raise ValueError(f"Wrong Android ELF interpreter: {name}")
        if elf_class == 2 and any(int(alignment, 0) < 16384 for alignment in loaded):
            raise ValueError(f"ELF load segments are not 16 KiB aligned: {name}")
        inspected[name] = path
        for dependency in re.findall(r"\(NEEDED\).*\[(.*?)\]", report):
            bundled = resolve(f"lib/{dependency}", links)
            if bundled in elfs:
                inspect(bundled)
            elif dependency not in SYSTEM_LIBS:
                raise ValueError(f"Missing dependency {dependency} required by {name}")

    for executable in sorted(EXECUTABLES):
        inspect(executable, executable=True)
    inspect("lib/libtermux-exec-ld-preload.so")
    print(f"Verified {len(inspected)} runtime ELFs and dependency closure for {interpreter}")


def package(archive, abi, main):
    machine, elf_class = ABIS[abi]
    native = main / "jniLibs" / abi
    assets = main / "assets" / "runtime"
    native.mkdir(parents=True, exist_ok=True)
    assets.mkdir(parents=True, exist_ok=True)
    target = assets / f"{abi}.zip"
    temporary = target.with_suffix(".tmp")
    links = {}
    elfs = {}
    files = set()
    executable_files = set()

    try:
        with ZipFile(archive) as source, ZipFile(temporary, "w", ZIP_DEFLATED) as output:
            for entry in source.infolist():
                if entry.is_dir():
                    continue
                name = archive_path(entry.filename)
                if name in files or name in {"KYNHOST-LINKS", "KYNHOST-EXECUTABLES"}:
                    raise ValueError(f"Duplicate or reserved bootstrap path: {name}")
                data = source.read(entry)
                files.add(name)
                if name == "SYMLINKS.txt":
                    for line in data.decode().splitlines():
                        target_path, link = line.split("←", 1)
                        link = archive_path(link)
                        if link in links or not target_path or target_path.startswith("@native/"):
                            raise ValueError(f"Invalid bootstrap symlink: {line}")
                        links[link] = target_path
                    continue
                if data.startswith(b"\x7fELF") and name.startswith(("bin/", "lib/", "libexec/")):
                    if len(data) < 20 or data[4:6] != bytes((elf_class, 1)) or struct.unpack_from("<H", data, 18)[0] != machine:
                        raise ValueError(f"ELF ABI mismatch: {name}")
                    kind = struct.unpack_from("<H", data, 16)[0]
                    if kind in (2, 3):
                        alias = ALIASES.get(name) or "libkyn_" + hashlib.sha256(name.encode()).hexdigest()[:24] + ".so"
                        (native / alias).write_bytes(data)
                        elfs[name] = alias
                        continue
                output.writestr(name, data)
                if entry.external_attr >> 16 & stat.S_IXUSR:
                    executable_files.add(name)
            if files.intersection(links):
                raise ValueError("Bootstrap symlink conflicts with a regular file")
            verify_runtime(native, elfs, links, files, executable_files, elf_class)
            all_links = links | {name: "@native/" + alias for name, alias in elfs.items()}
            output.writestr("KYNHOST-LINKS", "\n".join(f"{value}←{name}" for name, value in sorted(all_links.items())))
            output.writestr("KYNHOST-EXECUTABLES", "\n".join(sorted(executable_files)))
        temporary.replace(target)
    finally:
        temporary.unlink(missing_ok=True)


if __name__ == "__main__":
    archive, abi, main = sys.argv[1:]
    package(archive, abi, Path(main))
