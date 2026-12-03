package main

import (
	"errors"
	"os"
	"os/exec"
	"path/filepath"
	"syscall"
	"testing"
)

type mappedFixture struct {
	fileStation
	rows map[string]fsObject
}

func (f mappedFixture) stat(sid, p string) (fsObject, error) {
	if sid != "fixture-session" {
		return fsObject{}, fsError(106)
	}
	o, ok := f.rows[p]
	if !ok {
		return fsObject{}, fsError(407)
	}
	return o, nil
}

func mappedRow(v, p string, dir bool) fsObject {
	o := fsObject{Path: v, IsDir: dir}
	o.Additional.RealPath = p
	return o
}

func TestMappedPathUsesPersonalShareAndRejectsMismatchedSources(t *testing.T) {
	base := t.TempDir()
	home := filepath.Join(base, "homes", "demo")
	if e := os.MkdirAll(home, 0755); e != nil {
		t.Fatal(e)
	}
	file(t, filepath.Join(home, "报告.txt"), "test")
	if e := os.Symlink("报告.txt", filepath.Join(home, "link")); e != nil {
		t.Fatal(e)
	}
	f := mappedFixture{rows: map[string]fsObject{
		"/home":        mappedRow("/home", home, true),
		"/home/报告.txt": mappedRow("/home/报告.txt", filepath.Join(home, "报告.txt"), false),
		"/home/link":   mappedRow("/home/link", filepath.Join(home, "link"), false),
		"/home/wrong":  mappedRow("/home/wrong", filepath.Join(base, "wrong"), false),
	}}
	r := &recycle{fs: f, base: filepath.Join(base, "SynoHub", "回收站"), validReal: func(p string) bool { return underReal(p, base) }}
	if a, e := r.dsmMappedPath("fixture-session", "/home"); e != nil || a.Additional.RealPath != home {
		t.Fatal(a, e)
	}
	if _, e := r.dsmSourcePath("fixture-session", "/home/报告.txt"); e != nil {
		t.Fatal(e)
	}
	for _, p := range []string{"/home", "/home/link", "/home/wrong", "/home/../home/报告.txt", "/SynoHub/回收站/x"} {
		if _, e := r.dsmSourcePath("fixture-session", p); e == nil {
			t.Fatal("accepted", p)
		}
	}
	if _, e := r.dsmSourcePath("wrong-sid", "/home/报告.txt"); !errors.Is(e, fsError(106)) {
		t.Fatal(e)
	}
	mounted := f.rows["/home/报告.txt"]
	mounted.Additional.Mount = "remote"
	f.rows[mounted.Path] = mounted
	if _, e := r.dsmSourcePath("fixture-session", mounted.Path); e == nil {
		t.Fatal("accepted mounted folder")
	}
}

// Exercise real EACCES (rather than returning a fabricated filesystem error).
// The owner authorizes getinfo via DSM; the package UID never gains traversal.
func TestMappedPrivateChildUsesSIDWithoutChangingMode(t *testing.T) {
	const key = "SYNORECYCLE_QA_PRIVATE_ROOT"
	base := os.Getenv(key)
	if base == "" {
		var e error
		base, e = os.MkdirTemp("", "recycle-mapped-")
		if e != nil {
			t.Fatal(e)
		}
		defer os.RemoveAll(base)
		if e = os.Chmod(base, 0755); e != nil {
			t.Fatal(e)
		}
		dir := filepath.Join(base, "personal")
		if e = os.Mkdir(dir, 0700); e != nil {
			t.Fatal(e)
		}
		file(t, filepath.Join(dir, "only-owner.txt"), "fixture")
		if os.Geteuid() == 0 {
			cmd := exec.Command(os.Args[0], "-test.run=^TestMappedPrivateChildUsesSIDWithoutChangingMode$")
			cmd.Env = append(os.Environ(), key+"="+base)
			cmd.SysProcAttr = &syscall.SysProcAttr{Credential: &syscall.Credential{Uid: 65534, Gid: 65534}}
			if out, e := cmd.CombinedOutput(); e != nil {
				t.Fatalf("%v: %s", e, out)
			}
			return
		}
		if e := os.Chmod(dir, 0000); e != nil {
			t.Fatal(e)
		}
		defer os.Chmod(dir, 0700)
	}
	dir := filepath.Join(base, "personal")
	child := filepath.Join(dir, "only-owner.txt")
	if _, e := filepath.EvalSymlinks(child); !os.IsPermission(e) {
		t.Fatalf("fixture should deny package traversal: %v", e)
	}
	virt := "/home/only-owner.txt"
	f := mappedFixture{rows: map[string]fsObject{"/home": mappedRow("/home", dir, true), virt: mappedRow(virt, child, false)}}
	r := &recycle{fs: f, base: filepath.Join(base, "vault"), validReal: func(p string) bool { return underReal(p, base) }}
	if o, e := r.dsmSourcePath("fixture-session", virt); e != nil || o.Additional.RealPath != child {
		t.Fatal(o, e)
	}
	delete(f.rows, virt)
	if _, e := r.dsmSourcePath("fixture-session", virt); !errors.Is(e, fsError(407)) {
		t.Fatal("ignored DSM denial", e)
	}
	if _, e := os.Lstat(child); !os.IsPermission(e) {
		t.Fatal("package gained filesystem access", e)
	}
}
