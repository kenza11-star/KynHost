import io
import stat
import tempfile
import unittest
from pathlib import Path
from zipfile import BadZipFile, ZipFile, ZipInfo

from import_zip import import_zip


class ImportTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)

    def archive(self, name="repo/package.json", contents="{}", symlink=False):
        data = io.BytesIO()
        with ZipFile(data, "w") as archive:
            entry = ZipInfo(name)
            if symlink:
                entry.create_system = 3
                entry.external_attr = (stat.S_IFLNK | 0o777) << 16
            archive.writestr(entry, contents)
        return data

    def test_nested_and_existing(self):
        project = import_zip(self.archive(), self.root, "bot")
        self.assertEqual(project, self.root / "bot/repo")
        with self.assertRaises(FileExistsError):
            import_zip(self.archive(), self.root, "bot")
        self.assertEqual((project / "package.json").read_text(), "{}")

    def test_rejected_archive_leaves_no_files(self):
        for source, error, limit in [
            (self.archive("../package.json"), ValueError, 1024),
            (self.archive(symlink=True), ValueError, 1024),
            (self.archive(), ValueError, 1),
            (io.BytesIO(b"broken"), BadZipFile, 1024),
        ]:
            with self.subTest(error=error), self.assertRaises(error):
                import_zip(source, self.root, "bot", limit)
            self.assertEqual(list(self.root.iterdir()), [])


if __name__ == "__main__":
    unittest.main()
