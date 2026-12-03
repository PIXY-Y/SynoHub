package main

import (
	"errors"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strings"
)

// The package account can often stat an object but not readdir a DSM user's
// home folder. Obtain directory enumeration with File Station and the user's
// current SID. Keep only metadata, never the session, in the private journal.
type receiptNode struct {
	Rel         string
	Dir         bool
	Size, Mtime int64
	UID, GID    int
	Inode       uint64 `json:",omitempty"`
}

func (r *recycle) receipt(sid, virtual, real string, dev uint64) ([]receiptNode, error) {
	root, e := r.fs.stat(sid, virtual)
	if e != nil {
		return nil, e
	}
	todo := []fsObject{root}
	rows := []receiptNode{}
	seen := map[string]bool{}
	for len(todo) > 0 {
		f := todo[len(todo)-1]
		todo = todo[:len(todo)-1]
		rel := "."
		if f.Path != virtual {
			if !strings.HasPrefix(f.Path, virtual+"/") {
				return nil, errors.New("DSM 返回了目录外的路径")
			}
			rel = strings.TrimPrefix(f.Path, virtual+"/")
			if rel == "." || path.Clean(rel) != rel || len(strings.Split(rel, "/")) > 128 {
				return nil, errors.New("目录过深或路径异常")
			}
		}
		phys := filepath.Join(real, rel)
		if seen[rel] || f.Code != 0 || f.Additional.RealPath != phys || f.Additional.Time == nil || f.Additional.Owner == nil || f.Additional.Mount != "" && f.Additional.Mount != "none" {
			return nil, errors.New("DSM 未完整核实目录项目")
		}
		seen[rel] = true
		n := receiptNode{Rel: rel, Dir: f.IsDir, Size: f.Additional.Size, Mtime: f.Additional.Time.Mtime, UID: f.Additional.Owner.UID, GID: f.Additional.Owner.GID}
		d, ino, err := binIdentity(phys)
		if err == nil {
			if d != dev {
				return nil, errors.New("包含其他文件系统，已保留")
			}
			n.Inode = ino
		} else if !os.IsPermission(err) {
			return nil, err
		}
		rows = append(rows, n)
		if len(rows) > 100000 {
			return nil, errors.New("目录项超过单次核验上限")
		}
		if f.IsDir {
			children, e := r.fs.children(sid, f.Path)
			if e != nil {
				return nil, e
			}
			for _, c := range children {
				if path.Dir(c.Path) != f.Path || path.Clean(c.Path) != c.Path || c.Path == f.Path {
					return nil, errors.New("DSM 目录内容不匹配")
				}
			}
			todo = append(todo, children...)
		}
	}
	sort.Slice(rows, func(i, j int) bool { return rows[i].Rel < rows[j].Rel })
	return rows, nil
}
func (r *recycle) sourceVerified(sid, virtual, phys string, j record) bool {
	if len(j.Receipt) == 0 {
		return verified(phys, j)
	}
	if sid == "" || !same(phys, j) {
		return false
	}
	nodes, e := r.receipt(sid, virtual, phys, j.Device)
	if e != nil || len(nodes) != len(j.Receipt) {
		return false
	}
	for i, want := range j.Receipt {
		got := nodes[i]
		if want.Inode == 0 {
			got.Inode = 0
		}
		if got != want {
			return false
		}
	}
	return true
}
func (r *recycle) purgeReceipt(sid string, j record, phys, virtual string) error {
	if sid == "" {
		return errors.New("将在此账号下次打开回收站时核验清理")
	}
	if !r.sourceVerified(sid, virtual, phys, j) {
		return errors.New("DSM 未核实全部暂存内容，已保留")
	}
	// Readdir requires more privilege than stat. Never use a SID to recursively
	// remove a directory whose child identities remain hidden from the worker.
	for _, n := range j.Receipt {
		d, i, e := binIdentity(filepath.Join(phys, n.Rel))
		if e != nil || n.Inode == 0 || i != n.Inode || d != j.Device {
			return errors.New("部分内容的文件身份无法验证，已保留")
		}
	}
	nodes := append([]receiptNode(nil), j.Receipt...)
	sort.Slice(nodes, func(i, k int) bool {
		return len(nodes[i].Rel) > len(nodes[k].Rel) || len(nodes[i].Rel) == len(nodes[k].Rel) && nodes[k].Rel == "."
	})
	for _, n := range nodes {
		p := filepath.Join(phys, n.Rel)
		d, i, e := binIdentity(p)
		if e != nil || i != n.Inode || d != j.Device {
			return errors.New("回收项发生变化，已停止清除")
		}
		if e = r.fs.removeOne(sid, path.Join(virtual, n.Rel)); e != nil {
			return e
		}
	}
	return r.forget(j)
}
