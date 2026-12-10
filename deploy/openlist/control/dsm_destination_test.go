package main

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"path"
	"path/filepath"
	"strings"
	"sync"
	"testing"
)

// Simulates the DSM user's File Station session; no package access to the physical folder.
type destFixture struct {
	sync.Mutex
	dirs       map[string]bool
	files      map[string][]byte
	renameRace bool
	uri        string
}

func newDestFixture(t *testing.T) *destFixture {
	f := &destFixture{dirs: map[string]bool{"/home/private": true}, files: map[string][]byte{}}
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		f.Lock()
		defer f.Unlock()
		if r.FormValue("_sid") != "fixture-auth" {
			t.Error("bad SID")
			return
		}
		p := r.FormValue("path")
		val := func(v string) string {
			var ns []string
			if json.Unmarshal([]byte(v), &ns) == nil && len(ns) == 1 {
				return ns[0]
			}
			return v
		}
		p = val(p)
		code := 0
		row := func(k string) obj {
			if b, ok := f.files[k]; ok {
				return obj{"path": k, "name": path.Base(k), "isdir": false, "additional": obj{"size": len(b), "time": obj{"mtime": 1234}}}
			}
			if f.dirs[k] {
				return obj{"path": k, "isdir": true}
			}
			return obj{"code": 408, "path": k}
		}
		var data any = obj{}
		switch r.FormValue("api") + ":" + r.FormValue("method") {
		case "SYNO.FileStation.List:getinfo":
			data = obj{"files": []obj{row(p)}}
		case "SYNO.FileStation.CreateFolder:create":
			par := val(r.FormValue("folder_path"))
			dst := path.Join(par, val(r.FormValue("name")))
			if !f.dirs[par] {
				code = 407
				break
			}
			f.dirs[dst] = true
			data = obj{"folders": []obj{row(dst)}}
		case "SYNO.FileStation.Upload:upload":
			file, header, e := r.FormFile("file")
			if e != nil {
				t.Errorf("multipart: %v", e)
				return
			}
			defer file.Close()
			if r.ContentLength < 1 || r.FormValue("overwrite") != "" || r.FormValue("create_parents") != "false" {
				t.Error("bad multipart or overwrite policy")
			}
			dst := path.Join(p, header.Filename)
			if !f.dirs[p] {
				code = 407
				break
			}
			if _, exists := f.files[dst]; exists {
				code = 1805
				break
			}
			f.files[dst], e = io.ReadAll(file)
			if e != nil {
				t.Error(e)
			}
		case "SYNO.FileStation.Download:download":
			b, ok := f.files[p]
			if !ok {
				code = 408
				break
			}
			w.Header().Set("Content-Disposition", `attachment; filename="file"`)
			_, _ = w.Write(b)
			return
		case "SYNO.FileStation.Rename:rename":
			next := path.Join(path.Dir(p), val(r.FormValue("name")))
			if _, exists := f.files[next]; exists {
				code = 414
				break
			}
			if f.renameRace {
				f.renameRace = false
				f.files[p] = bytes.Repeat([]byte("R"), len(f.files[p]))
			}
			b, ok := f.files[p]
			if !ok {
				code = 408
				break
			}
			f.files[next] = b
			delete(f.files, p)
			data = obj{"files": []obj{row(next)}}
		case "SYNO.FileStation.Delete:delete":
			if r.FormValue("recursive") != "false" || !strings.HasPrefix(path.Base(p), "synohub-delete-") {
				t.Error("not isolated nonrecursive delete")
				return
			}
			delete(f.files, p)
		default:
			t.Error("unexpected api")
			return
		}
		if code > 0 {
			_ = json.NewEncoder(w).Encode(obj{"success": false, "error": obj{"code": code}})
		} else {
			_ = json.NewEncoder(w).Encode(obj{"success": true, "data": data})
		}
	}))
	t.Cleanup(srv.Close)
	f.uri = srv.URL
	return f
}
func TestRefuseDeletingReplacedDownloadEvenDuringRename(t *testing.T) {
	f := newDestFixture(t)
	s := control{authURL: f.uri}
	p := "/home/private/report.bin"
	b := []byte("receipt")
	sum := sha256.Sum256(b)
	f.files[p] = b
	item := dsmOutput{Path: p, Size: int64(len(b)), Mtime: 1234, SHA256: hex.EncodeToString(sum[:])}
	f.renameRace = true
	if s.deleteDSMOutput(context.Background(), "fixture-auth", item) == nil || string(f.files[p]) != "RRRRRRR" || len(f.files) != 1 {
		t.Fatal("intervening replacement was not preserved")
	}
	f.files[p] = b
	if e := s.deleteDSMOutput(context.Background(), "fixture-auth", item); e != nil || len(f.files) != 0 {
		t.Fatal("could not delete verified copy", e)
	}
}
func verifyRealDownload(t *testing.T, s *control, uid int, cloud string) {
	t.Helper()
	f := newDestFixture(t)
	s.authURL = f.uri
	ctx := context.Background()
	var receipts []dsmOutput
	save := func(o dsmOutput) error { receipts = append(receipts, o); return nil }
	q := request{Sid: "fixture-auth", Dir: cloud + "/upload", Name: "nested", Destination: "/home/private"}
	base := s.upstream.Transport
	cut := &interruptOpenList{base: base}
	s.upstream.Transport = cut
	defer func() { s.upstream.Transport = base }()
	journal := downloadJournal{dir: filepath.Join(t.TempDir(), "checkpoint"), phase: func(string) {}}
	if e := s.runDSMDownload(ctx, uid, q, func(int64, int64) {}, save, journal); e == nil || !cut.cut || !hasCloudCheckpoint(journal.dir) {
		t.Fatalf("expected an interrupted official proxy and retained checkpoint: cut=%v error=%v", cut.cut, e)
	}
	if e := s.runDSMDownload(ctx, uid, q, func(int64, int64) {}, save, journal); e != nil || !cut.resumed {
		t.Fatal(e)
	}
	dst := "/home/private/WebDAV/nested"
	if len(receipts) != 2 || string(f.files[dst+"/inner/one"]) != "one" || string(f.files[dst+"/two"]) != "two" || !f.dirs[dst+"/empty"] {
		t.Fatal("nested WebDAV -> private DSM share failed")
	}
	if e := s.runDSMDownload(ctx, uid, q, func(int64, int64) {}, save); e == nil || len(receipts) != 2 {
		t.Fatal("existing files must not be claimed")
	}
	f.files[dst+"/keep"] = []byte("user")
	for _, receipt := range receipts {
		if e := s.deleteDSMOutput(ctx, q.Sid, receipt); e != nil {
			t.Fatal(e)
		}
	}
	if len(f.files) != 1 || string(f.files[dst+"/keep"]) != "user" {
		t.Fatal("deleted unrelated files")
	}
	t.Log("WebDAV to unmapped DSM folder: nested files + empty folder; exclusive create; deletion preserves unrelated files")
}

type interruptOpenList struct {
	base         http.RoundTripper
	cut, resumed bool
}
type shortenedBody struct {
	io.Reader
	io.Closer
}

func (i *interruptOpenList) RoundTrip(r *http.Request) (*http.Response, error) {
	resp, e := i.base.RoundTrip(r)
	if e != nil || !strings.HasPrefix(r.URL.Path, "/p/") {
		return resp, e
	}
	if i.cut {
		if r.Header.Get("Range") == "bytes=1-" && resp.StatusCode == 206 && resp.Header.Get("Content-Range") == "bytes 1-2/3" {
			i.resumed = true
		}
	} else if resp.ContentLength == 3 {
		i.cut = true
		resp.Body = shortenedBody{io.LimitReader(resp.Body, 1), resp.Body}
	}
	return resp, e
}
