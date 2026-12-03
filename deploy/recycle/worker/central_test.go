package main

import (
	"crypto/sha256"
	"fmt"
	"io"
	"os"
	"path"
	"path/filepath"
	"testing"
)

func (f *fakeFS) digest(s, p string, size int64) (string, error) {
	if _, e := f.who(s); e != nil {
		return "", e
	}
	b, e := os.ReadFile(filepath.Join(f.base, p))
	if e != nil || int64(len(b)) != size {
		return "", fmt.Errorf("digest size mismatch")
	}
	return fmt.Sprintf("%x", sha256.Sum256(b)), nil
}
func (f *fakeFS) copy(s, p, to string) error {
	if _, e := f.who(s); e != nil {
		return e
	}
	if f.deny {
		return fsError(407)
	}
	src := filepath.Join(f.base, p)
	dest := filepath.Join(f.base, to, path.Base(p))
	return filepath.WalkDir(src, func(v string, d os.DirEntry, err error) error {
		if err != nil {
			return err
		}
		rel, e := filepath.Rel(src, v)
		if e != nil {
			return e
		}
		target := filepath.Join(dest, rel)
		st, e := d.Info()
		if e != nil {
			return e
		}
		if d.IsDir() {
			return os.Mkdir(target, st.Mode().Perm())
		}
		if !st.Mode().IsRegular() {
			return fmt.Errorf("not a file")
		}
		out, e := os.OpenFile(target, os.O_CREATE|os.O_EXCL|os.O_WRONLY, st.Mode().Perm())
		if e != nil {
			return e
		}
		defer out.Close()
		in, e := os.Open(v)
		if e != nil {
			return e
		}
		defer in.Close()
		_, e = io.Copy(out, in)
		return e
	})
}
func TestCentralStoresActualNamedFileAndNoSourceSideTombstone(t *testing.T) {
	r, f := fixture(t)
	src := "/home/docs/照片.png"
	real := filepath.Join(f.base, src)
	file(t, real, "123")
	a := row(t, r, 1001, input{Action: "trash", Paths: []string{src}})
	if !a.OK {
		t.Fatal(a)
	}
	j, e := r.read(a.ID)
	if e != nil || !j.Central || j.SourceSide {
		t.Fatal(j, e)
	}
	pocket, _, held := r.centralPaths(j)
	if !missingFile(real) || !missingFile(filepath.Join(f.base, held)) {
		t.Fatal("source or temporary claim remains")
	}
	if b, e := os.ReadFile(filepath.Join(pocket, path.Base(src))); e != nil || string(b) != "123" {
		t.Fatal("not in central folder", e)
	}
	if b := row(t, r, 1001, input{Action: "restore", IDs: []string{a.ID}}); !b.OK {
		t.Fatal(b)
	}
	if b, e := os.ReadFile(real); e != nil || string(b) != "123" {
		t.Fatal("restore", e)
	}
}

func (f *fakeFS) accessProof(s, p string) (string, error) { return "posix", nil }
func (f *fakeFS) mkdir(s, p string) error                 { return os.Mkdir(filepath.Join(f.base, p), 0700) }
func (f *fakeFS) put(s, v, source string, size, mtime int64, replace bool) error {
	flags := os.O_CREATE | os.O_WRONLY | os.O_EXCL
	if replace {
		flags = os.O_TRUNC | os.O_WRONLY
	}
	out, e := os.OpenFile(filepath.Join(f.base, v), flags, 0600)
	if e != nil {
		return e
	}
	defer out.Close()
	if source != "" {
		in, e := os.Open(filepath.Join(f.base, source))
		if e != nil {
			return e
		}
		defer in.Close()
		_, e = io.Copy(out, in)
		return e
	}
	return nil
}
