#!/bin/sh
printf 'Content-Type: application/json\r\nCache-Control: no-store\r\n\r\n'
[ "${REQUEST_METHOD:-}" = POST ] && [ "${HTTP_X_SYNOHUB_PAIR:-}" = 1 ] || { printf '{"code":403}'; exit; }
case "${CONTENT_LENGTH:-}" in ''|*[!0-9]*) printf '{"code":400}'; exit;; esac
[ "$CONTENT_LENGTH" -le 4096 ] || { printf '{"code":413}'; exit; }
head -c "$CONTENT_LENGTH" | curl --silent --noproxy '*' --max-time 9 --unix-socket /var/packages/SynoHubConnect/var/pair.sock -H 'Content-Type: application/json' --data-binary @- http://localhost/pair
