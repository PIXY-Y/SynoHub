package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"syscall"
	"unsafe"
)

// File Station supplies a virtual folder and (for external shares) its DSM
// real_path. Do not accept an arbitrary system path, or change the NAS ACL.
var usbVolume = regexp.MustCompile(`^volumeUSB[1-9][0-9]*$`)
var usbShare = regexp.MustCompile(`^usbshare([1-9][0-9]*)?(-[1-9][0-9]*)?$`)

func externalPath(virtual, real string) ([]string, error) {
	if !strings.HasPrefix(virtual, "/") || !strings.HasPrefix(real, "/") {
		return nil, errors.New("select a DSM shared folder")
	}
	v, e := parts(virtual[1:])
	if e != nil || len(v) == 0 {
		return nil, errors.New("invalid shared folder")
	}
	r, e := parts(real[1:])
	if e != nil || len(r) < 2 || !(vol.MatchString("/"+r[0]) || usbVolume.MatchString(r[0])) {
		return nil, errors.New("destination is not a DSM storage-volume share")
	}
	if v[0] == "home" {
		if len(r) < 3 || r[1] != "homes" || !slices.Equal(v[1:], r[3:]) {
			return nil, errors.New("personal home does not match the DSM path")
		}
	} else if usbVolume.MatchString(r[0]) && usbShare.MatchString(r[1]) && slices.Equal(v[1:], r[2:]) {
		// DSM may rename an external share in File Station. Confirm aliases.
		if v[0] != r[1] && !(r[1] == "usbshare" && v[0] == "usbshare"+strings.TrimPrefix(r[0], "volumeUSB")) {
			b, err := exec.Command("/usr/syno/sbin/synoshare", "--get-real-path", v[0]).Output()
			if err != nil || strings.TrimSpace(string(b)) != "/"+r[0]+"/"+r[1] {
				return nil, errors.New("USB share does not match the DSM path")
			}
		}
	} else if !slices.Equal(v, r[1:]) {
		return nil, errors.New("shared folder does not match the DSM path")
	}
	if strings.HasPrefix(v[0], ".") {
		return nil, errors.New("invalid shared folder")
	}
	return r, nil
}

func (q *queue) folder(t *task) (*os.Root, error) {
	if inControl(t.Path, legacyControl) || inControl(t.Path, centralControl) {
		if q.share == nil || !inControl(t.Path, q.control()) {
			return nil, errors.New("destination belongs to the other BT control layout")
		}
		p, e := parts(strings.TrimPrefix(t.Path, q.control()+"/"))
		if e != nil || len(p) == 0 || p[0] != "downloads" {
			return nil, errors.New("choose downloads, not the BT control directory")
		}
		return openDir(q.share, p, false)
	}
	p, e := externalPath(t.Path, t.Real)
	if e != nil {
		return nil, e
	}
	root := q.volumes
	if root == nil {
		root, e = os.OpenRoot("/")
		if e != nil {
			return nil, e
		}
		defer root.Close()
	}
	return openDir(root, p, false)
}
func (q *queue) absoluteFolder(t *task) string {
	if strings.HasPrefix(t.Path, q.control()+"/") {
		return filepath.Join(q.share.Name(), strings.TrimPrefix(t.Path, q.control()+"/"))
	}
	if q.volumes != nil {
		return filepath.Join(q.volumes.Name(), t.Real)
	}
	return t.Real
}
func staging(t *task) string { return ".synohub-bt-" + t.ID }
func (q *queue) engineDir(t *task) (*os.Root, error) {
	d, e := q.folder(t)
	if e != nil {
		return nil, e
	}
	if t.Flat {
		defer d.Close()
		return openDir(d, []string{staging(t)}, false)
	}
	if filepath.Base(t.Path) != t.ID {
		d.Close()
		return nil, errors.New("invalid legacy task folder")
	}
	return d, nil
}

type ownedEntry struct {
	Path        string
	Dev, Ino    uint64
	Dir         bool
	Size, Mtime int64
}

func owned(p string, i os.FileInfo) ownedEntry {
	s := i.Sys().(*syscall.Stat_t)
	v := ownedEntry{Path: p, Dev: uint64(s.Dev), Ino: s.Ino, Dir: i.IsDir()}
	if !i.IsDir() {
		v.Size = i.Size()
		v.Mtime = i.ModTime().UnixNano()
	}
	return v
}
func (v ownedEntry) matches(i os.FileInfo) bool {
	if i == nil {
		return false
	}
	return owned(v.Path, i) == v
}
func scanOutput(r *os.Root) ([]ownedEntry, error) {
	var out []ownedEntry
	err := fs.WalkDir(r.FS(), ".", func(p string, d fs.DirEntry, e error) error {
		if e != nil || p == "." {
			return e
		}
		i, e := r.Lstat(p)
		if e != nil {
			return e
		}
		if !(i.IsDir() || i.Mode().IsRegular()) || strings.HasPrefix(p, ".synohub-bt-") {
			return errors.New("unexpected entry in task output")
		}
		out = append(out, owned(p, i))
		return nil
	})
	return out, err
}
func (q *queue) manifest(t *task) ([]ownedEntry, error) {
	b, e := q.private.ReadFile(t.ID + ".outputs.json")
	if e != nil {
		return nil, e
	}
	var x []ownedEntry
	e = json.Unmarshal(b, &x)
	return x, e
}

// DSM x86_64 Linux renameat2(RENAME_NOREPLACE): publish a whole torrent
// root atomically without overwriting a sibling file, including on retry.
func place(src, dst *os.Root, from, to string) error {
	a, e := src.Open(".")
	if e != nil {
		return e
	}
	defer a.Close()
	b, e := dst.Open(".")
	if e != nil {
		return e
	}
	defer b.Close()
	n, e := syscall.BytePtrFromString(from)
	if e != nil {
		return e
	}
	target, e := syscall.BytePtrFromString(to)
	if e != nil {
		return e
	}
	_, _, errno := syscall.Syscall6(316, a.Fd(), uintptr(unsafe.Pointer(n)), b.Fd(), uintptr(unsafe.Pointer(target)), 1, 0)
	if errno != 0 {
		return errno
	}
	return nil
}

func (q *queue) publishFiles(t *task) error {
	d, e := q.folder(t)
	if e != nil {
		return e
	}
	defer d.Close()
	stage, e := d.OpenRoot(staging(t))
	if e != nil && !os.IsNotExist(e) {
		return e
	}
	if stage != nil {
		defer stage.Close()
	}
	entries, e := q.manifest(t)
	if os.IsNotExist(e) && stage != nil {
		if entries, e = scanOutput(stage); e == nil {
			e = writeJSON(q.private, t.ID+".outputs.json", entries)
		}
	}
	if e != nil {
		return e
	}
	for _, v := range entries {
		if strings.Contains(v.Path, "/") {
			continue
		}
		i, e := d.Lstat(v.Path)
		if e == nil {
			if !v.matches(i) {
				return fmt.Errorf("同名文件已存在，未覆盖：%s", v.Path)
			}
			continue
		}
		if !os.IsNotExist(e) {
			return e
		}
		if stage == nil {
			return errors.New("unfinished task output missing")
		}
		i, e = stage.Lstat(v.Path)
		if e != nil || !v.matches(i) {
			return errors.New("task output changed")
		}
		if e = place(stage, d, v.Path, v.Path); e != nil {
			return fmt.Errorf("publish %s: %w", v.Path, e)
		}
	}
	e = d.Remove(staging(t))
	if os.IsNotExist(e) {
		return nil
	}
	return e
}

// A manifest records identity, not just names. A replacement or a new file
// put into a downloaded torrent directory after completion is left alone.
func unlinkOwned(d *os.Root, entries []ownedEntry) error {
	for n := len(entries) - 1; n >= 0; n-- {
		v := entries[n]
		parent, leaf := filepath.Split(v.Path)
		var r *os.Root
		if parent == "" {
			r = d
		} else {
			// Do not traverse a directory that was replaced with a symlink.
			cur, e := d.OpenRoot(".")
			if e != nil {
				return e
			}
			skip := false
			for _, p := range strings.Split(strings.TrimSuffix(parent, "/"), "/") {
				i, err := cur.Lstat(p)
				if os.IsNotExist(err) || err == nil && !i.IsDir() {
					skip = true
					break
				}
				if err != nil {
					cur.Close()
					return err
				}
				next, err := cur.OpenRoot(p)
				cur.Close()
				if err != nil {
					return err
				}
				cur = next
			}
			if skip {
				cur.Close()
				continue
			}
			r = cur
		}
		i, e := r.Lstat(leaf)
		if e == nil && v.matches(i) {
			e = r.Remove(leaf)
		}
		if r != d {
			r.Close()
		}
		if e != nil && !os.IsNotExist(e) && !(v.Dir && errors.Is(e, syscall.ENOTEMPTY)) {
			return e
		}
	}
	return nil
}

type keepNotice string

func (n keepNotice) Error() string { return string(n) }
func (q *queue) remove(t *task, files bool) error {
	var note error
	if t.Flat {
		if files {
			d, e := q.folder(t)
			if e != nil {
				return e
			}
			defer d.Close()
			entries, e := q.manifest(t)
			if e != nil && !os.IsNotExist(e) {
				return e
			}
			if e = unlinkOwned(d, entries); e != nil {
				return e
			}
			// Only the worker-created, task-private staging directory (if any).
			if e = d.RemoveAll(staging(t)); e != nil {
				return e
			}
		} else if t.State != "completed" {
			// Expose partial data too when the user chose to keep files.
			if e := q.publishFiles(t); e != nil {
				// Removing the queue record must still work when a name is
				// occupied or the selected volume has since gone offline.
				leaf := staging(t)
				if d, er := q.folder(t); er == nil {
					keep := "BT-保留-" + t.ID
					if place(d, d, leaf, keep) == nil {
						leaf = keep
					}
					d.Close()
				}
				note = keepNotice(filepath.Join(t.Path, leaf))
			}
		}
	} else if files {
		if e := q.removeLegacyFiles(t); e != nil {
			return e
		}
	}
	for _, ext := range []string{".torrent", ".magnet", ".resume", ".resume.tmp", ".outputs.json"} {
		if e := q.private.Remove(t.ID + ext); e != nil && !os.IsNotExist(e) {
			return e
		}
	}
	q.tasks = slices.DeleteFunc(q.tasks, func(item *task) bool { return item.ID == t.ID })
	return note
}
