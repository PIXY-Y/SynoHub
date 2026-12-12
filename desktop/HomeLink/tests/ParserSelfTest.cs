using System;
using System.IO;
using System.Text;
using System.Web.Script.Serialization;
using SynoHubConnect;

namespace SynoHubConnectTests
{
    internal static class ParserSelfTest
    {
        private static void AssertTrue(bool cond, string msg)
        {
            if (!cond) throw new Exception("Assertion failed: " + msg);
        }

        private static void AssertEquals(string expected, string actual, string msg)
        {
            if (!string.Equals(expected, actual, StringComparison.Ordinal))
                throw new Exception(string.Format("{0}: expected '{1}', got '{2}'", msg, expected, actual));
        }

        public static void Main()
        {
            // 1. synohub://join/<base64url> embedded in chat prose
            string inviteJson = "{\"name\":\"Test-NAS\",\"lanHost\":\"192.168.1.10\",\"lanPort\":5000,\"useHttps\":false,\"easyTier\":{\"enabled\":true,\"networkName\":\"sample-net\",\"networkSecret\":\"secret-abc-123\",\"peers\":[\"tcp://peer1.example.invalid:11010\"],\"nasVirtualIp\":\"10.144.1.2\",\"nasPort\":5000,\"localForwardPort\":15000}}";
            string token = Convert.ToBase64String(Encoding.UTF8.GetBytes(inviteJson))
                .Replace('+', '-').Replace('/', '_').TrimEnd('=');
            string chatPaste = "这是我们家的 SynoHub 分享链接，打开就能连：synohub://join/" + token + " 记得保密！";

            ParsedShareProfile invite = ShareLinkParser.Parse(chatPaste);
            AssertEquals("Test-NAS", invite.Name, "invite.Name");
            AssertEquals("sample-net", invite.NetworkName, "invite.NetworkName");
            AssertEquals("secret-abc-123", invite.NetworkSecret, "invite.NetworkSecret");
            AssertEquals("10.144.1.2", invite.NasVirtualIp, "invite.NasVirtualIp");
            AssertEquals("15000", invite.LocalForwardPort.ToString(), "invite.LocalForwardPort");
            AssertTrue(invite.Peers.Count == 1 && invite.Peers[0] == "tcp://peer1.example.invalid:11010", "invite.Peers");

            // 2. SynoHub exported JSON
            string jsonExport = "{\"name\":\"StudioNAS\",\"useHttps\":true,\"easyTier\":{\"networkName\":\"studio-net\",\"networkSecret\":\"sec2\",\"nasVirtualIp\":\"10.10.10.2\",\"nasPort\":5001,\"extraForwards\":[{\"name\":\"Photos\",\"localPort\":15443,\"remoteHost\":\"10.10.10.2\",\"remotePort\":443}]}}";
            ParsedShareProfile jsonParsed = ShareLinkParser.Parse(jsonExport);
            AssertTrue(jsonParsed.UseHttps, "json.UseHttps");
            AssertEquals("https", jsonParsed.EffectiveScheme(), "json.Scheme");
            AssertEquals("5001", jsonParsed.NasPort.ToString(), "json.NasPort");
            AssertTrue(jsonParsed.ExtraForwards.Count == 1 && jsonParsed.ExtraForwards[0].LocalPort == 15443, "json.ExtraForwards");

            // 3. EasyTier TOML
            string tomlInput = "routes = [\"10.224.0.10/32\"]\n[[peer]]\nuri = \"wss://relay.example.invalid/\"\n[network_identity]\nnetwork_name = \"toml-net\"\nnetwork_secret = \"toml-sec\"";
            ParsedShareProfile tomlParsed = ShareLinkParser.Parse(tomlInput);
            AssertEquals("toml-net", tomlParsed.NetworkName, "toml.NetworkName");
            AssertEquals("10.224.0.10", tomlParsed.NasVirtualIp, "toml.NasVirtualIp");

            // 4. EasyTier CLI
            string cliInput = "easytier-core --network-name=cli-net --network-secret cli-sec -p tcp://a.invalid:11010,udp://b.invalid:11010 -i 10.9.8.7/24";
            ParsedShareProfile cliParsed = ShareLinkParser.Parse(cliInput);
            AssertEquals("cli-net", cliParsed.NetworkName, "cli.NetworkName");
            AssertEquals("10.9.8.7", cliParsed.NasVirtualIp, "cli.NasVirtualIp");
            AssertTrue(cliParsed.Peers.Count == 2, "cli.Peers");

            // 5. Docker Compose / ENV
            string envInput = "ET_NETWORK_NAME=env-net\nET_NETWORK_SECRET=env-sec\nET_IPV4=10.5.5.5\nET_PEERS=tcp://r.invalid:11010";
            ParsedShareProfile envParsed = ShareLinkParser.Parse(envInput);
            AssertEquals("env-net", envParsed.NetworkName, "env.NetworkName");
            AssertEquals("10.5.5.5", envParsed.NasVirtualIp, "env.NasVirtualIp");

            // 6. TOML generation check (both NoTun and TUN)
            string runtimeNoTun = ShareLinkParser.BuildRuntimeToml(invite, false, 15123);
            AssertTrue(runtimeNoTun.Contains("no_tun = true"), "runtimeNoTun.no_tun");
            AssertTrue(runtimeNoTun.Contains("bind_addr = \"127.0.0.1:15123\""), "runtimeNoTun.bind_addr");
            AssertTrue(runtimeNoTun.Contains("dst_addr = \"10.144.1.2:5000\""), "runtimeNoTun.dst_addr");

            string runtimeTun = ShareLinkParser.BuildRuntimeToml(invite, true, 5000);
            AssertTrue(runtimeTun.Contains("no_tun = false"), "runtimeTun.no_tun");
            AssertTrue(runtimeTun.Contains("routes = [\"10.144.1.2/32\"]"), "runtimeTun.routes");
            AssertTrue(runtimeTun.Contains("enable_quic_proxy = true"), "runtimeTun.quic");
            AssertTrue(runtimeTun.Contains("mtu = 1280"), "runtimeTun.mtu");
            AssertTrue(runtimeTun.Contains("multi_thread_count = 4"), "runtimeTun.multi_thread_count");
            AssertTrue(runtimeTun.Contains("stun.douyucdn.cn:18000"), "runtimeTun.stun");
            AssertTrue(runtimeNoTun.Contains("enable_quic_proxy = true"), "runtimeNoTun.quic");
            AssertTrue(runtimeNoTun.Contains("mtu = 1280"), "runtimeNoTun.mtu");
            AssertTrue(runtimeNoTun.Contains("multi_thread_count = 4"), "runtimeNoTun.multi_thread_count");
            AssertTrue(runtimeNoTun.Contains("stun.douyucdn.cn:18000"), "runtimeNoTun.stun");

            // 7. Secret log sanitization
            string masked = ShareLinkParser.SanitizeLogLine("connected network_secret=secret-abc-123 ok", "secret-abc-123");
            AssertTrue(!masked.Contains("secret-abc-123") && masked.Contains("***"), "SanitizeLogLine");

            // 8. Direct LAN address / URL support
            ParsedShareProfile lanIp = ShareLinkParser.Parse("192.168.124.20");
            AssertEquals("192.168.124.20", lanIp.LanHost, "lanIp.LanHost");
            AssertEquals("5000", lanIp.LanPort.ToString(), "lanIp.LanPort");
            AssertTrue(lanIp.HasLanTarget() && !lanIp.HasValidTunnelTarget(), "lanIp.Flags");

            ParsedShareProfile lanUrl = ShareLinkParser.Parse("https://nas.local:5001");
            AssertEquals("nas.local", lanUrl.LanHost, "lanUrl.LanHost");
            AssertEquals("5001", lanUrl.LanPort.ToString(), "lanUrl.LanPort");
            AssertTrue(lanUrl.UseHttps, "lanUrl.UseHttps");

            ParsedShareProfile lanOnlyJson = ShareLinkParser.Parse("{\"name\":\"HomeLAN\",\"lanHost\":\"192.168.1.9\",\"lanPort\":5000,\"useHttps\":false}");
            AssertEquals("192.168.1.9", lanOnlyJson.LanHost, "lanOnlyJson.LanHost");
            AssertTrue(lanOnlyJson.HasAnyTarget(), "lanOnlyJson.HasAnyTarget");

            string tempDir = Path.GetTempPath();
            File.WriteAllText(Path.Combine(tempDir, "homelink-generated-notun.toml"), runtimeNoTun, new UTF8Encoding(false));
            File.WriteAllText(Path.Combine(tempDir, "homelink-generated-tun.toml"), runtimeTun, new UTF8Encoding(false));

            Console.WriteLine("ALL 10 PARSER & LAN TESTS PASSED.");
        }
    }
}
