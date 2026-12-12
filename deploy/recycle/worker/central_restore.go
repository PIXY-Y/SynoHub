package main

import (
	"errors"
	"path"
	"path/filepath"
	"sort"
)

func sameAccess(a, b []centralNode) bool {
	if len(a) == 0 || len(a) != len(b) {
		return false
	}
	for i, n := range a {
		m := b[i]
		if n.Rel != m.Rel || n.Dir != m.Dir || n.UID != m.UID || n.GID != m.GID || n.ACL == "" || n.ACL != m.ACL || n.ACL == "posix" && n.Mode != m.Mode {
			return false
		}
	}
	return true
}

func sameStructure(a, b []centralNode) bool {
	if len(a) == 0 || len(a) != len(b) {
		return false
	}
	for i, n := range a {
		m := b[i]
		if n.Rel != m.Rel || n.Dir != m.Dir {
			return false
		}
	}
	return true
}

// Test the actual DSM creation policy with zero-byte entries before restoring
// private bytes. The final publish is a same-parent rename, not another copy
// that would silently change the ACL again.
func (r *recycle) restoreTree(sid string, j record, central, stage, stageReal string) error {
	if !r.absent(sid, stage) {
		return errors.New("还原暂存名称已存在，中央副本已保留")
	}
	plan := append([]centralNode(nil), j.Manifest...)
	sort.Slice(plan, func(i, k int) bool {
		if plan[i].Rel == "." {
			return true
		}
		if plan[k].Rel == "." {
			return false
		}
		return len(plan[i].Rel) < len(plan[k].Rel)
	})
	var created []string
	rollback := func() {
		// Never recurse, and only remove verified zero-byte entries created by this call.
		for i := len(created) - 1; i >= 0; i-- {
			v := created[i]
			f, e := r.fs.stat(sid, v)
			if e != nil || !f.IsDir && f.Additional.Size != 0 {
				continue
			}
			_ = r.fs.removeOne(sid, v)
		}
	}
	for _, n := range plan {
		v := path.Join(stage, n.Rel)
		var e error
		if n.Dir {
			e = r.fs.mkdir(sid, v)
		} else {
			e = r.fs.put(sid, v, "", 0, n.Mtime, false)
		}
		if e != nil {
			rollback()
			return e
		}
		created = append(created, v)
	}
	probe, e := r.digestTree(sid, stage, stageReal)
	if e != nil || !sameStructure(j.Manifest, probe) {
		rollback()
		return errors.New("原目录无法创建还原暂存项；未写入内容，保留现有文件")
	}
	if central == "" {
		rollback()
		if !r.absent(sid, stage) {
			return errors.New("DSM 未确认已移除权限试样，原项目已保留")
		}
		return nil
	}
	j.Stage = probe
	if e = r.centralState(&j, "restore_copy"); e != nil {
		rollback()
		return e
	}
	return r.finishRestore(sid, j, central, stage, stageReal)
}
func (r *recycle) finishRestore(sid string, j record, central, stage, stageReal string) error {
	current, e := r.digestTree(sid, stage, stageReal)
	if e != nil || !sameStructure(j.Manifest, current) || len(j.Stage) != len(current) {
		return errors.New("还原暂存项目已变化，中央副本已保留")
	}
	for i, n := range j.Manifest {
		c := current[i]
		if n.Dir || n.Digest == c.Digest && n.Size == c.Size {
			continue
		}
		// Resume only our initially empty placeholder. Never overwrite any new or partially changed content.
		if c.Size != 0 || j.Stage[i].Inode != 0 && (j.Stage[i].Inode != c.Inode || j.Stage[i].Device != c.Device) {
			return errors.New("还原暂存文件被修改，中央副本已保留")
		}
		if e = r.fs.put(sid, path.Join(stage, n.Rel), path.Join(central, n.Rel), n.Size, n.Mtime, true); e != nil {
			return e
		}
	}
	got, e := r.digestTree(sid, stage, stageReal)
	if e != nil || !sameStructure(j.Manifest, got) || !sameData(j.Manifest, got) {
		return errors.New("还原暂存内容或权限不符，中央副本已保留")
	}
	if !r.absent(sid, j.Item.Path) {
		return fsError(414)
	}
	if e = r.centralState(&j, "restore_ready"); e != nil {
		return e
	}
	if e = r.fs.rename(sid, stage, j.Item.Name); e != nil {
		return e
	}
	got, e = r.digestTree(sid, j.Item.Path, j.Real)
	if e != nil || !sameStructure(j.Manifest, got) || !sameData(j.Manifest, got) {
		return errors.New("原位还原尚未确认，中央副本已保留")
	}
	return r.centralPurge(sid, j)
}
func (r *recycle) restoreFromCentral(sid string, j record) error {
	parent := path.Dir(j.Item.Path)
	f, e := r.dsmMappedPath(sid, parent)
	if e != nil {
		return e
	}
	if !f.IsDir || f.Additional.RealPath != filepath.Dir(j.Real) {
		return errors.New("原始共享目录已变化")
	}
	if !r.absent(sid, j.Item.Path) {
		return fsError(414)
	}
	pocket, drop, stage := r.centralPaths(j)
	v := path.Join(drop, j.Item.Name)
	if !r.matchesData(sid, v, filepath.Join(pocket, j.Item.Name), j.Manifest) {
		return errors.New("中央回收副本已变化，已保留")
	}
	return r.restoreTree(sid, j, v, stage, filepath.Join(filepath.Dir(j.Real), path.Base(stage)))
}
