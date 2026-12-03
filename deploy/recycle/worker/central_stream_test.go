package main

import (
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestDSMUploadAuthUsesCookieNotMultipartOrURL(t *testing.T) {
	const sid = "fixture-sid-secret"
	const payload = "restore-blob"
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Query().Get("api") != "SYNO.FileStation.Upload" {
			if e := r.ParseForm(); e != nil || r.Form.Get("_sid") != sid || r.Form.Get("api") != "SYNO.FileStation.Download" {
				t.Error("download envelope", e)
			}
			w.Header().Set("Content-Disposition", `attachment; filename="a.txt"`)
			io.WriteString(w, payload)
			return
		}
		c, e := r.Cookie("id")
		if e != nil || c.Value != sid || strings.Contains(r.URL.RawQuery, sid) {
			t.Error("DSM upload session transport")
		}
		if r.URL.Query().Get("version") != "2" || r.URL.Query().Get("method") != "upload" || r.ContentLength < 1 {
			t.Error("upload dispatch")
		}
		if e := r.ParseMultipartForm(1 << 20); e != nil || r.FormValue("_sid") != "" || r.FormValue("path") != "/home" || r.FormValue("overwrite") != "true" {
			t.Error("upload args", e)
		}
		f, head, e := r.FormFile("file")
		if e != nil {
			t.Error(e)
			return
		}
		defer f.Close()
		b, e := io.ReadAll(f)
		if head.Filename != "恢复.txt" || string(b) != payload || e != nil {
			t.Error("upload content", e)
		}
		fmt.Fprint(w, `{"success":true}`)
	}))
	defer srv.Close()
	fs := dsm{srv.URL, srv.Client()}
	if e := fs.put(sid, "/home/恢复.txt", "/central/blob", int64(len(payload)), 200, true); e != nil {
		t.Fatal(e)
	}
}
func TestTrashNeverTakesOwnershipIfNewFileWouldWidenPermissions(t *testing.T) {
	r, f := fixture(t)
	v := "/home/docs/private"
	p := filepath.Join(f.base, v)
	file(t, p, "only-copy")
	if e := os.Chmod(p, 0400); e != nil {
		t.Fatal(e)
	}
	a := row(t, r, 1001, input{Action: "trash", Paths: []string{v}})
	if a.OK {
		t.Fatal("accepted non-restorable permissions")
	}
	b, e := os.ReadFile(p)
	if e != nil || string(b) != "only-copy" {
		t.Fatal("changed original", e)
	}
	entries, e := os.ReadDir(filepath.Dir(p))
	if e != nil || len(entries) != 1 {
		t.Fatal("left a temporary sibling after refusal", e)
	}
}
