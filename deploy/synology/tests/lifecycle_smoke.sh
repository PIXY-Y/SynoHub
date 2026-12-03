#!/bin/sh
# Linux only. Root creates an offline namespace and then drops all privileges;
# the actual SPK hooks and core run as UID 65534, using only a temporary appvar.
# Usage: sh lifecycle_smoke.sh /absolute/path/to/easytier-core [path/to/pair-service]
set -eu
if [ "${1:-}" != packaged ]; then
    src=$(cd "$(dirname "$0")/.." && pwd)
    core=$(realpath "${1:?pass the EasyTier 2.6.4 Linux core path}")
    stage=$(mktemp -d)
    trap 'rm -rf "$stage"' EXIT
    mkdir -p "$stage/target/bin" "$stage/var" "$stage/other"
    cp "$core" "$src/package/bin/init-config.sh" "$stage/target/bin/"
    cp "${2:-$(dirname "$core")/pair-service}" "$stage/target/bin/pair-service"
    cp "$src/scripts/start-stop-status" "$src/scripts/postinst" "$src/scripts/postuninst" "$0" "$stage/"
    chmod 755 "$stage" "$stage/target/bin/"* "$stage/start-stop-status" "$stage/postinst" "$stage/postuninst"
    chown 65534:65534 "$stage/var" "$stage/other"
    chmod 700 "$stage/var" "$stage/other"
    unshare --net -- sh -ec '
        ip link set lo up
        cd "$1"
        exec setpriv --reuid=65534 --regid=65534 --clear-groups --no-new-privs \
            sh lifecycle_smoke.sh packaged
    ' -- "$stage"
    exit
fi
[ "$(id -u)" = 65534 ]
[ "$(ip -o link show | awk -F": " '{print $2}')" = lo ]
export SYNOPKG_PKGDEST="$PWD/target" SYNOPKG_PKGVAR="$PWD/var"
./postinst
init=./target/bin/init-config.sh
for file in identity server.toml client.toml; do
    [ "$(stat -c %a "var/$file")" = 600 ]
done
[ "$(awk 'NR==2 {print length}' var/identity)" = 64 ]
cp var/identity var/first-identity
cp var/client.toml var/first-profile
"$init" "$PWD/other"
! cmp -s other/identity var/identity || exit 1
"$init" "$PWD/var" 5443
grep -Fqx 'tcp_whitelist = ["5443"]' var/server.toml
grep -Fqx 'nas_port = 5443' var/client.toml
! grep -q '^ipv4' var/client.toml || exit 1
grep -Fqx 'dhcp = true' var/client.toml
cmp -s var/identity var/first-identity
printf '%s\n' 'PASS: private 0600 profiles; new installs get different identities; port changes retain keys; client uses DHCP'
./start-stop-status status && exit 1
[ "$?" = 3 ]
./start-stop-status start
trap './start-stop-status stop' EXIT
./start-stop-status status
pid=$(cat var/easytier.pid)
[ "$(awk '/^Uid:/ {print $2}' "/proc/$pid/status")" = 65534 ]
[ "$(awk '/^CapEff:/ {print $2}' "/proc/$pid/status")" = 0000000000000000 ]
# Exactly one listening TCP socket: RPC. Hole punching may create outbound
# sockets, but the isolated namespace doesn't have an external interface.
awk 'FNR>1 && $4=="0A" {n++; if ($2 !~ /^0100007F:/) bad=1} END {exit (bad || n!=1)}' /proc/net/tcp /proc/net/tcp6
./start-stop-status start
[ "$(cat var/easytier.pid)" = "$pid" ]
./start-stop-status stop
./start-stop-status status && exit 1
[ "$?" = 3 ]
./start-stop-status start
cmp -s var/first-profile var/client.toml
./start-stop-status status
./start-stop-status stop
trap - EXIT
printf '%s\n' 'PASS: real unprivileged core installs, starts, reports status, starts idempotently, stops and restarts; only TCP listener was loopback RPC'
SYNOPKG_PKG_STATUS=UPGRADE ./postuninst
./postinst
cmp -s var/identity var/first-identity
SYNOPKG_PKG_STATUS=UNINSTALL ./postuninst
[ ! -e var/identity ] && [ ! -e var/server.toml ] && [ ! -e var/client.toml ] || exit 1
./postinst
! cmp -s var/identity var/first-identity || exit 1
printf '%s\n' 'PASS: upgrade retains identity; uninstall removes private pairing, reinstall creates a new identity'
