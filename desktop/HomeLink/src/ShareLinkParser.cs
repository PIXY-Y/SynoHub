using System;
using System.Collections;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Net;
using System.Text;
using System.Text.RegularExpressions;
using System.Web.Script.Serialization;

namespace SynoHubConnect
{
    public sealed class PortForwardEntry
    {
        public string Name;
        public int LocalPort;
        public string RemoteHost;
        public int RemotePort;

        public PortForwardEntry()
        {
            Name = "";
            RemoteHost = "";
        }
    }

    public sealed class ParsedShareProfile
    {
        public string SourceFormat;
        public string Name;
        public bool UseHttps;
        public string LanHost;
        public int LanPort;
        public string NetworkName;
        public string NetworkSecret;
        public List<string> Peers;
        public string NasVirtualIp;
        public int NasPort;
        public int LocalForwardPort;
        public string LocalIpv4;
        public List<PortForwardEntry> ExtraForwards;

        public ParsedShareProfile()
        {
            SourceFormat = "";
            Name = "SynoHub NAS";
            UseHttps = false;
            LanHost = "";
            LanPort = 5000;
            NetworkName = "";
            NetworkSecret = "";
            Peers = new List<string>(ShareLinkParser.DefaultBootstrapPeers);
            NasVirtualIp = "";
            NasPort = 5000;
            LocalForwardPort = 15000;
            LocalIpv4 = "";
            ExtraForwards = new List<PortForwardEntry>();
        }

        public string EffectiveScheme()
        {
            return UseHttps ? "https" : "http";
        }

        public string MaskedSecret()
        {
            if (string.IsNullOrEmpty(NetworkSecret)) return "(无密钥)";
            if (NetworkSecret.Length <= 4) return "****";
            return NetworkSecret.Substring(0, 2) + "***" + NetworkSecret.Substring(NetworkSecret.Length - 2);
        }

        public bool HasValidTunnelTarget()
        {
            return !string.IsNullOrEmpty(NetworkName)
                && !string.IsNullOrEmpty(NasVirtualIp)
                && NasPort >= 1 && NasPort <= 65535;
        }

        public bool HasLanTarget()
        {
            return !string.IsNullOrEmpty(LanHost)
                && LanPort >= 1 && LanPort <= 65535;
        }

        public bool HasAnyTarget()
        {
            return HasValidTunnelTarget() || HasLanTarget();
        }
    }

    public static class ShareLinkParser
    {
        public const string InvitePrefix = "synohub://join/";

        public static readonly string[] DefaultBootstrapPeers = new string[]
        {
            "tcp://easytier.weiai.org.cn:11010",
            "wss://et.chinokou.cn:443",
            "tcp://et1.fuis.top:11010",
            "tcp://dreamlife.indevs.in:11010"
        };

        private static readonly Regex InviteRegex = new Regex(
            @"synohub://join/([A-Za-z0-9_\-]+)",
            RegexOptions.Compiled);

        private static readonly Regex Ipv4Regex = new Regex(
            @"^\d{1,3}(?:\.\d{1,3}){3}$",
            RegexOptions.Compiled);

        private static readonly Regex QuotedItemRegex = new Regex(
            @"""([^""]+)""|'([^']+)'",
            RegexOptions.Compiled);

        private static readonly Regex EnvLineRegex = new Regex(
            @"(?:^|[\s\-])(ET_NETWORK_NAME|ET_NETWORK_SECRET|ET_IPV4|ET_PEERS)\s*[:=]\s*[""']?([^""'\r\n]+?)[""']?\s*$",
            RegexOptions.Compiled);

        public static ParsedShareProfile Parse(string rawText)
        {
            string text = (rawText ?? "").Trim();
            if (text.Length == 0)
            {
                throw new FormatException("请先粘贴 SynoHub 分享链接、JSON 或 EasyTier 配置。");
            }

            Match inviteMatch = InviteRegex.Match(text);
            if (inviteMatch.Success)
            {
                string token = inviteMatch.Groups[1].Value;
                string decodedJson = DecodeBase64UrlUtf8(token);
                ParsedShareProfile profile = ParseJson(decodedJson, true);
                profile.SourceFormat = "SynoHub 分享链接";
                return profile;
            }

            if (text.StartsWith("{"))
            {
                ParsedShareProfile profile = ParseJson(text, false);
                profile.SourceFormat = "SynoHub JSON";
                return profile;
            }

            if (LooksLikeCli(text))
            {
                return ParseCli(text);
            }

            if (LooksLikeEnvOrCompose(text))
            {
                return ParseEnvOrCompose(text);
            }

            if (LooksLikeToml(text))
            {
                return ParseToml(text);
            }

            ParsedShareProfile lanProfile;
            if (TryParseLanDirect(text, out lanProfile))
            {
                return lanProfile;
            }

            throw new FormatException(
                "未识别的配置格式。请粘贴 SynoHub 分享链接（synohub://join/...）、局域网地址（如 192.168.1.10:5000）、导出 JSON、EasyTier TOML、Compose YAML 或 easytier-core 命令。");
        }

        public static string BuildRuntimeToml(ParsedShareProfile cfg, bool useTunMode, int resolvedLocalPort)
        {
            if (cfg == null) throw new ArgumentNullException("cfg");
            if (string.IsNullOrEmpty(cfg.NetworkName))
                throw new InvalidOperationException("缺少 EasyTier 网络名称（networkName）。");
            if (string.IsNullOrEmpty(cfg.NasVirtualIp))
                throw new InvalidOperationException("缺少群晖虚拟 IP（nasVirtualIp）。");

            List<string> peers = (cfg.Peers != null ? cfg.Peers : new List<string>())
                .Select(p => (p ?? "").Trim())
                .Where(p => p.Length > 0)
                .Distinct(StringComparer.OrdinalIgnoreCase)
                .ToList();
            if (peers.Count == 0)
            {
                peers.AddRange(DefaultBootstrapPeers);
            }

            StringBuilder sb = new StringBuilder();
            sb.AppendLine("instance_name = \"synohub_win\"");
            if (string.IsNullOrEmpty(cfg.LocalIpv4))
            {
                sb.AppendLine("dhcp = true");
            }
            else
            {
                sb.AppendLine("dhcp = false");
                sb.AppendLine("ipv4 = \"" + EscapeToml(cfg.LocalIpv4.Trim()) + "\"");
            }
            sb.AppendLine("listeners = [\"udp://0.0.0.0:0\"]");

            if (useTunMode)
            {
                sb.AppendLine("routes = [\"" + EscapeToml(cfg.NasVirtualIp.Trim()) + "/32\"]");
            }
            sb.AppendLine();

            foreach (string peer in peers)
            {
                sb.AppendLine("[[peer]]");
                sb.AppendLine("uri = \"" + EscapeToml(peer) + "\"");
                sb.AppendLine();
            }

            if (!useTunMode)
            {
                HashSet<int> usedPorts = new HashSet<int>();
                usedPorts.Add(resolvedLocalPort);

                sb.AppendLine("[[port_forward]]");
                sb.AppendLine("proto = \"tcp\"");
                sb.AppendLine("bind_addr = \"127.0.0.1:" + resolvedLocalPort + "\"");
                sb.AppendLine("dst_addr = \"" + EscapeToml(cfg.NasVirtualIp.Trim()) + ":" + cfg.NasPort + "\"");
                sb.AppendLine();

                if (cfg.ExtraForwards != null)
                {
                    foreach (PortForwardEntry rule in cfg.ExtraForwards)
                    {
                        if (rule == null || string.IsNullOrEmpty(rule.RemoteHost)) continue;
                        if (rule.LocalPort < 1 || rule.LocalPort > 65535) continue;
                        if (rule.RemotePort < 1 || rule.RemotePort > 65535) continue;
                        if (!usedPorts.Add(rule.LocalPort)) continue;

                        sb.AppendLine("[[port_forward]]");
                        sb.AppendLine("proto = \"tcp\"");
                        sb.AppendLine("bind_addr = \"127.0.0.1:" + rule.LocalPort + "\"");
                        sb.AppendLine("dst_addr = \"" + EscapeToml(rule.RemoteHost.Trim()) + ":" + rule.RemotePort + "\"");
                        sb.AppendLine();
                    }
                }
            }

            sb.AppendLine("[network_identity]");
            sb.AppendLine("network_name = \"" + EscapeToml(cfg.NetworkName.Trim()) + "\"");
            sb.AppendLine("network_secret = \"" + EscapeToml(cfg.NetworkSecret ?? "") + "\"");
            sb.AppendLine();

            sb.AppendLine("[flags]");
            sb.AppendLine("default_protocol = \"udp\"");
            sb.AppendLine("no_tun = " + (useTunMode ? "false" : "true"));
            sb.AppendLine("enable_ipv6 = true");
            sb.AppendLine("disable_p2p = false");
            sb.AppendLine("p2p_only = false");
            sb.AppendLine("disable_tcp_hole_punching = false");
            sb.AppendLine("disable_udp_hole_punching = false");
            sb.AppendLine("disable_upnp = true");
            sb.AppendLine("disable_relay_data = true");
            sb.AppendLine("relay_network_whitelist = \"\"");
            sb.AppendLine("relay_all_peer_rpc = false");
            sb.AppendLine("mtu = 1280");
            sb.AppendLine("multi_thread = true");
            sb.AppendLine("multi_thread_count = 4");
            sb.AppendLine("enable_quic_proxy = true");
            sb.AppendLine("stun_servers = [\"stun.douyucdn.cn:18000\", \"stun.hitv.com:3478\", \"stun.chat.bilibili.com:3478\", \"211.159.178.231:8489\", \"txt:stun.easytier.cn\"]");

            return sb.ToString();
        }

        public static string SanitizeLogLine(string line, string secret)
        {
            string result = line ?? "";
            if (!string.IsNullOrEmpty(secret))
            {
                result = result.Replace(secret, "***");
            }
            return Regex.Replace(
                result,
                @"(network_secret\s*[:=]\s*[""']?)[^\s,""'\}]+([""']?)",
                "$1***$2",
                RegexOptions.IgnoreCase);
        }

        private static ParsedShareProfile ParseJson(string jsonText, bool familyInvite)
        {
            JavaScriptSerializer serializer = new JavaScriptSerializer();
            Dictionary<string, object> root = serializer.Deserialize<Dictionary<string, object>>(jsonText);
            if (root == null) throw new FormatException("JSON 格式无效。");

            ParsedShareProfile profile = new ParsedShareProfile();
            string name = OptString(root, "name");
            if (!string.IsNullOrEmpty(name)) profile.Name = name;

            bool? useHttps = OptBool(root, "useHttps");
            if (useHttps.HasValue) profile.UseHttps = useHttps.Value;

            string lanHost = OptString(root, "lanHost");
            if (!string.IsNullOrEmpty(lanHost)) profile.LanHost = lanHost.Trim();

            int? lanPort = OptInt(root, "lanPort");
            if (lanPort.HasValue && lanPort.Value >= 1 && lanPort.Value <= 65535)
            {
                profile.LanPort = lanPort.Value;
            }
            else if (profile.UseHttps)
            {
                profile.LanPort = 5001;
            }

            Dictionary<string, object> et = OptDict(root, "easyTier");
            if (et != null)
            {
                profile.NetworkName = (OptString(et, "networkName") ?? "").Trim();
                profile.NetworkSecret = OptString(et, "networkSecret") ?? "";
                profile.NasVirtualIp = StripCidr(OptString(et, "nasVirtualIp") ?? "");

                int? nasPort = OptInt(et, "nasPort");
                if (nasPort.HasValue && nasPort.Value >= 1 && nasPort.Value <= 65535)
                {
                    profile.NasPort = nasPort.Value;
                }
                else
                {
                    profile.NasPort = profile.UseHttps ? 5001 : (lanPort.HasValue ? lanPort.Value : 5000);
                }

                int? localPort = OptInt(et, "localForwardPort");
                if (localPort.HasValue && localPort.Value >= 1024 && localPort.Value <= 65535)
                {
                    profile.LocalForwardPort = localPort.Value;
                }

                if (!familyInvite)
                {
                    string ipv4 = StripCidr(OptString(et, "ipv4") ?? "");
                    profile.LocalIpv4 = ipv4;
                }

                List<string> peers = OptStringList(et, "peers");
                if (peers.Count > 0) profile.Peers = peers;

                object extraObj;
                if (et.TryGetValue("extraForwards", out extraObj) && extraObj is ArrayList)
                {
                    ArrayList list = (ArrayList)extraObj;
                    foreach (object item in list)
                    {
                        Dictionary<string, object> ruleDict = item as Dictionary<string, object>;
                        if (ruleDict == null) continue;
                        string rHost = StripCidr(OptString(ruleDict, "remoteHost") ?? "");
                        int? rPort = OptInt(ruleDict, "remotePort");
                        int? lPort = OptInt(ruleDict, "localPort");
                        if (string.IsNullOrEmpty(rHost) || !rPort.HasValue || !lPort.HasValue) continue;
                        PortForwardEntry entry = new PortForwardEntry();
                        entry.Name = OptString(ruleDict, "name") ?? ("服务:" + rPort.Value);
                        entry.LocalPort = lPort.Value;
                        entry.RemoteHost = rHost;
                        entry.RemotePort = rPort.Value;
                        profile.ExtraForwards.Add(entry);
                    }
                }
            }

            if (!profile.HasAnyTarget())
            {
                throw new FormatException("分享配置中既没有局域网地址，也缺少 EasyTier 网络名称/虚拟 IP。");
            }
            return profile;
        }

        private static ParsedShareProfile ParseCli(string text)
        {
            List<string> tokens = TokenizeCli(text.Replace("\\\r\n", " ").Replace("\\\n", " "));
            ParsedShareProfile profile = new ParsedShareProfile();
            profile.SourceFormat = "EasyTier 命令";
            List<string> peers = new List<string>();

            for (int i = 0; i < tokens.Count; i++)
            {
                string tok = tokens[i];
                string flag = tok;
                string inlineVal = null;
                if (tok.StartsWith("--") && tok.Contains("="))
                {
                    int eq = tok.IndexOf('=');
                    flag = tok.Substring(0, eq);
                    inlineVal = tok.Substring(eq + 1);
                }

                Func<string> takeVal = delegate()
                {
                    if (inlineVal != null) return inlineVal;
                    if (i + 1 < tokens.Count && !tokens[i + 1].StartsWith("-"))
                    {
                        i++;
                        return tokens[i];
                    }
                    return null;
                };

                if (flag == "--network-name")
                {
                    string v = takeVal();
                    if (v != null) profile.NetworkName = v.Trim();
                }
                else if (flag == "--network-secret")
                {
                    string v = takeVal();
                    if (v != null) profile.NetworkSecret = v;
                }
                else if (flag == "-p" || flag == "--peers")
                {
                    string v = takeVal();
                    if (v != null)
                    {
                        foreach (string p in v.Split(','))
                        {
                            string pt = p.Trim();
                            if (pt.Length > 0) peers.Add(pt);
                        }
                    }
                }
                else if (flag == "-i" || flag == "--ipv4")
                {
                    string v = takeVal();
                    if (v != null) profile.NasVirtualIp = StripCidr(v);
                }
            }

            if (peers.Count > 0) profile.Peers = peers.Distinct(StringComparer.OrdinalIgnoreCase).ToList();
            if (!profile.HasValidTunnelTarget())
            {
                throw new FormatException("命令行中缺少 --network-name 或群晖虚拟 IP（-i）。");
            }
            return profile;
        }

        private static ParsedShareProfile ParseEnvOrCompose(string text)
        {
            ParsedShareProfile profile = new ParsedShareProfile();
            profile.SourceFormat = "Compose / 环境变量";
            List<string> peers = new List<string>();

            string[] lines = text.Split(new string[] { "\r\n", "\n" }, StringSplitOptions.None);
            foreach (string rawLine in lines)
            {
                string line = rawLine.Trim();
                int commentIdx = line.IndexOf(" #", StringComparison.Ordinal);
                if (commentIdx >= 0) line = line.Substring(0, commentIdx);
                Match m = EnvLineRegex.Match(line);
                if (!m.Success) continue;

                string key = m.Groups[1].Value;
                string val = m.Groups[2].Value.Trim().TrimEnd(',', '"', '\'');
                if (key == "ET_NETWORK_NAME") profile.NetworkName = val;
                else if (key == "ET_NETWORK_SECRET") profile.NetworkSecret = val;
                else if (key == "ET_IPV4") profile.NasVirtualIp = StripCidr(val);
                else if (key == "ET_PEERS")
                {
                    foreach (string p in val.Split(','))
                    {
                        string pt = p.Trim();
                        if (pt.Length > 0) peers.Add(pt);
                    }
                }
            }

            if (peers.Count > 0) profile.Peers = peers.Distinct(StringComparer.OrdinalIgnoreCase).ToList();
            if (!profile.HasValidTunnelTarget())
            {
                throw new FormatException("环境变量中缺少 ET_NETWORK_NAME 或群晖虚拟 IP（ET_IPV4）。");
            }
            return profile;
        }

        private static ParsedShareProfile ParseToml(string text)
        {
            ParsedShareProfile profile = new ParsedShareProfile();
            profile.SourceFormat = "EasyTier TOML";
            List<string> activeLines = new List<string>();
            string[] lines = text.Split(new string[] { "\r\n", "\n" }, StringSplitOptions.None);
            foreach (string rawLine in lines)
            {
                int hashIdx = IndexOfUnquotedHash(rawLine);
                string clean = (hashIdx >= 0 ? rawLine.Substring(0, hashIdx) : rawLine).Trim();
                if (clean.Length > 0) activeLines.Add(clean);
            }

            string cleanToml = string.Join("\n", activeLines.ToArray());
            string explicitNasIp = "";
            string routeHostIp = "";
            string tomlIpv4 = "";
            List<string> parsedPeers = new List<string>();

            foreach (string line in activeLines)
            {
                string v;
                int n;
                bool b;
                if ((v = ExtractQuotedValue(line, "network_name")) != null) profile.NetworkName = v.Trim();
                if ((v = ExtractQuotedValue(line, "network_secret")) != null) profile.NetworkSecret = v;
                if ((v = ExtractQuotedValue(line, "ipv4")) != null) tomlIpv4 = StripCidr(v);
                if ((v = ExtractQuotedValue(line, "nas_virtual_ip")) != null) explicitNasIp = StripCidr(v);
                if (TryExtractIntValue(line, "nas_port", out n) && n >= 1 && n <= 65535) profile.NasPort = n;
                if (TryExtractBoolValue(line, "use_https", out b)) profile.UseHttps = b;
                if ((v = ExtractQuotedValue(line, "uri")) != null && v.Trim().Length > 0) parsedPeers.Add(v.Trim());
                if ((v = ExtractQuotedValue(line, "name")) != null && v.Trim().Length > 0) profile.Name = v.Trim();
            }

            Match peersArray = Regex.Match(cleanToml, @"\bpeers\s*=\s*\[(.*?)\]", RegexOptions.Singleline);
            if (peersArray.Success)
            {
                foreach (Match item in QuotedItemRegex.Matches(peersArray.Groups[1].Value))
                {
                    string val = (item.Groups[1].Value.Length > 0 ? item.Groups[1].Value : item.Groups[2].Value).Trim();
                    if (val.Length > 0) parsedPeers.Add(val);
                }
            }

            Match routesArray = Regex.Match(cleanToml, @"\broutes\s*=\s*\[(.*?)\]", RegexOptions.Singleline);
            if (routesArray.Success)
            {
                List<string> routeItems = new List<string>();
                foreach (Match item in QuotedItemRegex.Matches(routesArray.Groups[1].Value))
                {
                    string val = (item.Groups[1].Value.Length > 0 ? item.Groups[1].Value : item.Groups[2].Value).Trim();
                    if (val.Length > 0) routeItems.Add(val);
                }
                string exact32 = routeItems.FirstOrDefault(r => r.EndsWith("/32") && Ipv4Regex.IsMatch(StripCidr(r)));
                if (exact32 != null) routeHostIp = StripCidr(exact32);
                else routeHostIp = routeItems.Select(StripCidr).FirstOrDefault(r => Ipv4Regex.IsMatch(r)) ?? "";
            }

            profile.NasVirtualIp =
                !string.IsNullOrEmpty(explicitNasIp) ? explicitNasIp :
                !string.IsNullOrEmpty(routeHostIp) ? routeHostIp :
                tomlIpv4;

            if (parsedPeers.Count > 0)
            {
                profile.Peers = parsedPeers.Distinct(StringComparer.OrdinalIgnoreCase).ToList();
            }
            if (!profile.HasValidTunnelTarget())
            {
                throw new FormatException("TOML 配置中缺少 network_name 或群晖虚拟 IP（routes / nas_virtual_ip）。");
            }
            return profile;
        }

        private static bool LooksLikeCli(string text)
        {
            return text.Contains("--network-name") || text.Contains("easytier-core");
        }

        private static bool LooksLikeEnvOrCompose(string text)
        {
            return text.Contains("ET_NETWORK_NAME") || (text.Contains("easytier") && text.Contains("services:"));
        }

        private static bool LooksLikeToml(string text)
        {
            return text.Contains("network_name") || text.Contains("[[peer]]") || text.Contains("[network_identity]");
        }

        private static bool TryParseLanDirect(string text, out ParsedShareProfile profile)
        {
            profile = null;
            if (string.IsNullOrEmpty(text) || text.Contains("\n") || text.Contains("\r")) return false;
            string trimmed = text.Trim();
            if (trimmed.Contains(" ") || trimmed.Contains("\t")) return false;

            if (trimmed.StartsWith("http://", StringComparison.OrdinalIgnoreCase)
                || trimmed.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
            {
                Uri uri;
                if (!Uri.TryCreate(trimmed, UriKind.Absolute, out uri) || string.IsNullOrEmpty(uri.Host))
                {
                    return false;
                }
                bool isHttps = uri.Scheme.Equals("https", StringComparison.OrdinalIgnoreCase);
                int port = uri.IsDefaultPort ? (isHttps ? 5001 : 5000) : uri.Port;
                if (port < 1 || port > 65535) return false;

                ParsedShareProfile p = new ParsedShareProfile();
                p.SourceFormat = "局域网直连地址";
                p.Name = uri.Host;
                p.UseHttps = isHttps;
                p.LanHost = uri.Host;
                p.LanPort = port;
                p.Peers = new List<string>();
                profile = p;
                return true;
            }

            Match ipMatch = Regex.Match(trimmed, @"^(\d{1,3}(?:\.\d{1,3}){3})(?::(\d{1,5}))?/?$");
            if (ipMatch.Success)
            {
                IPAddress ip;
                if (!IPAddress.TryParse(ipMatch.Groups[1].Value, out ip)) return false;
                int port = 5000;
                if (ipMatch.Groups[2].Success)
                {
                    if (!int.TryParse(ipMatch.Groups[2].Value, NumberStyles.Integer, CultureInfo.InvariantCulture, out port) || port < 1 || port > 65535)
                        return false;
                }
                ParsedShareProfile p = new ParsedShareProfile();
                p.SourceFormat = "局域网直连地址";
                p.Name = ipMatch.Groups[1].Value;
                p.UseHttps = port == 5001;
                p.LanHost = ipMatch.Groups[1].Value;
                p.LanPort = port;
                p.Peers = new List<string>();
                profile = p;
                return true;
            }

            Match hostPortMatch = Regex.Match(trimmed, @"^([A-Za-z0-9\-\.]+)(?::(\d{1,5}))?/?$");
            if (hostPortMatch.Success)
            {
                string host = hostPortMatch.Groups[1].Value;
                bool hasPort = hostPortMatch.Groups[2].Success;
                bool looksLocalHost = host.Equals("localhost", StringComparison.OrdinalIgnoreCase)
                    || host.EndsWith(".local", StringComparison.OrdinalIgnoreCase)
                    || host.EndsWith(".lan", StringComparison.OrdinalIgnoreCase);
                if (!hasPort && !looksLocalHost) return false;
                int port = 5000;
                if (hasPort)
                {
                    if (!int.TryParse(hostPortMatch.Groups[2].Value, NumberStyles.Integer, CultureInfo.InvariantCulture, out port) || port < 1 || port > 65535)
                        return false;
                }
                ParsedShareProfile p = new ParsedShareProfile();
                p.SourceFormat = "局域网直连地址";
                p.Name = host;
                p.UseHttps = port == 5001;
                p.LanHost = host;
                p.LanPort = port;
                p.Peers = new List<string>();
                profile = p;
                return true;
            }

            return false;
        }

        private static string DecodeBase64UrlUtf8(string token)
        {
            string b64 = token.Replace('-', '+').Replace('_', '/');
            int mod = b64.Length % 4;
            if (mod == 2) b64 += "==";
            else if (mod == 3) b64 += "=";
            else if (mod == 1) throw new FormatException("分享链接长度无效。");

            try
            {
                byte[] bytes = Convert.FromBase64String(b64);
                return Encoding.UTF8.GetString(bytes);
            }
            catch (FormatException)
            {
                throw new FormatException("分享链接内容损坏或不是有效的 SynoHub 邀请。");
            }
        }

        private static string OptString(Dictionary<string, object> dict, string key)
        {
            object val;
            if (dict != null && dict.TryGetValue(key, out val) && val is string)
            {
                return (string)val;
            }
            return null;
        }

        private static int? OptInt(Dictionary<string, object> dict, string key)
        {
            object val;
            if (dict == null || !dict.TryGetValue(key, out val) || val == null) return null;
            if (val is int) return (int)val;
            if (val is long) return (int)(long)val;
            if (val is double) return (int)(double)val;
            int parsed;
            if (int.TryParse(val.ToString(), NumberStyles.Integer, CultureInfo.InvariantCulture, out parsed))
                return parsed;
            return null;
        }

        private static bool? OptBool(Dictionary<string, object> dict, string key)
        {
            object val;
            if (dict == null || !dict.TryGetValue(key, out val) || val == null) return null;
            if (val is bool) return (bool)val;
            bool parsed;
            if (bool.TryParse(val.ToString(), out parsed)) return parsed;
            return null;
        }

        private static Dictionary<string, object> OptDict(Dictionary<string, object> dict, string key)
        {
            object val;
            if (dict != null && dict.TryGetValue(key, out val))
            {
                return val as Dictionary<string, object>;
            }
            return null;
        }

        private static List<string> OptStringList(Dictionary<string, object> dict, string key)
        {
            List<string> result = new List<string>();
            object val;
            if (dict != null && dict.TryGetValue(key, out val) && val is ArrayList)
            {
                foreach (object item in (ArrayList)val)
                {
                    string s = item as string;
                    if (s != null && s.Trim().Length > 0) result.Add(s.Trim());
                }
            }
            return result;
        }

        private static string StripCidr(string ip)
        {
            if (string.IsNullOrEmpty(ip)) return "";
            string trimmed = ip.Trim();
            int slash = trimmed.IndexOf('/');
            return slash >= 0 ? trimmed.Substring(0, slash) : trimmed;
        }

        private static string ExtractQuotedValue(string line, string key)
        {
            Match m = Regex.Match(line, "^" + Regex.Escape(key) + @"\s*=\s*(?:""([^""]*)""|'([^']*)')$");
            if (!m.Success) return null;
            return m.Groups[1].Value.Length > 0 ? m.Groups[1].Value : m.Groups[2].Value;
        }

        private static bool TryExtractIntValue(string line, string key, out int value)
        {
            value = 0;
            Match m = Regex.Match(line, "^" + Regex.Escape(key) + @"\s*=\s*(\d+)$");
            return m.Success && int.TryParse(m.Groups[1].Value, NumberStyles.Integer, CultureInfo.InvariantCulture, out value);
        }

        private static bool TryExtractBoolValue(string line, string key, out bool value)
        {
            value = false;
            Match m = Regex.Match(line, "^" + Regex.Escape(key) + @"\s*=\s*(true|false)$", RegexOptions.IgnoreCase);
            return m.Success && bool.TryParse(m.Groups[1].Value, out value);
        }

        private static int IndexOfUnquotedHash(string line)
        {
            bool inSingle = false;
            bool inDouble = false;
            for (int i = 0; i < line.Length; i++)
            {
                char ch = line[i];
                if (ch == '\'' && !inDouble) inSingle = !inSingle;
                else if (ch == '"' && !inSingle) inDouble = !inDouble;
                else if (ch == '#' && !inSingle && !inDouble) return i;
            }
            return -1;
        }

        private static List<string> TokenizeCli(string cmd)
        {
            List<string> result = new List<string>();
            StringBuilder current = new StringBuilder();
            bool inSingle = false;
            bool inDouble = false;
            foreach (char ch in cmd)
            {
                if (ch == '\'' && !inDouble) inSingle = !inSingle;
                else if (ch == '"' && !inSingle) inDouble = !inDouble;
                else if (char.IsWhiteSpace(ch) && !inSingle && !inDouble)
                {
                    if (current.Length > 0)
                    {
                        result.Add(current.ToString());
                        current.Length = 0;
                    }
                }
                else
                {
                    current.Append(ch);
                }
            }
            if (current.Length > 0) result.Add(current.ToString());
            return result;
        }

        private static string EscapeToml(string value)
        {
            return (value ?? "").Replace("\\", "\\\\").Replace("\"", "\\\"");
        }
    }
}
