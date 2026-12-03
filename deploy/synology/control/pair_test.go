package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestOnlyCurrentManagerReceivesProfile(t *testing.T) {
	const marker = "synthetic-profile"
	auth := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != "POST" || r.FormValue("api") != "SYNO.FileStation.Info" || r.FormValue("method") != "get" {
			t.Error("unexpected authentication request")
		}
		switch r.FormValue("_sid") {
		case "manager":
			w.Write([]byte(`{"success":true,"data":{"is_manager":true}}`))
		case "member":
			w.Write([]byte(`{"success":true,"data":{"is_manager":false}}`))
		default:
			w.Write([]byte(`{"success":false}`))
		}
	}))
	defer auth.Close()
	file := filepath.Join(t.TempDir(), "client.toml")
	if err := os.WriteFile(file, []byte(marker), 0600); err != nil {
		t.Fatal(err)
	}
	p := pairing{auth.URL, file, auth.Client()}
	for _, tc := range []struct {
		sid  string
		code int
	}{{"manager", 200}, {"member", 403}, {"expired", 401}, {"", 400}} {
		w := httptest.NewRecorder()
		r := httptest.NewRequest("POST", "/pair", strings.NewReader(`{"Action":"pair","Sid":"`+tc.sid+`"}`))
		p.serve(w, r)
		var v reply
		if json.Unmarshal(w.Body.Bytes(), &v) != nil || v.Code != tc.code || (v.Data == marker) != (tc.code == 200) {
			t.Fatal("bad authorization", tc.code)
		}
		if w.Header().Get("Cache-Control") != "no-store" {
			t.Fatal("cache")
		}
	}
	w := httptest.NewRecorder()
	p.serve(w, httptest.NewRequest("GET", "/pair", nil))
	if strings.Contains(w.Body.String(), marker) {
		t.Fatal("GET returned profile")
	}
	for _, v := range []struct {
		cookie string
		want   int
	}{{"foo=bar; id=manager", 200}, {"id=member", 403}, {"outside=1", 400}} {
		w := httptest.NewRecorder()
		p.serve(w, httptest.NewRequest("POST", "/browser", strings.NewReader(v.cookie)))
		if w.Code != v.want || (w.Body.String() == marker) != (w.Code == 200) {
			t.Fatal("bad browser authentication")
		}
	}
}
