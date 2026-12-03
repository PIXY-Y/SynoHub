// Package alipan is an isolated OpenList hosted QR integration candidate. It is
// not imported by the DSM service and the SPK builder excludes subdirectories.
package alipan

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/http/cookiejar"
	"net/url"
	"time"
)

const host = "https://api.oplist.org"

// One cookie jar per grant: these are the broker's OAuth transaction cookies,
// not the user's web session. No browser cookies or application secrets are used.
type session struct {
	client *http.Client
	sid    string
	qr     string
}

// Reject redirects (including the unrelated browser-fragment login flow) and
// never include URLs, session IDs or upstream response bodies in errors.
func (s *session) get(ctx context.Context, route string, params url.Values, dst any) (int, error) {
	req, err := http.NewRequestWithContext(ctx, "GET", host+route+"?"+params.Encode(), nil)
	if err != nil {
		return 0, errors.New("invalid broker request")
	}
	resp, err := s.client.Do(req)
	if err != nil {
		return 0, errors.New("authorization service unavailable")
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 && resp.StatusCode != 401 {
		return resp.StatusCode, errors.New("authorization service declined request")
	}
	if json.NewDecoder(io.LimitReader(resp.Body, 32<<10)).Decode(dst) != nil {
		return resp.StatusCode, errors.New("invalid service response")
	}
	return resp.StatusCode, nil
}

func start(ctx context.Context, transport http.RoundTripper) (*session, error) {
	jar, err := cookiejar.New(nil)
	if err != nil {
		return nil, err
	}
	s := &session{client: &http.Client{Timeout: 15 * time.Second, Transport: transport, Jar: jar,
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}}
	var reply struct{ Text, Sid string }
	code, err := s.get(ctx, "/alicloud/requests", url.Values{"driver_txt": {"alicloud_qr"}, "server_use": {"true"}, "client_uid": {""}, "client_key": {""}}, &reply)
	if err != nil {
		return nil, err
	}
	u, err := url.Parse(reply.Text)
	if code != 200 || err != nil || u.Scheme != "https" || u.User != nil || (u.Host != "openapi.alipan.com" && u.Host != "openapi.aliyundrive.com") ||
		reply.Sid == "" || len(reply.Sid) > 2048 {
		return nil, errors.New("no official Aliyun Open authorization challenge")
	}
	s.qr, s.sid = u.String(), reply.Sid
	return s, nil
}

// The callback consumes only the QR grant issued to this session. Mounting is
// left to the NAS caller; only the refresh token is needed by AliyundriveOpen.
// Empty grant with no error means the user has not yet approved. Do not poll
// after rejection, expiry, or an unexpected HTTP/auth state.
func (s *session) poll(ctx context.Context) (refresh string, err error) {
	if s.sid == "" {
		return "", errors.New("authorization session closed")
	}
	var reply struct {
		Text    string
		Refresh string `json:"refresh_token"`
	}
	code, err := s.get(ctx, "/alicloud/callback", url.Values{"code": {s.sid}}, &reply)
	if err == nil && code == 401 && (reply.Text == "Login failed:WaitLogin" || reply.Text == "Login failed:ScanSuccess") {
		return "", nil
	}
	s.sid, s.qr = "", ""
	if err != nil {
		return "", err
	}
	if code != 200 || reply.Refresh == "" {
		return "", errors.New("authorization not granted")
	}
	return reply.Refresh, nil
}
