#!/bin/sh
# Relay DSM-authenticated control JSON or one bounded phone-upload chunk.
printf 'Content-Type: application/json\r\nCache-Control: no-store\r\n\r\n'
[ "${REQUEST_METHOD:-}" = POST ] && [ "${HTTP_X_SYNOHUB_CLOUD:-}" = 1 ] || { printf '{"code":403}'; exit; }
case "${CONTENT_LENGTH:-}" in ''|*[!0-9]*) printf '{"code":400}'; exit;; esac
case "${CONTENT_TYPE:-}" in
    application/octet-stream) ctype=application/octet-stream; cap=4198400 ;;
    *) ctype=application/json; cap=65536 ;;
esac
[ "$CONTENT_LENGTH" -le "$cap" ] || { printf '{"code":413}'; exit; }
head -c "$CONTENT_LENGTH" | curl --silent --show-error --noproxy '*' --max-time 55 --unix-socket /var/packages/SynoHubOpenList/var/control.sock -H "Content-Type: $ctype" --data-binary @- http://localhost/control

