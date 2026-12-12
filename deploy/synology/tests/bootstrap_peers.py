"""Run offline from any directory with Python 3.11+ and POSIX sh on PATH."""
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import tomllib
import unittest

ROOT = Path(__file__).resolve().parents[3]
GEN = ROOT / "deploy/synology/package/bin/init-config.sh"
OLD = "tcp://public.easytier.top:11010"
OLD4 = ["tcp://dreamlife.indevs.in:11010", "wss://easytier-us.slarker.me:11011"]
NEW = [
    "tcp://easytier.weiai.org.cn:11010",
    "wss://et.chinokou.cn:443",
    "tcp://et1.fuis.top:11010",
    "tcp://dreamlife.indevs.in:11010",
]


class BootstrapPeers(unittest.TestCase):
    def test_generated_profiles_match_app_and_preserve_existing_identity_and_custom_peers(self):
        android = (ROOT / "core/network/src/main/java/com/synohub/core/network/NetworkModels.kt").read_text(encoding="utf-8")
        literal = re.search(r"val CONNECT_BOOTSTRAP_PEERS = listOf\(([^)]+)\)", android).group(1)
        self.assertEqual(re.findall(r'"([^"]+)"', literal), NEW)
        self.assertEqual(json.loads((ROOT/"synohub-config.example.json").read_text(encoding="utf-8"))["easyTier"]["peers"], NEW)
        with tempfile.TemporaryDirectory() as d:
            folder = Path(d)
            identity = b"synohub-0011223344556677\n" + b"1"*64 + b"\n10.190.23.1\n"
            (folder/"identity").write_bytes(identity)
            generator = folder / "generate.sh"
            generator.write_bytes(GEN.read_bytes().replace(b"\r\n", b"\n"))
            paths = [folder/"server.toml", folder/"client.toml"]

            def expect(peers):
                subprocess.run([os.environ.get("SH", "sh"), "generate.sh", ".", "5001"], cwd=folder, check=True)
                self.assertEqual((folder/"identity").read_bytes(), identity)
                for path in paths:
                    cfg = tomllib.loads(path.read_text(encoding="utf-8"))
                    self.assertEqual([p["uri"] for p in cfg["peer"]], peers)
                    self.assertEqual(cfg["network_identity"], dict(network_name="synohub-0011223344556677",network_secret="1"*64))
                    self.assertEqual(cfg["flags"]["mtu"], 1280)
                    self.assertFalse(cfg["flags"]["disable_kcp_input"])
                    self.assertTrue(cfg["flags"]["disable_upnp"] and cfg["flags"]["disable_relay_data"])
                    self.assertEqual(cfg["listeners"], ["udp://0.0.0.0:0"])
                    self.assertEqual(cfg["stun_servers"], [
                        "stun.douyucdn.cn:18000",
                        "stun.hitv.com:3478",
                        "stun.chat.bilibili.com:3478",
                        "211.159.178.231:8489",
                        "txt:stun.easytier.cn",
                    ])

            def set_peers(path, peers):
                txt = path.read_text(encoding="utf-8")
                peers_toml = "".join(f'[[peer]]\nuri = "{p}"\n' for p in peers)
                path.write_text(re.sub(r'(?ms)^\[\[peer\]\].*?(?=^\[network_identity\])', peers_toml+"\n",txt),encoding="utf-8",newline="\n")

            expect(NEW)
            for f in paths: set_peers(f, [OLD])
            expect(NEW)
            for f in paths: set_peers(f, OLD4)
            expect(NEW)
            custom = [OLD,"tcp://my-private-bootstrap.invalid:11010"]
            set_peers(paths[0],custom)
            expect(custom)
            expect(custom)


if __name__ == "__main__":
    unittest.main()
