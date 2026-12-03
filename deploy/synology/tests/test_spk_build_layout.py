"""The standalone builders' outer-archive gate preserves good bytes and blocks bad outputs."""
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import build_spk as builder


def outer(root):
    files = {"INFO": ((root / "INFO").read_bytes(), 0o644), "package.tgz": (b"payload fixture", 0o644)}
    resource = root / "conf" / "resource"
    if resource.is_file():
        files["conf/resource"] = (resource.read_bytes(), 0o644)
    return files


class StandaloneSpkLayoutTest(unittest.TestCase):
    def test_valid_packages_are_byte_identical(self):
        for info in builder.ROOT.parent.rglob("INFO"):
            with self.subTest(package=info.parent.name):
                files = outer(info.parent)
                self.assertEqual(builder.archive(files), builder.package_archive(files))

    def test_illegal_output_never_overwrites_previous_artifact(self):
        files = outer(builder.ROOT)
        files["conf/resource"] = (b'{"data-share":{"shares":[{"name":"UnexpectedShare"}]}}', 0o644)
        with tempfile.TemporaryDirectory() as tmp:
            dest = Path(tmp) / "candidate.spk"
            dest.write_bytes(b"previous build")
            with self.assertRaisesRegex(ValueError, "UnexpectedShare"):
                dest.write_bytes(builder.package_archive(files))
            self.assertEqual(dest.read_bytes(), b"previous build")

    def test_install_hook_cannot_create_an_extra_share(self):
        files = outer(builder.ROOT)
        files["scripts/postinst"] = (b"#!/bin/sh\nsynoshare --add UnexpectedShare\n", 0o755)
        with self.assertRaisesRegex(ValueError, "install hook"):
            builder.package_archive(files)


if __name__ == "__main__":
    unittest.main()
