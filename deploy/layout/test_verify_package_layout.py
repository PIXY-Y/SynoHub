"""First-install gate regression cases. Run: python -m unittest discover -s deploy/layout"""
import io
import json
from pathlib import Path
import tarfile
import tempfile
import unittest
import zipfile

import verify_package_layout as gate


def info(pid):
    return f'package="{pid}"\nversion="1.0"\n'.encode()


def resource(*names):
    return json.dumps({"data-share": {"shares": [{"name": name} for name in names]}}).encode()


def spk(pid, declaration=None, extra=()):
    entries = [("INFO", info(pid))]
    if declaration is not None:
        entries.append(("conf/resource", declaration))
    output = io.BytesIO()
    with tarfile.open(fileobj=output, mode="w") as tar:
        for name, data in [*entries, *extra]:
            member = tarfile.TarInfo(name)
            member.size = len(data)
            tar.addfile(member, io.BytesIO(data))
    output.seek(0)
    return output


class PackageLayoutTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)

    def source(self, folder, pid, declaration=None):
        root = self.root / folder
        root.mkdir(parents=True)
        (root / "INFO").write_bytes(info(pid))
        if declaration is not None:
            (root / "conf").mkdir()
            (root / "conf/resource").write_bytes(declaration)
        return root

    def test_new_package_and_private_package_need_no_registration(self):
        self.source("plug-ins/future/public", "Tomorrow", resource("SynoHub"))
        self.source("plug-ins/future/internal", "Internal")
        new = gate.source_packages(self.root)
        self.assertEqual(new, {"Tomorrow": {"SynoHub"}, "Internal": set()})
        self.assertEqual(gate.packaged_spk(spk("Internal"), "internal.spk", new), "Internal")
        self.assertEqual(gate.packaged_spk(spk("Tomorrow", resource("SynoHub")), "tomorrow.spk", new), "Tomorrow")

    def test_new_bad_package_not_in_build_list_is_still_found(self):
        self.source("old/known", "Known", resource("SynoHub"))
        self.source("new/in/another/subtree", "New", resource("SynoHub", "NewSharedDir"))
        with self.assertRaisesRegex(ValueError, "NewSharedDir"):
            gate.source_packages(self.root)

    def test_orphan_resource_and_builder_do_not_disappear(self):
        for marker in ("conf/resource", "build_spk.py"):
            with self.subTest(marker=marker), tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                path = root / marker
                path.parent.mkdir(exist_ok=True)
                path.write_text("{}")
                with self.assertRaisesRegex(ValueError, "without INFO"):
                    gate.source_packages(root)

    def test_rejects_case_alias_duplicates_and_malformed_declarations(self):
        for data in (resource("SYNOHUB"), resource("synohub"), resource("SynoHub", "SynoHub"),
                     b'{"data-share":{},"data-share":{"shares":[]}}',
                     b'{"data-share":{"shares":{}}}', b'{"data-share":{"shares":[{}]}}', b'not JSON'):
            with self.subTest(resource=data), self.assertRaisesRegex(ValueError, "invalid conf/resource"):
                gate.public_shares(data, "test")

    def test_actual_spk_must_match_source(self):
        source = {"Drive": {"SynoHub"}}
        for artifact in (spk("Drive"), spk("Drive", resource("OldShare")), spk("Unknown", resource("SynoHub")),
                         spk("Drive", resource("SynoHub"), [("./conf/resource", resource("OldShare"))])):
            with self.subTest(), self.assertRaises(ValueError):
                gate.packaged_spk(artifact, "wrong.spk", source)

    def test_lifecycle_cannot_register_separate_share(self):
        root = self.source("future", "Future")
        script = b"/usr/syno/sbin/synoshare --add ExtraShare a b c\n"
        (root / "scripts").mkdir()
        (root / "scripts/postinst").write_bytes(script)
        with self.assertRaisesRegex(ValueError, "install hook"):
            gate.source_packages(self.root)
        with self.assertRaisesRegex(ValueError, "install hook"):
            gate.packaged_spk(spk("Future", extra=[("scripts/postinst", script)]), "rebuilt.spk", {"Future": set()})

    def test_apk_scans_spks_even_outside_customary_asset_names(self):
        path = self.root / "candidate.apk"
        with zipfile.ZipFile(path, "w") as archive:
            archive.writestr("assets/standard.spk", spk("Drive", resource("SynoHub")).read())
            archive.writestr("assets/future/more/deep/misnamed.SPK", spk("Retired").read())
        with self.assertRaisesRegex(ValueError, "Retired has no active source"):
            gate.packaged_apk(path, {"Drive": {"SynoHub"}})

    def test_apk_without_packages_fails(self):
        path = self.root / "candidate.apk"
        with zipfile.ZipFile(path, "w") as archive:
            archive.writestr("assets/metadata", b"not a package")
        with self.assertRaisesRegex(ValueError, "no SPK"):
            gate.packaged_apk(path, {})

    def test_light_accepts_empty_only_even_outside_standard_assets(self):
        path = self.root / "light.apk"
        with zipfile.ZipFile(path, "w") as archive:
            archive.writestr("lib/arm64-v8a/keep.so", b"native runtime")
        self.assertEqual(gate.packaged_apk(path, {"Drive": set()}, "light"), [])
        with zipfile.ZipFile(path, "a") as archive:
            archive.writestr("res/raw/forgotten.SPK", spk("Drive").read())
        with self.assertRaisesRegex(ValueError, "Light must not contain"):
            gate.packaged_apk(path, {"Drive": set()}, "light")

    def test_full_requires_each_active_id_exactly_once(self):
        path = self.root / "full.apk"
        sources = {"BT": set(), "Drive": set()}
        with zipfile.ZipFile(path, "w") as archive:
            archive.writestr("assets/BT.spk", spk("BT").read())
        with self.assertRaisesRegex(ValueError, "Full needs exactly one"):
            gate.packaged_apk(path, sources, "full")
        with zipfile.ZipFile(path, "a") as archive:
            archive.writestr("assets/old-filename.spk", spk("Drive").read())
        self.assertCountEqual(gate.packaged_apk(path, sources, "full"), sources)
        with zipfile.ZipFile(path, "a") as archive:
            archive.writestr("assets/other.spk", spk("Drive").read())
        with self.assertRaisesRegex(ValueError, "Full needs exactly one"):
            gate.packaged_apk(path, sources, "full")

    def test_empty_registry_all_orders_private_only_and_any_subset(self):
        policies = {p: frozenset({"SynoHub"}) for p in ("Future", "Current", "Other")}
        policies["Private"] = frozenset()
        self.assertEqual(gate.model_install_orders(list(policies), policies), (24, 64))
        self.assertEqual(gate.model_install_orders(["Private"], policies), (1, 1))
        with self.assertRaisesRegex(ValueError, "unexpected public shares"):
            gate.model_install_orders(["Future", "Bad"], {**policies, "Bad": {"Bad"}})


if __name__ == "__main__":
    unittest.main()
