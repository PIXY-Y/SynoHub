import hashlib
import tempfile
import unittest
import warnings
import zipfile
from pathlib import Path
from verify import verify_apk


class NativeAuditTest(unittest.TestCase):
    def test_inventory_and_content_are_checked(self):
        a, b = "lib/one/first.so", "lib/two/first.so"
        expected = {n: hashlib.sha256(data).hexdigest() for n, data in [(a, b"1"), (b, b"2")]}
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / "test.apk"
            for fail, entries in [
                (False, [(a,b"1"),(b,b"2")]),
                (True, [(a,b"1")]),
                (True, [(a,b"changed"),(b,b"2")]),
                (True, [(a,b"1"),(b,b"2"),("assets/extra.SO",b"!")]),
                (True, [(a,b"1"),(b,b"2"),(a,b"1")]),
            ]:
                with self.subTest(entries=entries):
                    with warnings.catch_warnings(), zipfile.ZipFile(apk, "w") as z:
                        warnings.simplefilter("ignore", UserWarning)
                        for name, data in entries:
                            z.writestr(name, data)
                    if fail:
                        with self.assertRaises(ValueError):
                            verify_apk(apk, expected)
                    else:
                        verify_apk(apk, expected)
