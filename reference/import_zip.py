"""Host-side reference implementation of local, staged ZIP import."""
import json
import shutil
import stat
import tempfile
from pathlib import Path
from zipfile import ZipFile


def import_zip(source, instances, name, limit=256 * 1024 * 1024):
    """Return the imported project root. Never run the imported project."""
    if not name.isascii() or not name.replace("-", "").replace("_", "").isalnum():
        raise ValueError("Invalid instance name")
    instances = Path(instances)
    instances.mkdir(parents=True, exist_ok=True)
    destination = instances / name
    # Use an atomic directory reservation so concurrent importers cannot clobber data.
    reservation = instances / (".import-" + name)
    reservation.mkdir()
    try:
        if destination.exists() or destination.is_symlink():
            raise FileExistsError(destination)
        with tempfile.TemporaryDirectory(dir=reservation) as temporary, ZipFile(source) as archive:
            stage = Path(temporary) / "project"
            stage.mkdir()
            entries = archive.infolist()
            declared = sum(entry.file_size for entry in entries)
            if len(entries) > 10000 or declared > limit or declared > shutil.disk_usage(stage).free:
                raise ValueError("Archive exceeds import limits")
            seen = set()
            manifests = []
            remaining = limit
            for entry in entries:
                path = entry.orig_filename.rstrip("/")
                parts = path.split("/")
                kind = stat.S_IFMT(entry.external_attr >> 16)
                if (any(part in ("", ".", "..") for part in parts)
                        or any(ord(char) < 32 or char in "\\:" for char in path)
                        or len(parts) > 32 or kind not in (0, stat.S_IFREG, stat.S_IFDIR)
                        or path in seen):
                    raise ValueError("Unsafe or duplicate archive entry")
                seen.add(path)
                target = stage.joinpath(*parts)
                if entry.is_dir():
                    target.mkdir(parents=True, exist_ok=True)
                    continue
                target.parent.mkdir(parents=True, exist_ok=True)
                with archive.open(entry) as reader, target.open("xb") as writer:
                    while chunk := reader.read(65536):
                        remaining -= len(chunk)
                        if remaining < 0:
                            raise ValueError("Archive exceeds extraction limit")
                        writer.write(chunk)
                if target.name == "package.json" and "node_modules" not in parts:
                    manifests.append(target)
            manifests.sort(key=lambda path: len(path.parts))
            if not manifests or (len(manifests) > 1 and len(manifests[0].parts) == len(manifests[1].parts)):
                raise ValueError("Missing or ambiguous project root")
            manifest = manifests[0]
            if manifest.stat().st_size > 1024 * 1024 or not isinstance(json.loads(manifest.read_text(encoding="utf-8")), dict):
                raise ValueError("Invalid package.json")
            relative = manifest.parent.relative_to(stage)
            stage.rename(destination)
            return destination / relative
    finally:
        reservation.rmdir()
