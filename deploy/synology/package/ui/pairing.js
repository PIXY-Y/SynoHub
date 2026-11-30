"use strict";

// Read the small, fixed layout written by bin/init-config.sh, not arbitrary TOML.
function phoneProfile(toml, lanHost) {
  const networkName = /^network_name\s*=\s*"([^"\r\n]+)"\s*$/m.exec(toml)?.[1];
  const networkSecret = /^network_secret\s*=\s*"([^"\r\n]+)"\s*$/m.exec(toml)?.[1];
  const nasVirtualIp = /^routes\s*=\s*\[\s*"([\d.]+)\/32"\s*\]/m.exec(toml)?.[1];
  const port = Number(/^nas_port\s*=\s*(\d+)\s*$/m.exec(toml)?.[1]);
  const peers = Array.from(toml.matchAll(/^uri\s*=\s*"([^"\r\n]+)"\s*$/gm), match => match[1]);
  if (!networkName || !networkSecret || !nasVirtualIp || !(port >= 1 && port <= 65535) || !peers.length) {
    throw new Error("配对文件不完整，请在套件中心重新启动 SynoHub Connect 后重试。");
  }
  return {
    name: "我的群晖", lanHost, lanPort: port, useHttps: true, routePreference: "AUTO",
    easyTier: { enabled: true, networkName, networkSecret, nasVirtualIp, nasPort: port, peers, ipv4: "" }
  };
}

const button = document.getElementById("download");
const statusLine = document.getElementById("status");
button.addEventListener("click", async () => {
  button.disabled = true;
  try {
    if (location.protocol !== "https:") throw new Error("请通过群晖局域网 HTTPS 地址登录 DSM，再打开本页下载。");
    const headers = { "X-SynoHub-Export": "pairing" };
    const token = new URLSearchParams(location.search).get("SynoToken");
    if (token) headers["X-SYNO-TOKEN"] = token;
    const r = await fetch("pairing.cgi", {
      method: "POST", headers, credentials: "same-origin", mode: "same-origin", cache: "no-store",
      redirect: "error"
    });
    if (!r.ok) {
      const messages = {
        401: "DSM 登录已过期。请重新登录，再从 DSM 主菜单打开本页。",
        403: "只有 DSM administrators 组成员可以导出配对文件。",
        503: "配对文件尚未就绪，请在套件中心检查 SynoHub Connect 的运行状态。"
      };
      throw new Error(messages[r.status] || "DSM 未能导出配对文件，请重新打开本页。");
    }
    const profile = phoneProfile(await r.text(), location.hostname);
    const url = URL.createObjectURL(new Blob([JSON.stringify(profile, null, 2)], { type: "application/json" }));
    const link = document.createElement("a");
    link.href = url;
    link.download = "synohub-pairing.json";
    document.body.append(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    statusLine.textContent = "已发起下载。现在到手机 SynoHub 登录页导入 synohub-pairing.json。";
  } catch (e) {
    statusLine.textContent = e.message;
  } finally {
    button.disabled = false;
  }
});
