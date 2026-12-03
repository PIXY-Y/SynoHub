package main

import (
	"os"
	"path/filepath"
	"testing"
)

type overrideSource struct {
	*fakeFS
	p, physical string
}

func (f overrideSource) stat(sid, p string) (fsObject, error) {
	if p == f.p {
		var v fsObject
		v.Path = p
		v.Additional.RealPath = f.physical
		return v, nil
	}
	return f.fakeFS.stat(sid, p)
}
func TestCrossVolumeNeverMovesOrErasesOriginal(t *testing.T) {
	r, f := fixture(t)
	temp, e := os.MkdirTemp("/dev/shm", "synohub-recycle-fixture-")
	if e != nil {
		t.Skip("no second tmpfs")
	}
	defer os.Remove(temp)
	m := filepath.Join(temp, "cross")
	file(t, m, "keep")
	defer os.Remove(m)
	sd, _, e := binIdentity(m)
	vd, _, ve := binIdentity(r.vault)
	if e != nil || ve != nil || sd == vd {
		t.Skip("test volumes share dev id")
	}
	r.fs = overrideSource{f, "/homes/demo/cross", m}
	r.validReal = func(p string) bool { return p == m }
	a := legacyRow(t, r, 1001, input{Action: "trash", Paths: []string{"/homes/demo/cross"}})
	if a.OK || f.moves != 0 {
		t.Fatal(a, f.moves)
	}
	if b, _ := os.ReadFile(m); string(b) != "keep" {
		t.Fatal("source changed")
	}
}
func TestRecoverLegacyCentralJournalAfterParkingBeforeCommit(t *testing.T) {
	r, f := fixture(t)
	m := filepath.Join(f.base, "home/docs/f")
	file(t, m, "test")
	a := legacyRow(t, r, 1001, input{Action: "trash", Paths: []string{"/home/docs/f"}})
	if !a.OK {
		t.Fatal(a)
	}
	j, e := r.read(a.ID)
	if e != nil {
		t.Fatal(e)
	}
	parked, _, e := r.sourcePaths(j)
	if e != nil {
		t.Fatal(e)
	}
	j.SourceSide = false // fixture in the on-disk format written before source-side parking
	p, _, v := r.paths(j)
	if e = r.pocket(j); e != nil {
		t.Fatal(e)
	}
	if e = renameNew(parked, filepath.Join(p, "f")); e != nil {
		t.Fatal(e)
	}
	j.Item.Status = "pending"
	if e = r.write(j); e != nil {
		t.Fatal(e)
	}
	if e = r.recover(); e != nil {
		t.Fatal(e)
	}
	j, e = r.read(a.ID)
	if e != nil || j.Item.Status != "stored" || !verified(v, j) {
		t.Fatal("missing parked entry", e)
	}
	result := legacyRow(t, r, 1001, input{Action: "restore", IDs: []string{a.ID}})
	if !result.OK {
		t.Fatal(result)
	}
	if b, _ := os.ReadFile(m); string(b) != "test" {
		t.Fatal("lost parked contents")
	}
}
