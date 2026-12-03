package main

import (
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

type pairing struct {
	auth    string
	profile string
	http    *http.Client
}
type reply struct {
	Code    int    `json:"code"`
	Data    string `json:"data,omitempty"`
	Message string `json:"message,omitempty"`
}

func (p pairing) serve(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	browser := r.URL.Path == "/browser"
	send := func(code int, text string) {
		if browser {
			w.Header().Set("Content-Type", "text/plain")
			w.WriteHeader(code)
			if code == 200 {
				io.WriteString(w, text)
			}
			return
		}
		v := reply{Code: code, Message: text}
		if code == 200 {
			v.Data = text
			v.Message = ""
		}
		json.NewEncoder(w).Encode(v)
	}
	if r.Method != "POST" || (!browser && r.URL.Path != "/pair") {
		send(405, "POST /pair required")
		return
	}
	var q struct{ Action, Sid string }
	if browser {
		b, e := io.ReadAll(http.MaxBytesReader(w, r.Body, 8192))
		if e == nil {
			h := http.Header{}
			h.Set("Cookie", string(b))
			if cookie, e := (&http.Request{Header: h}).Cookie("id"); e == nil {
				q.Action = "pair"
				q.Sid = cookie.Value
			}
		}
	} else if e := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096)).Decode(&q); e != nil {
		send(400, "Invalid pairing request")
		return
	}
	if q.Action != "pair" || len(q.Sid) == 0 || len(q.Sid) > 1024 {
		send(400, "Invalid pairing request")
		return
	}
	form := url.Values{"api": {"SYNO.FileStation.Info"}, "version": {"2"}, "method": {"get"}, "_sid": {q.Sid}}
	req, e := http.NewRequestWithContext(r.Context(), "POST", p.auth, strings.NewReader(form.Encode()))
	if e != nil {
		send(503, "DSM unavailable")
		return
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	res, e := p.http.Do(req)
	if e != nil {
		send(503, "DSM unavailable")
		return
	}
	defer res.Body.Close()
	var result struct {
		Success bool
		Data    struct {
			Admin bool `json:"is_manager"`
		}
	}
	if res.StatusCode != 200 || json.NewDecoder(io.LimitReader(res.Body, 16384)).Decode(&result) != nil || !result.Success {
		send(401, "DSM session expired")
		return
	}
	if !result.Data.Admin {
		send(403, "DSM administrator required")
		return
	}
	bits, e := os.ReadFile(p.profile)
	if e != nil || len(bits) == 0 || len(bits) > 8192 {
		send(503, "Pairing profile unavailable")
		return
	}
	send(200, string(bits))
}

func run(state, port string) error {
	n, e := strconv.Atoi(port)
	if e != nil || n < 1 || n > 65535 {
		return fmt.Errorf("invalid DSM port")
	}
	sock := filepath.Join(state, "pair.sock")
	if e = os.Remove(sock); e != nil && !os.IsNotExist(e) {
		return e
	}
	listener, e := net.Listen("unix", sock)
	if e != nil {
		return e
	}
	defer listener.Close()
	// DSM's CGI account may connect; the private TOML stays 0600. Every request revalidates its DSM SID.
	if e = os.Chmod(sock, 0666); e != nil {
		return e
	}
	p := pairing{"http://127.0.0.1:" + port + "/webapi/entry.cgi", filepath.Join(state, "client.toml"), &http.Client{Timeout: 6 * time.Second, Transport: &http.Transport{Proxy: nil}, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}}
	return (&http.Server{Handler: http.HandlerFunc(p.serve), ReadTimeout: 10 * time.Second, WriteTimeout: 10 * time.Second, IdleTimeout: 10 * time.Second, MaxHeaderBytes: 4096}).Serve(listener)
}
func main() {
	if len(os.Args) != 3 {
		os.Exit(2)
	}
	if run(os.Args[1], os.Args[2]) != nil {
		os.Exit(1)
	}
}
