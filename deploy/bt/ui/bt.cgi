#!/bin/sh
# DSM's existing connection is the only entry. The worker validates the DSM SID.
printf 'Content-Type: application/json\r\nCache-Control: no-store\r\n\r\n'
[ "${REQUEST_METHOD:-}" = POST ] && [ "${HTTP_X_SYNOHUB_BT:-}" = 1 ] || { printf '{"code":403}'; exit; }
case "${CONTENT_LENGTH:-}" in ''|*[!0-9]*) printf '{"code":400}'; exit;; esac
[ "$CONTENT_LENGTH" -le 6291456 ] || { printf '{"code":413}'; exit; }
head -c "$CONTENT_LENGTH" | curl --silent --show-error --noproxy '*' --max-time 60 --unix-socket /var/packages/SynoHubBT/var/control.sock -H 'Content-Type: application/json' --data-binary @- http://localhost/control
