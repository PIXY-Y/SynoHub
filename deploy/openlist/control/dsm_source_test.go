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
	"time"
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
		if r.Header.Get("Content-Type") != "application/octet-stream" || r.Header.Get("As-Task") != "true" {
			t.Fatalf("missing Content-Type or As-Task header: %q %q", r.Header.Get("Content-Type"), r.Header.Get("As-Task"))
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

type asyncTaskTransport struct {
	base http.RoundTripper
	fn   func(*http.Request) (*http.Response, error)
}

func (a asyncTaskTransport) RoundTrip(r *http.Request) (*http.Response, error) {
	if r.URL.Path == "/api/fs/put" || strings.HasPrefix(r.URL.Path, "/api/task/upload/") {
		return a.fn(r)
	}
	return a.base.RoundTrip(r)
}

func TestDSMUploadAsyncTaskReportsLiveProgressAndPropagatesErrors(t *testing.T) {
	f := fixture(t)
	payload := bytes.Repeat([]byte("quark-data"), 10_000)
	f.authURL = sourceFixture(t, payload).URL
	polls := 0
	shouldFail := false
	f.upstream.Transport = asyncTaskTransport{
		base: f.upstream.Transport,
		fn: func(r *http.Request) (*http.Response, error) {
			if r.URL.Path == "/api/fs/put" {
				_, _ = io.ReadAll(r.Body)
				return &http.Response{
					StatusCode: 200,
					Body:       io.NopCloser(strings.NewReader(`{"code":200,"data":{"task":{"id":"up-1"}}}`)),
					Header:     make(http.Header),
				}, nil
			}
			if r.URL.Path == "/api/task/upload/info" && r.URL.Query().Get("tid") == "up-1" {
				polls++
				var body string
				if shouldFail {
					body = `{"code":200,"data":{"id":"up-1","state":7,"progress":15,"error":"format_type is null"}}`
				} else if polls == 1 {
					body = `{"code":200,"data":{"id":"up-1","state":1,"progress":40,"error":""}}`
				} else {
					body = `{"code":200,"data":{"id":"up-1","state":2,"progress":100,"error":""}}`
				}
				return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(body)), Header: make(http.Header)}, nil
			}
			return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(`{"code":404}`)), Header: make(http.Header)}, nil
		},
	}

	var updates []int64
	var phases []string
	q := request{Sid: "fixture-auth", Dir: "/home", Name: "Folder", Destination: "/SynoHub/66/Test/dst"}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	if e := f.runDSMUpload(ctx, 66, q, func(d, _ int64) { updates = append(updates, d) }, func(p string) { phases = append(phases, p) }); e != nil {
		t.Fatal(e)
	}
	wantMid := int64(float64(len(payload)) * 0.4)
	seenMid := false
	for _, d := range updates {
		if d == wantMid {
			seenMid = true
		}
	}
	if !seenMid || updates[len(updates)-1] != int64(len(payload)) {
		t.Fatalf("expected live progress %d then %d, got %v", wantMid, len(payload), updates)
	}
	if len(phases) < 2 || phases[0] != "staging_upload" || phases[1] != "uploading_cloud" {
		t.Fatalf("unexpected upload phases: %v", phases)
	}

	shouldFail = true
	if e := f.runDSMUpload(ctx, 66, q, func(int64, int64) {}); e == nil || !strings.Contains(e.Error(), "format_type is null") {
		t.Fatalf("expected upstream upload error, got %v", e)
	}
}
