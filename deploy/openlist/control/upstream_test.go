package main

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"net"
	"net/http"
	"net/http/httptest"
	"net/http/httputil"
	"os"
	"os/exec"
	"path/filepath"
	"reflect"
	"testing"
	"time"
)

// Opt-in contract test with the exact upstream binary. Only a Unix socket and a
// loopback WebDAV fixture, no NAS, cloud account, or third-party login required.
func TestUpstreamNestedBatch(t *testing.T) {
	bin := os.Getenv("OPENLIST_TEST_BINARY")
	if bin == "" {
		t.Skip("set OPENLIST_TEST_BINARY to a v4.2.10 executable")
	}
	root := t.TempDir()
	sock := filepath.Join(root, "api.sock")
	process := exec.Command(bin, "server", "--data", filepath.Join(root, "data"))
	process.Env = append(os.Environ(), "OPENLIST_HTTP_PORT=-1", "OPENLIST_HTTPS_PORT=-1", "OPENLIST_UNIX_FILE="+sock, "OPENLIST_UNIX_FILE_PERM=0600", "OPENLIST_ADDR=127.0.0.1")
	if e := process.Start(); e != nil {
		t.Fatal(e)
	}
	t.Cleanup(func() { _ = process.Process.Kill(); _ = process.Wait() })
	transport := &http.Transport{DialContext: func(ctx context.Context, _, _ string) (net.Conn, error) {
		return (&net.Dialer{}).DialContext(ctx, "unix", sock)
	}}
	defer transport.CloseIdleConnections()
	volume, links := driveVolumeFixture(t)
	linkShareFixture(t, volume, links, "SynoHub")
	s := &control{upstream: &http.Client{Transport: transport, Timeout: 10 * time.Second}, root: filepath.Join(root, "jobs")}
	for _, p := range []string{s.root, filepath.Join(root, "wire")} {
		if e := os.Mkdir(p, 0700); e != nil {
			t.Fatal(e)
		}
	}
	for i := 0; i < 150; i++ {
		var v obj
		if s.callAs("", "public/init_status", nil, &v) == nil {
			break
		}
		time.Sleep(100 * time.Millisecond)
	}
	var key [24]byte
	if _, e := rand.Read(key[:]); e != nil {
		t.Fatal(e)
	}
	pw := hex.EncodeToString(key[:])
	if e := s.callAs("", "public/init/setup", obj{"username": "admin", "password": pw}, nil); e != nil {
		t.Fatal(e)
	}
	admin, e := s.loginWorker(principal{Username: "admin", Password: pw})
	if e != nil {
		t.Fatal(e)
	}
	s.admin = admin
	if e = s.initLocal(links); e != nil {
		t.Fatal(e)
	}
	if e = s.enableMountQuota(); e != nil {
		t.Fatalf("enable per-mount quota: %v", e)
	}
	var quota struct {
		Details *struct {
			Used  int64 `json:"used_space"`
			Total int64 `json:"total_space"`
		} `json:"mount_details"`
	}
	if e = s.call("fs/get", obj{"path": "/NAS"}, &quota); e != nil || quota.Details == nil || quota.Details.Total <= 0 || quota.Details.Used < 0 {
		t.Fatalf("official fs/get did not return the mounted fixture disk usage: %+v, %v", quota, e)
	}
	addition, _ := json.Marshal(obj{"root_folder_path": filepath.Join(root, "wire")})
	if e = s.call("admin/storage/create", obj{"mount_path": "/wire", "addition": string(addition), "driver": "Local", "cache_expiration": 0}, nil); e != nil {
		t.Fatal(e)
	}
	if e = s.call("admin/user/create", obj{"username": "fixture-dav", "password": pw, "role": 0, "permission": 0x308, "base_path": "/wire"}, nil); e != nil {
		t.Fatal(e)
	}
	proxy := httptest.NewServer(&httputil.ReverseProxy{Transport: transport, Director: func(r *http.Request) { r.URL.Scheme = "http"; r.URL.Host = "localhost" }})
	t.Cleanup(proxy.Close)
	uid := 66
	cloud := "/SynoHub/66/dav"
	if _, e = s.handle(uid, request{Action: "add", Driver: "WebDav", Name: "dav", Values: map[string]string{"address": proxy.URL + "/dav/", "username": "fixture-dav", "password": pw}}); e != nil {
		t.Fatal(e)
	}
	paths := map[string]string{"nested/inner/one": "one", "nested/two": "two", "top": "top"}
	for p, v := range paths {
		f := filepath.Join(s.local, p)
		if e = os.MkdirAll(filepath.Dir(f), 0700); e != nil {
			t.Fatal(e)
		}
		if e = os.WriteFile(f, []byte(v), 0600); e != nil {
			t.Fatal(e)
		}
	}
	if e = os.Mkdir(filepath.Join(s.local, "nested/empty"), 0700); e != nil {
		t.Fatal(e)
	}
	type row struct {
		ID       string
		State    int
		Expanded bool
	}
	tasks := func() []row {
		t.Helper()
		data, e := s.handle(uid, request{Action: "tasks"})
		if e != nil {
			t.Fatal(e)
		}
		b, _ := json.Marshal(data)
		var list []row
		if e = json.Unmarshal(b, &list); e != nil {
			t.Fatal(e)
		}
		return list
	}
	run := func(src, dst, dir, disk string) {
		t.Helper()
		if _, e := s.handle(uid, request{Action: "mkdir", Dir: dst, Name: dir}); e != nil {
			t.Fatalf("mkdir: %s", e)
		}
		prev := map[string]bool{}
		for _, r := range tasks() {
			prev[r.ID] = true
		}
		if n, e := s.handle(uid, request{Action: "copy", Dir: src, Destination: dst + "/" + dir, Names: []string{"top", "nested"}}); e != nil || n != 2 {
			t.Fatalf("submit: %v, %v", n, e)
		}
		deadline := time.Now().Add(22 * time.Second)
		n, dispatched := 0, 0
		for time.Now().Before(deadline) {
			n, dispatched = 0, 0
			for _, r := range tasks() {
				if prev[r.ID] {
					continue
				}
				if r.State == 7 {
					t.Fatal("failed at upstream")
				}
				if r.State == 2 {
					n++
					if r.Expanded {
						dispatched++
					}
				}
			}
			if n == 6 && dispatched == 3 {
				break
			}
			time.Sleep(100 * time.Millisecond)
		}
		if n != 6 || dispatched != 3 {
			t.Fatalf("expected 3 directories+3 files; got done=%d expanded=%d", n, dispatched)
		}
		for p, v := range paths {
			b, e := os.ReadFile(filepath.Join(disk, dir, p))
			if e != nil || string(b) != v {
				t.Fatalf("read-back %s: %v", p, e)
			}
		}
		if st, e := os.Stat(filepath.Join(disk, dir, "nested/empty")); e != nil || !st.IsDir() {
			t.Fatal("empty directory not copied")
		}
		t.Logf("%s -> %s: rows=%d (directories expanded=%d); all files verified", src, dst, n, dispatched)
	}
	run("/NAS", cloud, "upload", filepath.Join(root, "wire"))
	run(cloud+"/upload", "/NAS", "back", s.local)
	verifyRealDownload(t,s,uid,cloud)
	// A source outside the mapped NAS share is read through the user's File Station
	// API, streamed to actual OpenList fs/put and written by the WebDAV driver.
	dsmBytes := []byte("private File Station source\n")
	s.authURL = sourceFixture(t, dsmBytes).URL
	dsmReq := request{Sid: "fixture-auth", Dir: "/home", Name: "Folder", Destination: cloud}
	if e = s.runDSMUpload(context.Background(), uid, dsmReq, func(int64, int64) {}); e != nil {
		t.Fatal(e)
	}
	b, e := os.ReadFile(filepath.Join(root, "wire", "Folder", "source + 1.bin"))
	if e != nil || string(b) != string(dsmBytes) {
		t.Fatal("DSM to WebDAV read-back mismatch", e)
	}
	if e = s.runDSMUpload(context.Background(), uid, dsmReq, func(int64, int64) {}); e == nil {
		t.Fatal("existing WebDAV file overwritten")
	}
	foreign, e := s.handle(uid+1, request{Action: "tasks"})
	if e != nil || !reflect.DeepEqual(foreign, []obj{}) {
		t.Fatal("tasks visible to another user")
	}
}
