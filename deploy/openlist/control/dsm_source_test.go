package main

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"path"
	"strings"
	"testing"
)

// DSM only serves these synthetic File Station paths for this SID; no disk paths.
func sourceFixture(t *testing.T, payload []byte) *httptest.Server {
	t.Helper()
	const folder = "/home/Folder"
	file := obj{"name": "source + 1.bin", "path": folder + "/source + 1.bin", "isdir": false, "additional": obj{"size": len(payload)}}
	dir := obj{"name": "Folder", "path": folder, "isdir": true}
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != "POST" || r.FormValue("_sid") != "fixture-auth" || r.URL.RawQuery != "" {
			t.Error("Unexpected source authorization")
			w.WriteHeader(403)
			return
		}
		data := obj{}
		var selection []string
		_ = json.Unmarshal([]byte(r.FormValue("path")), &selection)
		switch r.FormValue("api") + ":" + r.FormValue("method") {
		case "SYNO.FileStation.List:getinfo":
			if len(selection) != 1 {
				t.Error("Invalid source selection")
				return
			}
			switch selection[0] {
			case folder:
				data["files"] = []obj{dir}
			case file["path"]:
				data["files"] = []obj{file}
			default:
				_ = json.NewEncoder(w).Encode(obj{"success": false, "error": obj{"code": 407}})
				return
			}
		case "SYNO.FileStation.List:list":
			if r.FormValue("folder_path") != folder {
				t.Error("unexpected parent")
				return
			}
			data = obj{"total": 1, "files": []obj{file}}
		case "SYNO.FileStation.Download:download":
			if len(selection) != 1 || selection[0] != file["path"] || r.FormValue("mode") != "download" {
				t.Error("incorrect download")
				return
			}
			w.Header().Set("Content-Disposition", `attachment; filename="source.bin"`)
			w.Header().Set("Content-Type", "application/octet-stream")
			_, _ = w.Write(payload)
			return
		default:
			t.Error("Unexpected DSM API")
			return
		}
		_ = json.NewEncoder(w).Encode(obj{"success": true, "data": data})
	}))
	t.Cleanup(srv.Close)
	return srv
}

type uploadTestTransport struct {
	base http.RoundTripper
	put  func(*http.Request) (*http.Response, error)
}

func (t uploadTestTransport) RoundTrip(r *http.Request) (*http.Response, error) {
	if r.URL.Path == "/api/fs/put" {
		return t.put(r)
	}
	return t.base.RoundTrip(r)
}

func TestDSMSourceFolderStreamsThroughScopedWorkerWithoutOverwrite(t *testing.T) {
	f := fixture(t)
	payload := bytes.Repeat([]byte("source-data"), 30_000)
	f.authURL = sourceFixture(t, payload).URL
	seen := false
	var done, total int64
	f.upstream.Transport = uploadTestTransport{base: f.upstream.Transport, put: func(r *http.Request) (*http.Response, error) {
		dest, _ := url.PathUnescape(r.Header.Get("File-Path"))
		if dest != "/SynoHub/66/Test/dst/Folder/source + 1.bin" || r.Header.Get("Authorization") != "worker-bearer" || r.Method != "PUT" || r.Header.Get("Overwrite") != "false" {
			t.Fatal("unsafe/unexpected upload", dest)
		}
		b, e := io.ReadAll(r.Body)
		if e != nil || !bytes.Equal(b, payload) {
			t.Fatal("payload not identical", e)
		}
		if !seen && done != 0 {
			t.Fatal("localhost buffering was counted as confirmed cloud progress", done)
		}
		reply := `{"code":200}`
		if seen {
			reply = `{"code":403,"message":"file exists"}`
		}
		seen = true
		return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(reply)), Header: make(http.Header)}, nil
	}}
	q := request{Sid: "fixture-auth", Dir: "/home", Name: "Folder", Destination: "/SynoHub/66/Test/dst"}
	if e := f.runDSMUpload(context.Background(), 66, q, func(d, n int64) { done, total = d, n }); e != nil {
		t.Fatal(e)
	}
	if !seen || done != int64(len(payload)) || done != total {
		t.Fatal("wrong completion progress", done, total)
	}
	nop := func(int64, int64) {}
	if e := f.runDSMUpload(context.Background(), 66, q, nop); e == nil || !strings.Contains(e.Error(), "同名") {
		t.Fatal("collision not reported", e)
	}
	q.Destination = "/SynoHub/23/Other"
	if e := f.runDSMUpload(context.Background(), 66, q, nop); e == nil {
		t.Fatal("cross-account destination accepted")
	}
	q.Destination = "/NAS"
	if e := f.runDSMUpload(context.Background(), 66, q, nop); e == nil {
		t.Fatal("local target accepted")
	}
	q.Destination = "/SynoHub/66/Test"
	q.Name = path.Base("/home/private")
	if e := f.runDSMUpload(context.Background(), 66, q, nop); e == nil {
		t.Fatal("DSM read denial ignored")
	}
}
