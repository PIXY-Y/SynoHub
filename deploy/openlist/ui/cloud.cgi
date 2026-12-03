#!/bin/sh
# Relay a single JSON control request through DSM; no file data or upstream tokens.
printf 'Content-Type: application/json\r\nCache-Control: no-store\r\n\r\n'
[ "${REQUEST_METHOD:-}" = POST ] && [ "${HTTP_X_SYNOHUB_CLOUD:-}" = 1 ] || { printf '{"code":403}'; exit; }
case "${CONTENT_LENGTH:-}" in ''|*[!0-9]*) printf '{"code":400}'; exit;; esac
[ "$CONTENT_LENGTH" -le 65536 ] || { printf '{"code":413}'; exit; }
head -c "$CONTENT_LENGTH" | curl --silent --show-error --noproxy '*' --max-time 55 --unix-socket /var/packages/SynoHubOpenList/var/control.sock -H 'Content-Type: application/json' --data-binary @- http://localhost/control

