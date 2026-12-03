package main

import (
	"bytes"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"syscall"
)

type decoder struct {
	b []byte
	i int
}

func (d *decoder) value(depth int) (any, error) {
	if d.i >= len(d.b) || depth > 128 {
		return nil, fmt.Errorf("invalid bencode")
	}
	marker := d.b[d.i]
	d.i++
	switch marker {
	case 'i':
		j := bytes.IndexByte(d.b[d.i:], 'e')
		if j < 0 {
			return nil, io.ErrUnexpectedEOF
		}
		v, e := strconv.ParseInt(string(d.b[d.i:d.i+j]), 10, 64)
		d.i += j + 1
		return v, e
	case 'd', 'l':
		m := map[string]any{}
		var l []any
		for d.i < len(d.b) && d.b[d.i] != 'e' {
			v, e := d.value(depth + 1)
			if e != nil {
				return nil, e
			}
			if marker == 'l' {
				l = append(l, v)
			} else {
				k, ok := v.(string)
				if !ok {
					return nil, fmt.Errorf("invalid key")
				}
				v, e = d.value(depth + 1)
				if e != nil {
					return nil, e
				}
				m[k] = v
			}
		}
		if d.i >= len(d.b) {
			return nil, io.ErrUnexpectedEOF
		}
		d.i++
		if marker == 'l' {
			return l, nil
		}
		return m, nil
	default:
		d.i--
		j := bytes.IndexByte(d.b[d.i:], ':')
		if j < 1 || j > 9 {
			return nil, fmt.Errorf("invalid length")
		}
		n, e := strconv.Atoi(string(d.b[d.i : d.i+j]))
		d.i += j + 1
		if e != nil || n < 0 || n > len(d.b)-d.i {
			return nil, io.ErrUnexpectedEOF
		}
		s := string(d.b[d.i : d.i+n])
		d.i += n
		return s, nil
	}
}

// Older packages used an exclusive UUID directory, but an owner may since
// have added unrelated files. Select only paths named by the torrent.
func (q *queue) removeLegacyFiles(t *task) error {
	d, e := q.engineDir(t)
	if e != nil {
		return e
	}
	defer d.Close()
	paths := map[string]bool{}
	add := func(p string) {
		if p == "" {
			return
		}
		for _, c := range strings.Split(p, "/") {
			if !segment(c) {
				return
			}
		}
		for p != "." {
			paths[p] = true
			p = filepath.Dir(p)
		}
	}
	for _, ext := range []string{".torrent", ".resume"} {
		b, er := q.private.ReadFile(t.ID + ext)
		if er != nil || len(b) > 16<<20 {
			continue
		}
		x, er := (&decoder{b: b}).value(0)
		if er != nil {
			continue
		}
		m, _ := x.(map[string]any)
		info, _ := m["info"].(map[string]any)
		s, _ := info["name.utf-8"].(string)
		if s == "" {
			s, _ = info["name"].(string)
		}
		if !segment(s) {
			continue
		}
		if _, ok := info["length"]; ok {
			add(s)
		}
		list, _ := info["files"].([]any)
		for _, f := range list {
			v, _ := f.(map[string]any)
			pieces, _ := v["path.utf-8"].([]any)
			if pieces == nil {
				pieces, _ = v["path"].([]any)
			}
			rel := s
			for _, item := range pieces {
				c, _ := item.(string)
				if !segment(c) {
					rel = ""
					break
				}
				rel += "/" + c
			}
			add(rel)
		}
		var walk func(map[string]any, string)
		walk = func(m map[string]any, p string) {
			for k, v := range m {
				if k == "" {
					add(p)
				} else if segment(k) {
					b, _ := v.(map[string]any)
					walk(b, p+"/"+k)
				}
			}
		}
		tree, _ := info["file tree"].(map[string]any)
		walk(tree, s)
		if len(paths) > 0 {
			break
		}
	}
	// Magnets finished on an older package can lack cached metadata.
	if len(paths) == 0 && t.Name != t.ID && segment(t.Name) {
		if i, er := d.Lstat(t.Name); er == nil && i.Mode().IsRegular() {
			add(t.Name)
		}
	}
	all, e := scanOutput(d)
	if e != nil {
		return e
	}
	if len(all) > 0 && len(paths) == 0 {
		return errors.New("旧任务缺少可核对的文件清单；请仅移除任务，随后在文件管理中核对文件")
	}
	own := slices.DeleteFunc(all, func(v ownedEntry) bool { return !paths[v.Path] })
	if e = unlinkOwned(d, own); e != nil {
		return e
	}
	parent, e := os.OpenRoot(filepath.Dir(q.absoluteFolder(t)))
	if e != nil {
		return e
	}
	defer parent.Close()
	e = parent.Remove(t.ID)
	if errors.Is(e, syscall.ENOTEMPTY) || os.IsNotExist(e) {
		return nil
	}
	return e
}
