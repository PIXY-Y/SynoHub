package main

import (
	"bytes"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func differentVault(t *testing.T, r *recycle) {
	t.Helper()
	d, e := os.MkdirTemp("/dev/shm", "recycle-vault-")
	if e != nil {
		t.Skip("no second fixture filesystem")
	}
	t.Cleanup(func() { _ = os.Remove(d) })
	a, _, e := binIdentity(r.base)
	b, _, e2 := binIdentity(d)
	if e != nil || e2 != nil || a == b {
		t.Skip("needs two filesystem devices")
	}
	r.vault = d
}
func TestCrossShareFileAndNestedDirRestoreInPlace(t *testing.T) {
	testSourceRoundtrip(t, true)
}
func TestSameShareFileAndNestedDirUseRenameNotCopyMove(t *testing.T) {
	testSourceRoundtrip(t, false)
}
func testSourceRoundtrip(t *testing.T, different bool) {
	t.Helper()
	r, f := fixture(t)
	p := "/SynoHub/test-one"
	if different {
		differentVault(t, r)
		p = "/home/docs/one"
	}
	data := bytes.Repeat([]byte{0x30, 0x55, 0x83, 0xc9}, 256)
	for _, isDir := range []bool{false, true} {
		src := filepath.Join(f.base, p)
		payload := src
		if isDir {
			if e := os.MkdirAll(filepath.Join(src, "nested", "empty"), 0700); e != nil {
				t.Fatal(e)
			}
			payload = filepath.Join(src, "nested", "payload")
		}
		if e := os.WriteFile(payload, data, 0600); e != nil {
			t.Fatal(e)
		}
		statBefore, _ := os.Stat(src)
		a := legacyRow(t, r, 1001, input{Action: "trash", Paths: []string{p}})
		if !a.OK {
			t.Fatal(a)
		}
		j, e := r.read(a.ID)
		if e != nil || !j.SourceSide {
			t.Fatal(j, e)
		}
		parked, _, _ := r.sourcePaths(j)
		if !verified(parked, j) || !missingFile(src) {
			t.Fatal("not parked as original")
		}
		j.Item.Status = "pending"
		if e = r.write(j); e != nil {
			t.Fatal(e)
		}
		if e = r.recover(); e != nil {
			t.Fatal(e)
		}
		file(t, src, "same name")
		if legacyRow(t, r, 1001, input{Action: "restore", IDs: []string{a.ID}}).OK {
			t.Fatal("overwrote conflicting target")
		}
		if b, _ := os.ReadFile(src); string(b) != "same name" || !verified(parked, j) {
			t.Fatal("conflicting file changed")
		}
		if e = os.Remove(src); e != nil {
			t.Fatal(e)
		}
		if re := legacyRow(t, r, 1001, input{Action: "restore", IDs: []string{a.ID}}); !re.OK {
			t.Fatal(re)
		}
		after, e := os.Stat(src)
		if e != nil || !os.SameFile(statBefore, after) || after.Mode() != statBefore.Mode() {
			t.Fatal("object replaced")
		}
		if b, e := os.ReadFile(payload); e != nil || !bytes.Equal(b, data) {
			t.Fatal("lost payload")
		}
		if isDir {
			if ents, e := os.ReadDir(filepath.Join(src, "nested", "empty")); e != nil || len(ents) != 0 {
				t.Fatal("empty dir not preserved")
			}
		} else if e = os.Remove(src); e != nil {
			t.Fatal(e)
		}
	}
	if f.moves != 0 {
		t.Fatal("crossed share")
	}
}
func TestCrossShareRetentionUsesOnlyOwnerAndPreservesChangedTree(t *testing.T) {
	r, f := fixture(t)
	differentVault(t, r)
	clock := time.Unix(1850000000, 0)
	r.now = func() time.Time { return clock }
	p := "/home/docs/d"
	src := filepath.Join(f.base, p)
	if e := os.MkdirAll(filepath.Join(src, "nested", "empty"), 0700); e != nil {
		t.Fatal(e)
	}
	file(t, filepath.Join(src, "file"), strings.Repeat("1", 1024))
	f.deny = true
	if a := legacyRow(t, r, 1001, input{Action: "trash", Paths: []string{p}}); a.OK {
		t.Fatal("accepted denied DSM rename")
	}
	f.deny = false
	a := legacyRow(t, r, 1001, input{Action: "trash", Paths: []string{p}})
	if !a.OK {
		t.Fatal(a)
	}
	if legacyRow(t, r, 1002, input{Action: "purge", IDs: []string{a.ID}}).OK {
		t.Fatal("other owner could purge")
	}
	d := 1
	_, e := r.handle("alice", 1001, input{Action: "retention", Days: &d})
	if e != nil {
		t.Fatal(e)
	}
	clock = clock.Add(25 * time.Hour)
	f.deny = true
	if _, e = r.handle("alice", 1001, input{Action: "list"}); e != nil {
		t.Fatal(e)
	}
	if _, e = r.read(a.ID); e != nil {
		t.Fatal("lost unauthorized record")
	}
	f.deny = false
	v, e := r.handle("alice", 1001, input{Action: "list"})
	if e != nil || len(v.(map[string]any)["items"].([]item)) != 0 {
		t.Fatal(v, e)
	}
	if _, e = r.read(a.ID); e == nil {
		t.Fatal("not expired")
	}
	file(t, src, "before")
	a = legacyRow(t, r, 1001, input{Action: "trash", Paths: []string{p}})
	if !a.OK {
		t.Fatal(a)
	}
	j, _ := r.read(a.ID)
	parked, _, _ := r.sourcePaths(j)
	file(t, parked, "tampered")
	if legacyRow(t, r, 1001, input{Action: "purge", IDs: []string{a.ID}}).OK {
		t.Fatal("removed changed object")
	}
	if b, _ := os.ReadFile(parked); string(b) != "tampered" {
		t.Fatal("lost modified object")
	}
}
