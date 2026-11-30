#!/bin/sh
# Local fixtures only; replace absolute DSM paths in a scratch copy, never in the package.
set -eu
umask 077
here=$(CDPATH= cd -- "$(dirname "$0")/../package/ui" && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
printf 'administrators:x:401:\nusers:x:100:\n' > "$tmp/groups"
cat > "$tmp/auth" <<'END'
#!/bin/sh
printf '%s' "$FIXTURE_USER"
exit "$FIXTURE_AUTH_STATUS"
END
cat > "$tmp/groups-of" <<'END'
#!/bin/sh
[ "$1" = -G ] || exit 1
case "$2" in
    administrator) echo "100 401" ;;
    member) echo "100 4010" ;;
    *) exit 1 ;;
esac
END
chmod 700 "$tmp/auth" "$tmp/groups-of"
sed -e "s|/usr/syno/synoman/webman/modules/authenticate.cgi|$tmp/auth|g" \
    -e "s|/etc/group|$tmp/groups|g" -e "s|id -G|$tmp/groups-of -G|g" \
    -e "s|/var/packages/SynoHubConnect/var/client.toml|$tmp/client.toml|g" \
    "$here/pairing.cgi" > "$tmp/pairing.cgi"
printf 'network_secret = "sentinel-only-in-fixture"\n' > "$tmp/client.toml"
[ "$(stat -c %a "$tmp/client.toml")" = 600 ]
export FIXTURE_AUTH_STATUS=0

test_case() {
    user=$1 method=$2 header=$3 expected=$4
    FIXTURE_USER="$user" REQUEST_METHOD="$method" HTTP_X_SYNOHUB_EXPORT="$header" \
        REMOTE_USER=administrator HTTP_X_FORWARDED_USER=administrator \
        sh "$tmp/pairing.cgi" > "$tmp/out"
    grep -q '^Cache-Control: no-store' "$tmp/out"
    if [ "$expected" = 200 ]; then
        grep -q '^Content-Disposition: attachment' "$tmp/out"
        grep -q 'sentinel-only-in-fixture' "$tmp/out"
    else
        grep -q "^Status: $expected" "$tmp/out"
        if grep -q 'sentinel-only-in-fixture' "$tmp/out"; then exit 1; fi
    fi
}
test_case '' POST pairing 401
test_case member POST pairing 403
test_case administrator GET '' 405
test_case administrator OPTIONS '' 405
test_case administrator POST '' 403
FIXTURE_AUTH_STATUS=1 test_case administrator POST pairing 401
test_case administrator POST pairing 200
rm "$tmp/client.toml"
test_case administrator POST pairing 503
echo 'PASS: 8 pairing CGI scenarios (authenticated membership, methods, cache and failures)'
