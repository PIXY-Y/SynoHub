package main

import (
	"errors"
	"fmt"
	"os"
	"path"
	"path/filepath"
	"reflect"
	"sort"
)

type centralNode struct {
	ACL           string
	Mode          int
	Rel           string
	Dir           bool
	Size          int64
	Digest        string
	UID, GID      int
	Mtime         int64
	Device, Inode uint64
}

func (r *recycle) centralPaths(j record) (pocket, virtual, held string) {
	pocket = filepath.Join(r.base, j.Item.ID)
	virtual = path.Join(binDSM, j.Item.ID)
	held = path.Join(path.Dir(j.Item.Path), ".synohub-"+j.Item.ID)
	return
}
func (r *recycle) digestTree(sid, virtual, real string) ([]centralNode, error) {
	var nodes []centralNode
	seen := map[string]bool{}
	var visit func(string, string, int) error
	visit = func(v, rel string, depth int) error {
		if depth > 128 || len(nodes) >= 100000 || seen[rel] {
			return errors.New("DSM 目录太深、重复或项目过多")
		}
		seen[rel] = true
		f, e := r.fs.stat(sid, v)
		if e != nil {
			return e
		}
		phys := filepath.Join(real, rel)
		if f.Path != v || f.Additional.RealPath != phys || f.Code != 0 || f.Additional.Owner == nil || f.Additional.Time == nil || f.Additional.Mount != "" && f.Additional.Mount != "none" {
			return errors.New("DSM 未核实普通文件的位置和属性")
		}
		st, statErr := os.Lstat(phys)
		if f.Additional.Perm == nil {
			return errors.New("DSM 未返回完整权限")
		}
		acl := "posix"
		if f.Additional.Perm.IsACL {
			acl, e = r.fs.accessProof(sid, phys)
			if e != nil {
				return e
			}
		}
		n := centralNode{ACL: acl, Mode: f.Additional.Perm.Posix, Rel: rel, Dir: f.IsDir, UID: f.Additional.Owner.UID, GID: f.Additional.Owner.GID, Mtime: f.Additional.Time.Mtime}
		if statErr == nil {
			if st.IsDir() != f.IsDir || !st.IsDir() && !st.Mode().IsRegular() {
				return errors.New("目录含链接或特殊项目")
			}
			n.Device, n.Inode, e = binIdentity(phys)
			if e != nil {
				return e
			}
			if len(nodes) > 0 && nodes[0].Device != 0 && n.Device != nodes[0].Device {
				return errors.New("包含跨文件系统目录")
			}
		} else if !os.IsPermission(statErr) {
			return statErr
		}
		if !n.Dir {
			n.Size = f.Additional.Size
			n.Digest, e = r.fs.digest(sid, v, n.Size)
			if e != nil {
				return e
			}
		}
		nodes = append(nodes, n)
		if n.Dir {
			children, e := r.fs.children(sid, v)
			if e != nil {
				return e
			}
			// Where package can enumerate locally, reject system entries omitted by DSM.
			if entries, err := os.ReadDir(phys); err == nil {
				visible := map[string]bool{}
				for _, c := range children {
					visible[path.Base(c.Path)] = true
				}
				for _, entry := range entries {
					if !visible[entry.Name()] {
						return errors.New("包含未被 DSM 列出的项目，原内容已保留")
					}
				}
			}
			for _, c := range children {
				if path.Dir(c.Path) != v || path.Clean(c.Path) != c.Path || c.Path == v {
					return errors.New("DSM 子项目路径异常")
				}
				if e := visit(c.Path, path.Join(rel, path.Base(c.Path)), depth+1); e != nil {
					return e
				}
			}
		}
		return nil
	}
	if e := visit(virtual, ".", 0); e != nil {
		return nil, e
	}
	sort.Slice(nodes, func(i, k int) bool { return nodes[i].Rel < nodes[k].Rel })
	return nodes, nil
}
func sameData(a, b []centralNode) bool {
	if len(a) == 0 || len(a) != len(b) {
		return false
	}
	for i, n := range a {
		m := b[i]
		if n.Rel != m.Rel || n.Dir != m.Dir || n.Size != m.Size || n.Digest != m.Digest {
			return false
		}
	}
	return true
}
func (r *recycle) matchesData(sid, v, p string, expected []centralNode) bool {
	got, e := r.digestTree(sid, v, p)
	return e == nil && sameData(expected, got)
}
func (r *recycle) absent(sid, v string) bool {
	_, e := r.fs.stat(sid, v)
	return errors.Is(e, fsError(408))
}
func (r *recycle) centralState(j *record, status string) error {
	j.Item.Status = status
	return r.write(*j)
}

// Only delete named entries in this verified receipt. Never recursively delete
// a directory: DSM's listing intentionally omits symlinks and certain files.
func (r *recycle) unlinkTree(sid, virtual, real string, expected []centralNode, identity bool) error {
	got, e := r.digestTree(sid, virtual, real)
	if e != nil {
		return e
	}
	if !sameData(expected, got) || identity && !reflect.DeepEqual(expected, got) {
		return errors.New("项目已变化，保留原件和回收副本")
	}
	sort.Slice(got, func(i, k int) bool {
		if got[i].Rel == "." {
			return false
		}
		if got[k].Rel == "." {
			return true
		}
		return len(got[i].Rel) > len(got[k].Rel)
	})
	for _, n := range got {
		v, p := path.Join(virtual, n.Rel), filepath.Join(real, n.Rel)
		f, e := r.fs.stat(sid, v)
		if e != nil {
			return e
		}
		if f.Additional.RealPath != p || f.IsDir != n.Dir {
			return errors.New("删除前位置已变化")
		}
		if n.Inode != 0 {
			d, i, e := binIdentity(p)
			if e != nil || d != n.Device || i != n.Inode {
				return errors.New("删除前文件已被替换")
			}
		}
		if !n.Dir {
			h, e := r.fs.digest(sid, v, n.Size)
			if e != nil || h != n.Digest {
				return errors.New("删除前内容已变化")
			}
		}
		if e = r.fs.removeOne(sid, v); e != nil {
			return e
		}
	}
	if !r.absent(sid, virtual) {
		return errors.New("DSM 未确认原位置已清理")
	}
	return nil
}

func (r *recycle) trash(sid string, uid int, v string) (item, error) {
	f, e := r.dsmSourcePath(sid, v)
	if e != nil {
		return item{}, e
	}
	manifest, e := r.digestTree(sid, v, f.Additional.RealPath)
	if e != nil {
		return item{}, e
	}
	id, e := freshID()
	if e != nil {
		return item{}, e
	}
	j := record{Central: true, UID: uid, Real: f.Additional.RealPath, Manifest: manifest, Item: item{ID: id, Path: v, Name: path.Base(v), Dir: f.IsDir, Size: f.Additional.Size, Deleted: r.now().Unix(), Status: "copying"}}
	pocket, drop, held := r.centralPaths(j)
	target := path.Join(drop, j.Item.Name)
	phys := filepath.Join(pocket, j.Item.Name)
	if !r.absent(sid, held) {
		return item{}, errors.New("暂存名称已被占用")
	}
	if e = r.restoreTree(sid, j, "", held, filepath.Join(filepath.Dir(j.Real), path.Base(held))); e != nil {
		return item{}, e
	}
	if e = os.Mkdir(pocket, 0700); e != nil {
		return item{}, e
	}
	if e = grantPocket(pocket, uid); e != nil {
		_ = os.Remove(pocket)
		return item{}, e
	}
	if e = r.write(j); e != nil {
		_ = os.Remove(pocket)
		return item{}, e
	}
	if e = r.fs.copy(sid, v, drop); e != nil {
		if !inFlight(e) && os.Remove(pocket) == nil {
			_ = r.forget(j)
		}
		return j.Item, e
	}
	if !r.matchesData(sid, target, phys, manifest) {
		return j.Item, errors.New("中央副本内容核验失败，原项目未动")
	}
	j.Device, j.Inode, _ = binIdentity(phys)
	if j.Device != 0 {
		j.CentralTree, _ = treeIdentity(phys, j.Device)
	}
	if e = r.centralState(&j, "copied"); e != nil {
		return j.Item, e
	}
	if e = r.fs.rename(sid, v, path.Base(held)); e != nil {
		return j.Item, e
	}
	heldReal := filepath.Join(filepath.Dir(j.Real), path.Base(held))
	if e = r.unlinkTree(sid, held, heldReal, manifest, true); e != nil {
		if r.absent(sid, v) {
			_ = r.fs.rename(sid, held, j.Item.Name)
		}
		return j.Item, fmt.Errorf("中央副本已保留，原位置的剩余项目未清除：%w", e)
	}
	e = r.centralState(&j, "stored")
	return j.Item, e
}
func (r *recycle) centralRecover(sid string, j record) error {
	pocket, drop, held := r.centralPaths(j)
	v := path.Join(drop, j.Item.Name)
	phys := filepath.Join(pocket, j.Item.Name)
	// Reconcile with the owner's session. Never issue a source deletion on restart.
	if j.Item.Status == "copying" && r.absent(sid, held) {
		// CopyMove can outlive a failed HTTP exchange. Never delete or promote partial bytes.
		src, e := r.digestTree(sid, j.Item.Path, j.Real)
		if e == nil && reflect.DeepEqual(src, j.Manifest) && r.matchesData(sid, v, phys, j.Manifest) {
			return r.centralPurge(sid, j)
		}
	}
	if j.Item.Status == "copied" {
		if !r.absent(sid, held) && r.absent(sid, j.Item.Path) {
			if err := r.fs.rename(sid, held, j.Item.Name); err != nil {
				return nil
			}
		}
		if !r.absent(sid, held) || !r.matchesData(sid, v, phys, j.Manifest) {
			return nil
		}
		// A denied rename or a restored, completely unchanged source means the request did not take effect.
		original, err := r.digestTree(sid, j.Item.Path, j.Real)
		if err == nil && reflect.DeepEqual(original, j.Manifest) {
			return r.centralPurge(sid, j)
		}
		if err == nil || r.absent(sid, j.Item.Path) {
			return r.centralState(&j, "stored")
		}
	}
	if j.Item.Status == "restore_copy" && r.absent(sid, j.Item.Path) && r.matchesData(sid, v, phys, j.Manifest) {
		_ = r.finishRestore(sid, j, v, held, filepath.Join(filepath.Dir(j.Real), path.Base(held)))
		return nil
	}
	if j.Item.Status == "restore_ready" {
		stageReal := filepath.Join(filepath.Dir(j.Real), path.Base(held))
		if r.absent(sid, j.Item.Path) {
			got, e := r.digestTree(sid, held, stageReal)
			if e != nil || !sameAccess(j.Manifest, got) || !sameData(j.Manifest, got) {
				return nil
			}
			if e = r.fs.rename(sid, held, j.Item.Name); e != nil {
				return nil
			}
		}
		got, e := r.digestTree(sid, j.Item.Path, j.Real)
		if e == nil && r.absent(sid, held) && sameAccess(j.Manifest, got) && sameData(j.Manifest, got) {
			return r.centralPurge(sid, j)
		}
	}
	return nil
}
func (r *recycle) centralPurge(sid string, j record) error {
	pocket, drop, _ := r.centralPaths(j)
	v := path.Join(drop, j.Item.Name)
	phys := filepath.Join(pocket, j.Item.Name)
	if sid != "" {
		if e := r.unlinkTree(sid, v, phys, j.Manifest, false); e != nil {
			return e
		}
	} else {
		if !same(phys, j) || j.CentralTree == "" {
			return errors.New("下次打开回收站时核验清理")
		}
		var entries []treeNode
		tree, e := inspectTree(phys, j.Device, &entries)
		if e != nil || tree != j.CentralTree {
			return errors.New("中央副本身份变化，保留")
		}
		for i := len(entries) - 1; i >= 0; i-- {
			n := entries[i]
			d, ino, e := binIdentity(n.p)
			if e != nil || d != n.dev || ino != n.ino {
				return errors.New("中央副本变化，保留")
			}
			if e = os.Remove(n.p); e != nil {
				return e
			}
		}
	}
	_ = os.Remove(pocket)
	return r.forget(j)
}
