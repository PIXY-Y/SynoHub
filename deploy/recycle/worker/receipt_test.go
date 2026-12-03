package main

import (
	"os"
	"os/exec"
	"path"
	"path/filepath"
	"strings"
	"syscall"
	"testing"
)

// Model DSM's ability to enumerate the user's protected directories even when
// the package process has only search permission on them.
type ownerListing struct{ *fakeFS }

func (f ownerListing) children(s, p string) ([]fsObject, error) {
	if s != "alice" {
		return nil, fsError(407)
	}
	parts := strings.Split(strings.TrimPrefix(p, "/home/docs/"), "/")
	var names []string
	switch {
	case len(parts) == 1:
		names = []string{"nested", "empty"}
	case len(parts) == 2 && parts[1] == "nested":
		names = []string{"1K.bin"}
	}
	var out []fsObject
	for _, name := range names {
		v, e := f.stat(s, path.Join(p, name))
		if e != nil {
			return nil, e
		}
		out = append(out, v)
	}
	return out, nil
}
func TestDirectoryReceiptUnderActualUnprivilegedUID(t *testing.T) {
	if vault := os.Getenv("RECYCLE_RECEIPT_TEST_VAULT"); vault != "" {
		r, f := fixture(t)
		r.vault = vault
		r.fs = ownerListing{f}
		p := "/home/docs/protected"
		src := filepath.Join(f.base, p)
		for _, d := range []string{src, filepath.Join(src, "nested"), filepath.Join(src, "empty")} {
			if e := os.Mkdir(d, 0700); e != nil {
				t.Fatal(e)
			}
		}
		file(t, filepath.Join(src, "nested", "1K.bin"), strings.Repeat("A", 1024))
		if e := os.Chmod(src, 0311); e != nil {
			t.Fatal(e)
		}
		defer os.Chmod(src, 0700)
		if _, e := os.ReadDir(src); !os.IsPermission(e) {
			t.Fatalf("expected real EACCES, got %v", e)
		}
		a := legacyRow(t, r, 1001, input{Action: "trash", Paths: []string{p}})
		if !a.OK {
			t.Fatal(a)
		}
		j, e := r.read(a.ID)
		if e != nil || len(j.Receipt) != 4 {
			t.Fatal("unexpected DSM receipt size", len(j.Receipt), e)
		}
		j.Item.Status = "pending"
		if e = r.write(j); e != nil {
			t.Fatal(e)
		}
		if e = r.recover(); e != nil {
			t.Fatal(e)
		}
		if _, e = r.handle("alice", 1001, input{Action: "list"}); e != nil {
			t.Fatal(e)
		}
		if x := legacyRow(t, r, 1001, input{Action: "restore", IDs: []string{a.ID}}); !x.OK {
			t.Fatal(x)
		}
		if b, e := os.ReadFile(filepath.Join(src, "nested", "1K.bin")); e != nil || string(b) != strings.Repeat("A", 1024) {
			t.Fatal(e, "payload")
		}
		if x, e := os.Stat(filepath.Join(src, "empty")); e != nil || !x.IsDir() {
			t.Fatal("lost empty directory")
		}
		a = legacyRow(t, r, 1001, input{Action: "trash", Paths: []string{p}})
		if !a.OK {
			t.Fatal(a)
		}
		j, _ = r.read(a.ID)
		if e = r.purge(j); e == nil {
			t.Fatal("purged protected directory without user session")
		}
		if x := legacyRow(t, r, 1001, input{Action: "purge", IDs: []string{a.ID}}); !x.OK {
			t.Fatal(x)
		}
		return
	}
	if os.Geteuid() != 0 {
		t.Skip("isolated Linux root required for real UID drop")
	}
	temp, e := os.MkdirTemp("/tmp", "receipt-uid-")
	if e != nil {
		t.Fatal(e)
	}
	defer os.RemoveAll(temp)
	vault, e := os.MkdirTemp("/dev/shm", "receipt-vault-")
	if e != nil {
		t.Skip("second device required")
	}
	defer os.Remove(vault)
	for _, d := range []string{temp, vault} {
		if e = os.Chown(d, 65534, 65534); e != nil {
			t.Fatal(e)
		}
	}
	cmd := exec.Command(os.Args[0], "-test.run=^TestDirectoryReceiptUnderActualUnprivilegedUID$")
	cmd.Env = append(os.Environ(), "TMPDIR="+temp, "RECYCLE_RECEIPT_TEST_VAULT="+vault)
	cmd.SysProcAttr = &syscall.SysProcAttr{Credential: &syscall.Credential{Uid: 65534, Gid: 65534}}
	if out, e := cmd.CombinedOutput(); e != nil {
		t.Fatalf("unprivileged receipt: %v: %s", e, out)
	}
}
