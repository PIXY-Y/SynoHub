const { readFileSync } = require("node:fs");
const { join } = require("node:path");
const vm = require("node:vm");
const { execFileSync } = require("node:child_process");
const test = require("node:test");
const assert = require("node:assert/strict");
const code = readFileSync(join(__dirname, "../package/ui/pairing.js"), "utf8");
const toml = [
  'routes = ["10.155.17.1/32"]', 'nas_port = 7451', '[[peer]]', 'uri = "tcp://seed.example:11010"',
  '[network_identity]', 'network_name = "synohub-fixture"', 'network_secret = "test-key"'
].join("\n");
function page(protocol = "https:", result = 200, data = toml) {
  const view = { status: {}, button: {}, link: { click() { view.downloaded = true; }, remove() {} } };
  view.button.addEventListener = (_, click) => { view.click = click; };
  vm.runInNewContext(code, {
    document: {
      getElementById: id => id === "status" ? view.status : view.button,
      createElement: () => view.link, body: { append() {} }
    },
    location: { hostname: "nas.home.arpa", protocol, search: "" },
    URLSearchParams, Blob, URL: { createObjectURL(blob) { view.blob = blob; return "blob:test"; } },
    setTimeout() {},
    fetch: async (path, opts) => {
      view.request = { path, opts };
      return { status: result, ok: result === 200, text: async () => data };
    }
  });
  return view;
}
test("downloaded JSON uses the actual DSM HTTPS port and DHCP, with no account credentials", async () => {
  const view = page();
  await view.click();
  assert.equal(view.request.path, "pairing.cgi");
  assert.equal(view.request.opts.method, "POST");
  assert.equal(view.request.opts.mode, "same-origin");
  assert.equal(view.request.opts.credentials, "same-origin");
  assert.equal(view.request.opts.headers["X-SynoHub-Export"], "pairing");
  assert.equal(view.link.download, "synohub-pairing.json");
  assert.ok(view.downloaded);
  assert.deepEqual(JSON.parse(await view.blob.text()), {
    name: "我的群晖", lanHost: "nas.home.arpa", lanPort: 7451, useHttps: true, routePreference: "AUTO",
    easyTier: {
      enabled: true, networkName: "synohub-fixture", networkSecret: "test-key",
      nasVirtualIp: "10.155.17.1", nasPort: 7451, peers: ["tcp://seed.example:11010"], ipv4: ""
    }
  });
});
test("plain HTTP does not initiate an export", async () => {
  const view = page("http:");
  await view.click();
  assert.equal(view.request, undefined);
  assert.match(view.status.textContent, /HTTPS/);
});
test("missing configuration or admin permission never produces a download", async () => {
  for (const [status, value] of [[401, toml], [403, toml], [503, toml], [200, "network_secret = \"test-key\""]]) {
    const view = page("https:", status, value);
    await view.click();
    assert.ok(!view.downloaded);
    assert.ok(view.status.textContent);
    assert.ok(!view.status.textContent.includes("test-key"));
  }
});
test("a newly generated NAS identity is accepted without leaking it to test output", {
  skip: process.platform === "win32" && !process.env.SYNOHUB_TEST_WSL
}, async () => {
  const input = [
    "set -eu", "d=$(mktemp -d)", "trap 'rm -rf \"$d\"' EXIT",
    'sh deploy/synology/package/bin/init-config.sh "$d" 7443', 'cat "$d/client.toml"'
  ].join("\n") + "\n";
  const windows = process.platform === "win32";
  const generated = execFileSync(windows ? "wsl.exe" : "sh",
    windows ? ["-d", process.env.SYNOHUB_TEST_WSL, "--", "sh", "-s"] : ["-s"],
    { input, encoding: "utf8", cwd: join(__dirname, "../../..") });
  const view = page("https:", 200, generated);
  await view.click();
  const profile = JSON.parse(await view.blob.text());
  assert.equal(profile.lanPort, 7443);
  assert.equal(profile.easyTier.nasPort, 7443);
  assert.ok(/^[a-f0-9]{64}$/.test(profile.easyTier.networkSecret));
  assert.ok(/^10\.\d+\.\d+\.1$/.test(profile.easyTier.nasVirtualIp));
  assert.equal(profile.easyTier.ipv4, "");
});
