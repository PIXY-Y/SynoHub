import os, tempfile, unittest
from pathlib import Path
from migrate import perform, private_stage_acl

class MigrationTest(unittest.TestCase):
    def test_private_staging_cannot_inherit_other_packages_or_users(self):
        self.assertTrue(private_stage_acl("It's Linux mode"))
        self.assertTrue(private_stage_acl("[0] group:administrators:allow:rwxpdDaARWc--:fd--"))
        self.assertFalse(private_stage_acl("[0] user:SynoHubBT:allow:--x----------:fd--"))
        self.assertFalse(private_stage_acl("[0] everyone::allow:rwx----------:fd--"))
        self.assertFalse(private_stage_acl("error while reading ACL"))
    def test_stages_payload_privately_without_removing_or_overwriting(self):
        with tempfile.TemporaryDirectory() as work:
            vol=Path(work); old=vol/"SynoHubCloud"/"payload"; new=vol/"SynoHub"/"旧网盘数据"
            old.mkdir(parents=True)
            for n in ("one","two","three"):(old/n).mkdir()
            (old/"one"/"fixture").write_bytes(b"preserve me")
            copy=perform(vol,"cloud-payload","stage",fixture=True)
            self.assertEqual(1,copy["files"]); self.assertTrue((old/"one"/"fixture").is_file())
            self.assertFalse(new.exists())
            self.assertEqual(copy,perform(vol,"cloud-payload","verify",fixture=True))
            self.assertEqual(0o700,(vol/"@SynoHub-layout-private").stat().st_mode&0o777)
            (old/"two"/"new").write_bytes(b"new data")
            with self.assertRaises(ValueError):perform(vol,"cloud-payload","stage",fixture=True)
    def test_wrong_permissions_or_symlinks_reject_cutover(self):
        with tempfile.TemporaryDirectory() as work:
            vol=Path(work);src=vol/"SynoHubDrive";dst=vol/"SynoHub"/"网盘"
            src.mkdir(); dst.mkdir(parents=True)
            for d in (src,dst):
                (d/"client.toml").write_text("dummy",encoding="utf8")
            (src/"client.toml").chmod(0o600);(dst/"client.toml").chmod(0o644)
            with self.assertRaises(ValueError):perform(vol,"drive","compare-target",fixture=True)
            (dst/"client.toml").chmod(0o600)
            self.assertEqual(1,perform(vol,"drive","compare-target",fixture=True)["files"])
            (src/"alias").symlink_to(dst/"client.toml")
            with self.assertRaises(ValueError):perform(vol,"drive","plan",fixture=True)

if __name__=="__main__":unittest.main()
