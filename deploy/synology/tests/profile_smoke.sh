#!/bin/sh
# Supply a disposable scratch directory; never reads or writes an existing installation.
set -eu
gen=$1
suite=$(mktemp -d "$2/connect-profiles.XXXXXX")
trap 'rm -rf "$suite"' EXIT
mkdir "$suite/a" "$suite/b"
sh "$gen" "$suite/a" 5443
sh "$gen" "$suite/b" 5555
if cmp -s "$suite/a/identity" "$suite/b/identity"; then echo "identities match"; exit 1; fi
if cmp -s "$suite/a/client.toml" "$suite/b/client.toml"; then echo "profiles match"; exit 1; fi
cp "$suite/a/identity" "$suite/previous"
sh "$gen" "$suite/a" 7443
cmp "$suite/a/identity" "$suite/previous"
for f in "$suite/a/server.toml" "$suite/a/client.toml"; do
  [ "$(stat -c %a "$f")" = 600 ]; grep -Fqx 'listeners = []' "$f"; grep -Fqx 'disable_upnp = true' "$f"
  grep -Fqx 'disable_relay_data = true' "$f"; grep -Fqx 'enable_exit_node = false' "$f"
  grep -Fqx 'disable_p2p = false' "$f"
done
grep -Fqx 'nas_port = 7443' "$suite/a/client.toml"
echo 'PASS: distinct private identities, upgrade retained keys, HTTPS port updated, no listeners/UPnP/relay/exit, P2P enabled'
