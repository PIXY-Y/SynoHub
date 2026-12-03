#!/bin/sh
# DSM supplies the request environment to its session validator. Never derive
# the identity from HTTP headers or REMOTE_USER supplied to this CGI.
PATH=/bin:/usr/bin
export PATH
printf 'Cache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\n'
fail() {
    printf 'Status: %s\r\nContent-Type: text/plain; charset=utf-8\r\n\r\n%s\n' "$1" "$2"
    exit 0
}

if [ "${REQUEST_METHOD:-}" != POST ]; then
    printf 'Allow: POST\r\n'
    fail '405 Method Not Allowed' '请从 SynoHub Connect 配对页面下载。'
fi
# Only the package page's same-origin fetch sets this header. No cross-origin
# preflight or CORS response is served.
[ "${HTTP_X_SYNOHUB_EXPORT:-}" = 'pairing' ] || fail '403 Forbidden' '请从 DSM 配对页面操作。'

user=$(/usr/syno/synoman/webman/modules/authenticate.cgi </dev/null 2>/dev/null) ||
    fail '401 Unauthorized' '请先登录 DSM，再重新打开配对页面。'
case "$user" in ''|-*|*[[:cntrl:]]*) fail '401 Unauthorized' 'DSM 登录已失效，请重新登录。' ;; esac
admin_gid=$(awk -F: '$1 == "administrators" && $3 ~ /^[0-9]+$/ {print $3; exit}' /etc/group)
[ -n "$admin_gid" ] || fail '403 Forbidden' '无法验证 DSM 管理员组。'
gids=$(id -G "$user" 2>/dev/null) || fail '403 Forbidden' '仅 DSM 管理员可以导出配对文件。'
case " $gids " in
    *" $admin_gid "*) ;;
    *) fail '403 Forbidden' '仅 DSM 管理员可以导出配对文件。' ;;
esac

profile=/var/packages/SynoHubConnect/var/client.toml
if [ -S "${profile%/*}/pair.sock" ]; then
    # HTTP runs under DSM's web account: never grant that account access to the secret file.
    content=$(printf '%s' "${HTTP_COOKIE:-}" | curl -fsS --noproxy '*' --max-time 9 --unix-socket "${profile%/*}/pair.sock" --data-binary @- http://localhost/browser) || fail '403 Forbidden' '请重新登录 DSM 后配对。'
else
    content=$(cat "$profile" 2>/dev/null) || fail '503 Service Unavailable' '配对文件尚未就绪，请在套件中心检查服务状态。'
fi
[ -n "$content" ] || fail '503 Service Unavailable' '配对文件尚未就绪。'
printf 'Content-Type: text/plain; charset=utf-8\r\nContent-Disposition: attachment; filename="client.toml"\r\n\r\n'
printf '%s\n' "$content"
