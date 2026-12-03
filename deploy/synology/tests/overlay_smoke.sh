#!/bin/sh
# Two real EasyTier processes and two loopback TLS services. No NAS, Android
# device, public discovery peer, DNS or physical network interface is used.
# Usage (Linux root or CAP_SYS_ADMIN + CAP_NET_ADMIN):
#   sh overlay_smoke.sh /absolute/path/to/easytier-core [relay]
# The relay variant needs easytier-cli beside the core; it adds an independent
# third node and forces both clients to use it (P2P disabled only in the test).
set -eu
core=$(realpath "${1:?pass the EasyTier 2.6.4 Linux core path}")
generator=$(realpath "$(dirname "$0")/../package/bin/init-config.sh")
if [ "${2:-}" != isolated ]; then
    exec unshare --net -- sh "$0" "$core" isolated "${2:-direct}"
fi
mode=${3:-direct}
only_loopback() { [ "$(ip -o link show | awk -F': ' '{print $2}')" = lo ]; }
only_loopback || { echo "expected an isolated network namespace" >&2; exit 1; }
ip link set lo up
("$core" --version | grep -F '2.6.4') || exit 1
umask 077
dir=$(mktemp -d)
nas= client= dsm= other= relay=
cleanup() {
    for pid in "$nas" "$client" "$dsm" "$other" "$relay"; do
        if [ -n "$pid" ]; then kill "$pid" 2>/dev/null || :; fi
    done
    wait 2>/dev/null || :
    cd /
    rm -rf "$dir"
}
trap cleanup EXIT
trap 'exit 1' INT TERM
cd "$dir"
mkdir package-var
sh "$generator" "$dir/package-var" 5001
# Replace only the bootstrap on the NAS copy. The namespace has no external route.
awk '/^\[\[peer\]\]$/ {p=1; if(!seen++){ print "[[peer]]"; print "uri = \"tcp://127.0.0.1:23300\"" }; next}
     /^\[/ {p=0} !p {print}' package-var/server.toml >nas.toml
[ "$(grep '^uri = ' nas.toml)" = 'uri = "tcp://127.0.0.1:23300"' ] || exit 1
profile=package-var/client.toml
net=$(sed -n 's/^network_name = "\([^"]*\)"$/\1/p' "$profile")
key=$(sed -n 's/^network_secret = "\([^"]*\)"$/\1/p' "$profile")
addr=$(sed -n 's@^routes = \["\([^"]*\)/32"\]$@\1@p' "$profile")
port=$(sed -n 's/^nas_port = //p' "$profile")
[ -n "$net" ] && [ "${#key}" -eq 64 ] && [ -n "$addr" ] && [ "$port" = 5001 ] || exit 1
printf 'synohub-private-fixture-%s\n' "$(openssl rand -hex 12)" > proof.txt
openssl req -new -x509 -newkey rsa:2048 -nodes -days 1 -subj '/CN=loopback-fixture' \
    -addext 'subjectAltName=IP:127.0.0.1' -keyout server.key -out server.pem >/dev/null 2>&1
openssl s_server -quiet -WWW -accept 127.0.0.1:5001 -cert server.pem -key server.key > dsm.log 2>&1 & dsm=$!
openssl s_server -quiet -WWW -accept 127.0.0.1:5099 -cert server.pem -key server.key > other.log 2>&1 & other=$!
fetch() { curl --noproxy '*' --cacert server.pem --max-time 2 -fsS "https://127.0.0.1:$1/proof.txt" 2>/dev/null; }
await_marker() {
    i=0
    while [ "$i" -lt 30 ]; do
        if [ "$(fetch "$1" || :)" = "$(cat proof.txt)" ]; then return 0; fi
        i=$((i+1)); sleep 0.2
    done
    return 1
}
await_marker 5001 && await_marker 5099 || { echo 'TLS fixtures failed to start' >&2; exit 1; }
if ip -4 route get "$addr" >/dev/null 2>&1; then echo 'virtual address has a kernel route' >&2; exit 1; fi
if [ "$mode" = relay ]; then
    cli="$(dirname "$core")/easytier-cli"
    # The seed has a distinct identity and never receives the private key.
    "$core" --no-tun --hostname fixture-public --network-name public-fixture \
        --network-secret dummy-public-key --listeners tcp://127.0.0.1:23300 \
        --rpc-portal 127.0.0.1:23302 --stun-servers --stun-servers-v6 >relay.log 2>&1 & relay=$!
    cat >phone.toml <<EOF
instance_name = "synohub"
dhcp = true
listeners = ["udp://0.0.0.0:0"]
[[peer]]
uri = "tcp://127.0.0.1:23300"
[[port_forward]]
proto = "tcp"
bind_addr = "127.0.0.1:23501"
dst_addr = "$addr:$port"
[[port_forward]]
proto = "tcp"
bind_addr = "127.0.0.1:23599"
dst_addr = "$addr:5099"
[network_identity]
network_name = "$net"
network_secret = "$key"
[flags]
no_tun = true
enable_ipv6 = true
disable_p2p = false
p2p_only = false
disable_upnp = true
disable_relay_data = true
relay_network_whitelist = ""
relay_all_peer_rpc = false
EOF
    "$core" --config-file phone.toml --disable-p2p --rpc-portal 127.0.0.1:23301 \
        --stun-servers --stun-servers-v6 >client.log 2>&1 & client=$!
    set -- --disable-p2p
else
    # Direct mode: client acts as both the private seed and an Android stand-in.
    "$core" --hostname fixture-android --no-tun --dhcp \
        --network-name "$net" --network-secret "$key" --rpc-portal 127.0.0.1:23301 \
        --listeners tcp://127.0.0.1:23300 --stun-servers --stun-servers-v6 \
        --port-forward "tcp://127.0.0.1:23501/$addr:$port" \
                       "tcp://127.0.0.1:23599/$addr:5099" >client.log 2>&1 & client=$!
    set --
fi
"$core" --config-file nas.toml --rpc-portal 127.0.0.1:0 \
    --stun-servers --stun-servers-v6 "$@" >nas.log 2>&1 & nas=$!
if ! await_marker 23501; then
    echo 'no-tun HTTPS forwarding failed' >&2
    tail -n 12 client.log nas.log | grep -vi secret >&2
    exit 1
fi
printf '%s\n' "PASS: package config + imported phone credentials + DHCP: verified TLS payload via client 127.0.0.1:23501 -> overlay $addr:$port"
# The pinned core prints cfg.dump(), which serializes parsed flags (not raw
# source text); a misspelled input flag is discarded by TomlConfigLoader.
for flag in disable_upnp disable_relay_data; do
    grep -Eq "^$flag = true$" nas.log || { echo "core did not apply $flag" >&2; exit 1; }
done
printf '%s\n' 'PASS: running core retained disable_upnp and disable_relay_data in its normalized flags'
if fetch 23599 >/dev/null; then echo 'unlisted port accepted' >&2; exit 1; fi
printf '%s\n' 'PASS: live TLS service at :5099 is blocked through the overlay'
if [ "$mode" = relay ]; then
    "$cli" -p 127.0.0.1:23301 --no-trunc peer list >routes.txt
    grep -F "$addr" routes.txt | grep -i relay || { cat routes.txt >&2; exit 1; }
    for node in nas client; do
        for flag in disable_p2p disable_upnp disable_relay_data; do grep -Fqx "$flag = true" "$node.log" || exit 1; done
    done
    kill "$relay"; wait "$relay" 2>/dev/null || :; relay=
    if fetch 23501 >/dev/null; then echo 'still connected after stopping sole relay' >&2; exit 1; fi
    kill -0 "$nas" && kill -0 "$client" && await_marker 5001 || exit 1
    echo 'PASS: foreign third-party relay was required; stopping it breaks HTTPS while NAS, mobile core and local DSM all remain up'
    exit 0
fi
kill "$nas"; wait "$nas" 2>/dev/null || :; nas=
if fetch 23501 >/dev/null; then echo 'traffic bypassed the stopped NAS node' >&2; exit 1; fi
await_marker 5001 || exit 1
only_loopback || exit 1
printf '%s\n' 'PASS: stopping NAS peer breaks the tunnel but local DSM fixture stays up; only loopback exists, no TUN or external route'
