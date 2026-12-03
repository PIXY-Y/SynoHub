import io
from pathlib import Path
import tarfile
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import stage_release as release


class ReleaseTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.full, self.light = [self.root / (f + ".apk") for f in ("full", "light")]
        self.out = self.root/"output"
        self.payloads = {}
        with zipfile.ZipFile(self.full,"w") as apk:
            for n,root in enumerate(sorted(release.DEPLOY.glob("*/INFO"))):
                b = io.BytesIO()
                with tarfile.open(fileobj=b,mode="w") as tar:
                    for rel in ("INFO","conf/resource"):
                        entry = root.parent/rel
                        if not entry.exists(): continue
                        data = entry.read_bytes(); m = tarfile.TarInfo(rel); m.size=len(data)
                        tar.addfile(m,io.BytesIO(data))
                self.payloads[release.spk_name(root.read_bytes())] = b.getvalue()
                apk.writestr(f"assets/not-its-real-name-{n}.spk",b.getvalue())
        with zipfile.ZipFile(self.light,"w") as apk:
            apk.writestr("lib/keep.so",b"fixture")
        self.identity = ("com.synohub","730","0.7.30-fixture",release.OFFICIAL_CERT)

    def stage(self, extras=()):
        return release.stage(self.full,self.light,Path(),self.out,release.OFFICIAL_CERT,"730","0.7.30-fixture",extras)

    def test_identity_differences_fail_before_writing(self):
        for i,value in enumerate(("other.app","731","different","0"*64)):
            other = list(self.identity); other[i]=value
            with self.subTest(field=i), patch.object(release,"apk_identity",side_effect=(self.identity,tuple(other))), self.assertRaisesRegex(ValueError,"must have the same"):
                self.stage()
        self.assertFalse(self.out.exists())

    def test_both_editions_manual_info_names_and_repeatable_asset_manifest(self):
        with patch.object(release,"apk_identity",return_value=self.identity),patch.object(release,"run",return_value="independent auditor stub") as audit:
            self.stage()
            self.assertEqual(set(p.name for p in self.out.glob("*.spk")),set(self.payloads))
            for name,bits in self.payloads.items(): self.assertEqual((self.out/name).read_bytes(),bits)
            src=self.root/"Native-source-fixture.zip";src.write_bytes(b"fixture")
            self.stage([src])
            existing=self.out/src.name;stamp=existing.stat().st_mtime_ns
            self.stage([existing]);self.assertEqual(stamp,existing.stat().st_mtime_ns)
            self.assertEqual(len(audit.call_args.args[0]),4)
            with self.assertRaisesRegex(ValueError,"SHA256SUMS covers"):
                self.stage()
        sums=(self.out/"SHA256SUMS").read_text().splitlines()
        self.assertEqual(len(sums),len(self.payloads)+3)
        for line in sums:
            h,name=line.split("  "); self.assertEqual(release.digest(self.out/name),h)

if __name__ == "__main__":
    unittest.main()
