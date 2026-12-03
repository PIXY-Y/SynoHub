package alipan

import (
	"context"
	"errors"
	"io"
	"net/http"
	"strings"
	"testing"
)

type transportFunc func(*http.Request) (*http.Response, error)

func (f transportFunc) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }
func response(r *http.Request, status int, body string) *http.Response {
	return &http.Response{Request: r, StatusCode: status, Header: make(http.Header), Body: io.NopCloser(strings.NewReader(body))}
}

func TestHostedQRConfirmUsesOneSessionWithoutClientKeys(t *testing.T) {
	n := 0
	tr := transportFunc(func(r *http.Request) (*http.Response, error) {
		n++
		if r.Method != "GET" || r.URL.Scheme != "https" || r.URL.Host != "api.oplist.org" {
			t.Fatal("unexpected destination")
		}
		switch n {
		case 1:
			q := r.URL.Query()
			if r.URL.Path != "/alicloud/requests" || q.Get("driver_txt") != "alicloud_qr" || q.Get("server_use") != "true" ||
				q.Get("client_uid") != "" || q.Get("client_key") != "" || len(r.Cookies()) != 0 {
				t.Fatal("unexpected login mode")
			}
			resp := response(r, 200, `{"text":"https://openapi.alipan.com/oauth/qrcode/fixture","sid":"fixture"}`)
			resp.Header.Set("Set-Cookie", "driver_txt=alicloud_qr; Path=/alicloud; Secure; HttpOnly")
			return resp, nil
		case 2, 3, 4:
			if r.URL.Path != "/alicloud/callback" || r.URL.Query().Get("code") != "fixture" {
				t.Fatal("incorrect polling request")
			}
			if c, err := r.Cookie("driver_txt"); err != nil || c.Value != "alicloud_qr" {
				t.Fatal("lost broker transaction")
			}
			if n == 2 {
				return response(r, 401, `{"text":"Login failed:WaitLogin"}`), nil
			}
			if n == 3 {
				return response(r, 401, `{"text":"Login failed:ScanSuccess"}`), nil
			}
			return response(r, 200, `{"access_token":"fixture-short","refresh_token":"fixture-refresh"}`), nil
		default:
			t.Fatal("closed grant replayed")
			return nil, errors.New("unexpected call")
		}
	})
	s, err := start(context.Background(), tr)
	if err != nil || s.qr == "" {
		t.Fatal("did not receive official QR")
	}
	for i := 0; i < 2; i++ {
		grant, err := s.poll(context.Background())
		if err != nil || grant != "" {
			t.Fatal("premature completion")
		}
	}
	if grant, err := s.poll(context.Background()); err != nil || grant != "fixture-refresh" {
		t.Fatal("unexpected grant")
	}
	if s.qr != "" {
		t.Fatal("QR retained after use")
	}
	if _, err := s.poll(context.Background()); err == nil || n != 4 {
		t.Fatal("expected closed session")
	}
}

func TestRejectsUnofficialQRAndDoesNotLogSecrets(t *testing.T) {
	for _, body := range []string{
		`{"text":"http://openapi.alipan.com/fixture","sid":"secret-fixture"}`,
		`{"text":"https://other.invalid/fixture","sid":"secret-fixture"}`,
		`{"text":"https://user@openapi.alipan.com/fixture","sid":"secret-fixture"}`,
		`{"text":"upstream may include secret-fixture"}`,
	} {
		_, err := start(context.Background(), transportFunc(func(r *http.Request) (*http.Response, error) { return response(r, 200, body), nil }))
		if err == nil || strings.Contains(err.Error(), "secret-fixture") {
			t.Fatal("challenge validation failed")
		}
	}
}

func TestUnknownOrExpiredStatusDoesNotContinuePolling(t *testing.T) {
	for _, body := range []string{`{"text":"No Cookies"}`, `{"text":"Login failed:QRCodeExpired"}`, `{"text":"future-state"}`} {
		n := 0
		s, err := start(context.Background(), transportFunc(func(r *http.Request) (*http.Response, error) {
			n++
			if n == 1 {
				return response(r, 200, `{"text":"https://openapi.alipan.com/qrcode/f","sid":"f"}`), nil
			}
			return response(r, 401, body), nil
		}))
		if err != nil {
			t.Fatal(err)
		}
		if grant, err := s.poll(context.Background()); grant != "" || err == nil || s.sid != "" {
			t.Fatal("terminal status treated as pending")
		}
	}
}
