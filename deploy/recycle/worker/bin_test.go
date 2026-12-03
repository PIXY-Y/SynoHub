package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path"
	"path/filepath"
	"strings"
	"syscall"
	"testing"
	"time"
)

type fakeFS struct {
	base  string
	deny  bool
	moves int
}

func (f *fakeFS) who(s string) (int, error) {
	if s == "alice" {
		return 1001, nil
	}
	if s == "bob" {
		return 1002, nil
	}
	return 0, fsError(106)
}
func (f *fakeFS) stat(s, p string) (fsObject, error) {
	var v fsObject
	if _, e := f.who(s); e != nil {
		return v, e
	}
	real := filepath.Join(f.base, p)
	st, e := os.Lstat(real)
	if os.IsNotExist(e) {
		return v, fsError(408)
	}
	if e != nil {
		return v, e
	}
	v.Path = p
	v.IsDir = st.IsDir()
	v.Additional.RealPath = real
	v.Additional.Size = st.Size()
	v.Additional.Perm = &objectPerm{Posix: int(st.Mode().Perm())}
	v.Additional.Time = &struct{ Mtime int64 }{st.ModTime().Unix()}
	sys := st.Sys().(*syscall.Stat_t)
	v.Additional.Owner = &struct{ UID, GID int }{int(sys.Uid), int(sys.Gid)}
	return v, nil
}
func (f *fakeFS) children(s, p string) ([]fsObject, error) {
	if _, e := f.who(s); e != nil {
		return nil, e
	}
	children, e := os.ReadDir(filepath.Join(f.base, p))
	if e != nil {
		return nil, e
	}
	var out []fsObject
	for _, child := range children {
		row, e := f.stat(s, path.Join(p, child.Name()))
		if e != nil {
			return nil, e
		}
		out = append(out, row)
	}
	return out, nil
}
func (f *fakeFS) move(s, p, d string) error {
	if _, e := f.who(s); e != nil {
		return e
	}
	if f.deny {
		return fsError(407)
	}
	f.moves++
	return renameNew(filepath.Join(f.base, p), filepath.Join(f.base, d, path.Base(p)))
}
func (f *fakeFS) rename(s, p, n string) error {
	if _, e := f.who(s); e != nil {
		return e
	}
	if f.deny {
		return fsError(407)
	}
	return renameNew(filepath.Join(f.base, p), filepath.Join(f.base, path.Dir(p), n))
}
func (f *fakeFS) removeOne(s, p string) error {
	if _, e := f.who(s); e != nil {
		return e
	}
	if f.deny {
		return fsError(407)
	}
	return os.Remove(filepath.Join(f.base, p))
}
func fixture(t *testing.T) (*recycle, *fakeFS) {
	t.Helper()
	root := t.TempDir()
	private := t.TempDir()
	share := filepath.Join(root, "SynoHub")
	if e := os.MkdirAll(share, 0755); e != nil {
		t.Fatal(e)
	}
	if e := os.MkdirAll(filepath.Join(root, "home", "docs"), 0755); e != nil {
		t.Fatal(e)
	}
	f := &fakeFS{base: root}
	r, e := openRecycle(share, private, f)
	if e != nil {
		t.Fatal(e)
	}
	r.validReal = func(p string) bool { return underReal(p, root) }
	return r, f
}
func row(t *testing.T, r *recycle, uid int, q input) answer {
	t.Helper()
	sid := "alice"
	if uid == 1002 {
		sid = "bob"
	}
	a, e := r.handle(sid, uid, q)
	if e != nil {
		t.Fatal(e)
	}
	return a.(map[string]any)["items"].([]answer)[0]
}
func file(t *testing.T, p, text string) {
	t.Helper()
	if e := os.WriteFile(p, []byte(text), 0600); e != nil {
		t.Fatal(e)
	}
}
func TestBinRestoreConflictExpiryPerUserAndRestart(t *testing.T) {
	r, f := fixture(t)
	clock := time.Unix(1800000000, 0)
	r.now = func() time.Time { return clock }
	p := "/home/docs/a"
	physical := filepath.Join(f.base, p)
	file(t, physical, "A")
	a := row(t, r, 1001, input{Action: "trash", Paths: []string{p}})
	if !a.OK {
		t.Fatal(a)
	}
	if _, e := os.Stat(physical); !os.IsNotExist(e) {
		t.Fatal("original still present")
	}
	other := row(t, r, 1002, input{Action: "purge", IDs: []string{a.ID}})
	if other.OK || other.Path != "" {
		t.Fatal("cross-account purge")
	}
	rr, e := openRecycle(filepath.Dir(r.base), filepath.Dir(r.state), f)
	if e != nil {
		t.Fatal(e)
	}
	rr.validReal = r.validReal
	rr.now = r.now
	if e = rr.recover(); e != nil {
		t.Fatal(e)
	}
	file(t, physical, "replacement")
	if row(t, rr, 1001, input{Action: "restore", IDs: []string{a.ID}}).OK {
		t.Fatal("overwrote replacement")
	}
	if b, _ := os.ReadFile(physical); string(b) != "replacement" {
		t.Fatal("replacement changed")
	}
	os.Remove(physical)
	if got := row(t, rr, 1001, input{Action: "restore", IDs: []string{a.ID}}); !got.OK {
		t.Fatal(got)
	}
	if b, _ := os.ReadFile(physical); string(b) != "A" {
		t.Fatal("restored wrong content")
	}
	a = row(t, rr, 1001, input{Action: "trash", Paths: []string{p}})
	file(t, physical, "B")
	b := row(t, rr, 1002, input{Action: "trash", Paths: []string{p}})
	if !a.OK || !b.OK {
		t.Fatal(a, b)
	}
	d := 1
	if _, e = rr.handle("alice", 1001, input{Action: "retention", Days: &d}); e != nil {
		t.Fatal(e)
	}
	clock = clock.Add(48 * time.Hour)
	if e = rr.sweep(); e != nil {
		t.Fatal(e)
	}
	if _, e = rr.read(a.ID); e == nil {
		t.Fatal("expired entry remains")
	}
	if _, e = rr.read(b.ID); e != nil {
		t.Fatal("never-expire other user dropped")
	}
}
func TestBinProtectDirsUnknownTreesSourcePermissionAndTraversal(t *testing.T) {
	r, f := fixture(t)
	dir := filepath.Join(f.base, "home/docs/N")
	os.Mkdir(dir, 0700)
	file(t, filepath.Join(dir, "keep"), "unchanged")
	for _, p := range []string{"/home", "/home/../etc/x", "/SynoHub/回收站/.vault/a", "/etc/@snapshot/a"} {
		if row(t, r, 1001, input{Action: "trash", Paths: []string{p}}).OK {
			t.Fatal(p)
		}
	}
	f.deny = true
	if row(t, r, 1001, input{Action: "trash", Paths: []string{"/home/docs/N"}}).OK {
		t.Fatal("denied source")
	}
	f.deny = false
	os.Symlink("/etc/passwd", filepath.Join(dir, "unexpected"))
	if row(t, r, 1001, input{Action: "trash", Paths: []string{"/home/docs/N"}}).OK {
		t.Fatal("symlink followed")
	}
	os.Remove(filepath.Join(dir, "unexpected"))
	a := row(t, r, 1001, input{Action: "trash", Paths: []string{"/home/docs/N"}})
	if !a.OK {
		t.Fatal(a)
	}
	if restored := row(t, r, 1001, input{Action: "restore", IDs: []string{a.ID}}); !restored.OK {
		t.Fatal(restored)
	}
	if b, _ := os.ReadFile(filepath.Join(dir, "keep")); string(b) != "unchanged" {
		t.Fatal("missing restored directory")
	}
	a = row(t, r, 1001, input{Action: "trash", Paths: []string{"/home/docs/N"}})
	if !a.OK {
		t.Fatal(a)
	}
	j, _ := r.read(a.ID)
	pocket, _, _ := r.centralPaths(j)
	v := filepath.Join(pocket, j.Item.Name)
	if !j.Central || j.SourceSide {
		t.Fatal("missing central receipt")
	}
	file(t, filepath.Join(v, "afterwards"), "not in receipt")
	if row(t, r, 1001, input{Action: "purge", IDs: []string{a.ID}}).OK {
		t.Fatal("purged unrecorded descendants")
	}
	if _, e := os.Stat(filepath.Join(v, "keep")); e != nil {
		t.Fatal("damaged quarantined tree")
	}
	file(t, filepath.Join(r.vault, "foreign"), "not part of any task")
	if row(t, r, 1001, input{Action: "purge", IDs: []string{"../foreign"}}).OK {
		t.Fatal("id injection")
	}
	if b, _ := os.ReadFile(filepath.Join(r.vault, "foreign")); string(b) != "not part of any task" {
		t.Fatal("foreign data changed")
	}
}
func TestRecycleWireAuthenticatesUIDAndBatchRows(t *testing.T) {
	r, f := fixture(t)
	file(t, filepath.Join(f.base, "home/docs/ok"), "x")
	call := func(s string) map[string]any {
		w := httptest.NewRecorder()
		q := httptest.NewRequest(http.MethodPost, "http://localhost/control", strings.NewReader(s))
		r.serve(w, q)
		var v map[string]any
		if json.Unmarshal(w.Body.Bytes(), &v) != nil {
			t.Fatal("bad response")
		}
		return v
	}
	data := call(`{"sid":"alice","action":"trash","paths":["/home/docs/ok","/home/@app/x"]}`)["data"].(map[string]any)["items"].([]any)
	if len(data) != 2 || data[0].(map[string]any)["ok"] != true || data[1].(map[string]any)["ok"] != false {
		t.Fatal(data)
	}
	if v := call(`{"sid":"bob","uid":1001,"action":"list"}`); len(v["data"].(map[string]any)["items"].([]any)) != 0 {
		t.Fatal("cross uid")
	}
	if v := call(`{"sid":"bad","action":"list"}`); v["code"] != float64(401) {
		t.Fatal("accepted invalid sid")
	}
}
