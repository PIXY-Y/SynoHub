package main

import (
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

type routeTransport struct{ base string }

func (rt routeTransport) RoundTrip(req *http.Request) (*http.Response, error) {
	q := req.Clone(req.Context())
	q.URL.Scheme = "http"
	q.URL.Host = strings.TrimPrefix(rt.base, "http://")
	return http.DefaultTransport.RoundTrip(q)
}

type rpc struct {
	path, auth string
	body       obj
}
type testWorker struct {
	t *testing.T
	*control
	events       []rpc
	stor         []storage
	undone, done []obj
}

func fixture(t *testing.T) *testWorker {
	t.Helper()
	f := &testWorker{t: t}
	root, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	jobs := t.TempDir()
	store := func(m, n, r string) storage {
		b, _ := json.Marshal(obj{"root_folder_path": r})
		return storage{Mount: m, Driver: n, Status: "work", Addition: string(b)}
	}
	f.stor = []storage{store("/NAS", "Local", root), store("/SynoHub/66/Test", "WebDav", ""), store("/SynoHub/23/Other", "WebDav", "")}
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var b obj
		if r.Body != nil {
			raw, _ := io.ReadAll(r.Body)
			if len(raw) > 0 {
				if e := json.Unmarshal(raw, &b); e != nil {
					t.Error(e)
				}
			}
		}
		route := strings.TrimPrefix(r.URL.Path, "/api/")
		auth := r.Header.Get("Authorization")
		f.events = append(f.events, rpc{route, auth, b})
		if route != "auth/login" && auth != "adm" && auth != "worker-bearer" {
			t.Errorf("no auth: %s", route)
		}
		var data any
		code := 200
		switch route {
		case "admin/storage/list":
			data = obj{"content": f.stor, "total": len(f.stor)}
		case "admin/user/create":
			if auth != "adm" || b["role"] != float64(0) || b["permission"] != float64(72) {
				t.Errorf("bad principal role")
			}
		case "auth/login":
			if auth != "" || b["username"] == "" || b["password"] == "" {
				t.Error("bad login request")
			}
			data = obj{"token": "worker-bearer"}
		case "fs/copy":
			if auth != "worker-bearer" {
				t.Error("copy must use worker identity")
			}
			data = obj{"tasks": []obj{{"id": "a"}, {"id": "b"}}}
		case "fs/mkdir":
		case "fs/list":
			data = obj{"content": []obj{{"name": "allowed", "is_dir": true}, {"name": "blocked", "is_dir": true}}, "total": 2}
		case "task/copy/undone":
			data = f.undone
		case "task/copy/done":
			data = f.done
		case "task/copy/cancel", "task/copy/retry":
			if auth == "worker-bearer" && r.URL.Query().Get("tid") == "other" {
				code = 404
			}
		default:
			t.Errorf("unexpected: %s", route)
		}
		_ = json.NewEncoder(w).Encode(obj{"code": code, "data": data})
	}))
	t.Cleanup(srv.Close)
	f.control = &control{root: jobs, local: root, admin: "adm", upstream: &http.Client{Transport: routeTransport{srv.URL}}}
	return f
}
func (f *testWorker) dispatch(action string, q request) any {
	f.t.Helper()
	q.Action = action
	res, e := f.handle(66, q)
	if e != nil {
		f.t.Fatalf("%s: %v", action, e)
	}
	return res
}
func (f *testWorker) calls(path string) []rpc {
	var out []rpc
	for _, v := range f.events {
		if v.path == path {
			out = append(out, v)
		}
	}
	return out
}
func TestCreateAndBatchCopy(t *testing.T) {
	f := fixture(t)
	f.dispatch("mkdir", request{Dir: "/NAS", Name: "新 子目录"})
	if rs := f.calls("fs/mkdir"); len(rs) != 1 || rs[0].body["path"] != "/NAS/新 子目录" {
		t.Fatal(rs)
	}
	if e := os.Mkdir(filepath.Join(f.local, "folder"), 0700); e != nil {
		t.Fatal(e)
	}
	if e := os.WriteFile(filepath.Join(f.local, "file.txt"), []byte("ok"), 0600); e != nil {
		t.Fatal(e)
	}
	f.dispatch("copy", request{Dir: "/NAS", Destination: "/SynoHub/66/Test/目标", Names: []string{"file.txt", "folder"}})
	calls := f.calls("fs/copy")
	if len(calls) != 1 {
		t.Fatal(calls)
	}
	r := calls[0]
	if r.body["dst_dir"] != "/SynoHub/66/Test/目标" || r.body["overwrite"] != false || len(r.body["names"].([]any)) != 2 {
		t.Fatal(r)
	}
	f.dispatch("copy", request{Dir: "/SynoHub/66/Test", Destination: "/NAS", Name: "from-webdav"})
	if len(f.calls("admin/user/create")) != 1 {
		t.Fatal("one principal per DSM account")
	}
}
func TestCrossAccountAndInvalidNamesDoNotDispatch(t *testing.T) {
	f := fixture(t)
	for _, q := range []request{{Action: "copy", Dir: "/NAS", Destination: "/SynoHub/23/Other", Name: "x"}, {Action: "copy", Dir: "/SynoHub/66/Test", Destination: "/NAS", Names: []string{"x", "x"}},
		{Action: "copy", Dir: "/SynoHub/66/Test", Destination: "/NAS", Name: "x", Names: []string{"y"}}, {Action: "copy", Dir: "/SynoHub/66/Test", Destination: "/NAS", Name: "../x"},
		{Action: "copy", Dir: "/SynoHub/66/Test", Destination: "/NAS", Names: []string{}}, {Action: "mkdir", Dir: "/NAS/root/..", Name: "bad"}, {Action: "mkdir", Dir: "/SynoHub/23/Other", Name: "no"}} {
		if _, e := f.handle(66, q); e == nil {
			t.Errorf("accepted %+v", q)
		}
	}
	if len(f.calls("fs/copy"))+len(f.calls("fs/mkdir")) != 0 {
		t.Fatal("invalid request reached upstream")
	}
}
func TestScopeOnlyGrantsCheckedMounts(t *testing.T) {
	f := fixture(t)
	other, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	a, _ := json.Marshal(obj{"root_folder_path": other})
	f.stor = append(f.stor, storage{Mount: "/NAS/blocked", Driver: "Local", Status: "work", Addition: string(a)})
	if _, e := f.handle(66, request{Action: "mkdir", Dir: "/NAS/blocked", Name: "x"}); e == nil {
		t.Fatal("accepted ungranted local scope")
	}
	roots := f.dispatch("home", request{}).(obj)["nas_roots"].([]obj)
	if len(roots) != 1 {
		t.Fatal(roots)
	}
	f.shares = map[string]string{"/NAS/blocked": other}
	roots = f.dispatch("home", request{}).(obj)["nas_roots"].([]obj)
	if len(roots) != 2 {
		t.Fatal(roots)
	}
	f.dispatch("mkdir", request{Dir: "/NAS/blocked", Name: "ok"})
}
func TestSubtasksAreScopedByInheritedCreator(t *testing.T) {
	f := fixture(t)
	p, e := f.worker(66)
	if e != nil {
		t.Fatal(e)
	}
	if e = os.WriteFile(filepath.Join(f.root, "legacy"), []byte("66"), 0600); e != nil {
		t.Fatal(e)
	}
	f.done = []obj{{"id": "expanded", "creator": p.Username, "state": 2, "status": "src object is dir, added all copy tasks of objs"}, {"id": "legacy", "creator": "admin", "state": 2}, {"id": "other", "creator": "not-ours", "state": 2}}
	f.undone = []obj{{"id": "nested", "creator": p.Username, "state": 1, "progress": 42}}
	rows := f.dispatch("tasks", request{}).([]obj)
	if len(rows) != 3 || rows[0]["id"] != "nested" || rows[1]["expanded"] != true || rows[2]["id"] != "legacy" {
		t.Fatalf("bad rows: %+v", rows)
	}
	f.dispatch("cancel", request{Task: "nested"})
	f.dispatch("retry", request{Task: "legacy"})
	if f.calls("task/copy/cancel")[0].auth != "worker-bearer" || f.calls("task/copy/retry")[0].auth != "adm" {
		t.Fatal("wrong control identity")
	}
	if _, e = f.handle(66, request{Action: "cancel", Task: "other"}); e == nil {
		t.Fatal("accepted other task")
	}
	otherRows, e := f.handle(23, request{Action: "tasks"})
	if e != nil || len(otherRows.([]obj)) != 0 {
		t.Fatal("cross account task leak")
	}
}
func TestFolderSymlinkNotTraversed(t *testing.T) {
	f := fixture(t)
	_ = os.Mkdir(filepath.Join(f.local, "folder"), 0700)
	if e := os.Symlink(t.TempDir(), filepath.Join(f.local, "folder", "out")); e != nil {
		t.Skip("symlink unavailable")
	}
	_, e := f.handle(66, request{Action: "copy", Dir: "/NAS", Destination: "/SynoHub/66/Test", Name: "folder"})
	if e == nil || len(f.calls("fs/copy")) != 0 {
		t.Fatal("traversed an alias")
	}
}
