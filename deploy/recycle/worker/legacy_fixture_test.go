package main

import (
	"errors"
	"fmt"
	"os"
	"path"
	"path/filepath"
	"testing"
)

func (r *recycle) legacyTrash(sid string, uid int, p string) (item, error) {
	if !properSource(p) {
		return item{}, errors.New("不能回收共享根、套件目录或系统路径")
	}
	f, e := r.fs.stat(sid, p)
	if e != nil {
		return item{}, e
	}
	resolved, e := filepath.EvalSymlinks(f.Additional.RealPath)
	if e != nil || resolved != f.Additional.RealPath || !r.validReal(resolved) || filepath.Base(resolved) != path.Base(p) || underReal(resolved, r.base) || underReal(r.base, resolved) {
		return item{}, errors.New("无法核实来源位置（不跟随链接），原项目已保留")
	}
	dev, ino, e := binIdentity(resolved)
	if e != nil {
		return item{}, errors.New("套件没有来源元数据的访问权，原项目已保留")
	}
	id, e := freshID()
	if e != nil {
		return item{}, e
	}
	tree, e := treeIdentity(resolved, dev)
	j := record{Item: item{ID: id, Path: p, Name: path.Base(p), Dir: f.IsDir, Size: f.Additional.Size, Deleted: r.now().Unix(), Status: "pending"}, Real: resolved, UID: uid, Device: dev, Inode: ino, Tree: tree}
	if e != nil && f.IsDir && os.IsPermission(e) {
		j.Receipt, e = r.receipt(sid, p, resolved, dev)
	}
	if e != nil {
		return item{}, fmt.Errorf("回收项不能完整核验，原项目已保留：%w", e)
	}
	j.SourceSide = true
	return r.sourceTrash(sid, j)
}

func legacyRow(t *testing.T, r *recycle, uid int, q input) answer {
	t.Helper()
	if q.Action != "trash" {
		return row(t, r, uid, q)
	}
	sid := "alice"
	if uid == 1002 {
		sid = "bob"
	}
	it, e := r.legacyTrash(sid, uid, q.Paths[0])
	a := answer{Path: q.Paths[0], ID: it.ID, OK: e == nil}
	if e != nil {
		a.Error = e.Error()
	}
	return a
}
