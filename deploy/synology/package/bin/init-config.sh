#!/bin/sh
# Generate private configuration as the DSM package user. Only the pairing
# profile is downloadable; neither passwords nor an installation-wide key ship.
set -eu
umask 077
state=${1:?missing package var directory}
port=${2:-}
if [ -z "$port" ] && [ -r /etc/synoinfo.conf ]; then
    port=$(sed -n 's/^secure_admin_port="\([0-9][0-9]*\)"$/\1/p' /etc/synoinfo.conf)
fi
port=${port:-5001}
case "$port" in *[!0-9]*|0*) echo "Invalid DSM HTTPS port" >&2; exit 1;; esac
[ "$port" -le 65535 ] || { echo "Invalid DSM HTTPS port" >&2; exit 1; }
cd "$state"

# Identity survives package upgrades and HTTPS port changes. A hard link
# publishes only a complete record, even if two install/start hooks overlap.
tmp=$(mktemp -d .synohub.XXXXXX)
trap 'rm -f "$tmp/identity" "$tmp/server.toml" "$tmp/client.toml" "$tmp/default" "$tmp/old" "$tmp/nas" "$tmp/phone"; rmdir "$tmp"' EXIT
trap 'exit 1' HUP INT TERM
random_hex() { od -An -N "$1" -tx1 /dev/urandom | tr -d ' \n'; }
if [ ! -f identity ]; then
    name=synohub-$(random_hex 8)
    secret=$(random_hex 32)
    set -- $(od -An -N 2 -tu1 /dev/urandom)
    [ "${#secret}" -eq 64 ] && [ "${#name}" -eq 24 ] && [ "$#" -eq 2 ] || exit 1
    addr=10.$((128 + $1 % 112)).$2.1
    printf '%s\n' "$name" "$secret" "$addr" > "$tmp/identity"
    ln "$tmp/identity" identity 2>/dev/null || [ -f identity ]
fi
{ IFS= read -r name && IFS= read -r secret && IFS= read -r addr; } < identity || exit 1
cat > "$tmp/default" <<'EOF'
[[peer]]
uri = "tcp://dreamlife.indevs.in:11010"
[[peer]]
uri = "wss://easytier-us.slarker.me:11011"
EOF
printf '%s\n' '[[peer]]' 'uri = "tcp://public.easytier.top:11010"' > "$tmp/old"
# r3 generated one exact peer. Treat any other peer block as an administrator's config.
read_peers() {
    awk '/^[[:space:]]*\[/{inside=($0 ~ /^[[:space:]]*\[\[peer\]\][[:space:]]*(#.*)?$/)}
         inside && $0 !~ /^[[:space:]]*($|#)/ {print}' "$1"
}
peers=$tmp/default
if [ -f server.toml ]; then
    read_peers server.toml > "$tmp/nas"
    if ! cmp -s "$tmp/nas" "$tmp/old" && ! cmp -s "$tmp/nas" "$tmp/default"; then peers=$tmp/nas; fi
fi
phone_peers=$peers
if [ -f client.toml ]; then
    read_peers client.toml > "$tmp/phone"
    if ! cmp -s "$tmp/phone" "$tmp/old" && ! cmp -s "$tmp/phone" "$tmp/default"; then
        phone_peers=$tmp/phone
        if [ "$peers" = "$tmp/default" ]; then peers=$phone_peers; fi
    fi
fi
shared() {
    cat "$1"
    cat <<EOF

[network_identity]
network_name = "$name"
network_secret = "$secret"

[flags]
enable_ipv6 = true
disable_upnp = true
disable_p2p = false
disable_tcp_hole_punching = false
disable_udp_hole_punching = false
disable_relay_data = true
relay_network_whitelist = ""
relay_all_peer_rpc = false
enable_exit_node = false
EOF
}
{
    cat <<EOF
instance_name = "synohub-connect"
hostname = "synohub-nas"
ipv4 = "$addr/24"
dhcp = false
listeners = []
tcp_whitelist = ["$port"]
udp_whitelist = ["0"]

EOF
    shared "$peers"
    echo 'no_tun = true'
} > "$tmp/server.toml"
{
    cat <<EOF
# Private SynoHub pairing profile. Share only with members of this NAS.
dhcp = true
routes = ["$addr/32"]
nas_port = $port
listeners = []

EOF
    shared "$phone_peers"
} > "$tmp/client.toml"
mv -f "$tmp/server.toml" server.toml
mv -f "$tmp/client.toml" client.toml
