package main

import (
	"errors"
	"os"
	"path"
	"path/filepath"
)

// Park new items within the original parent under the owner's DSM session:
// a cross-directory move can reapply inherited ACLs even within the same share.
func (r *recycle) sourcePaths(j record) (string, string, error) {
	if !idPattern.MatchString(j.Item.ID) || !properSource(j.Item.Path) || !r.validReal(j.Real) || filepath.Clean(j.Real) != j.Real ||
		filepath.Base(j.Real) != path.Base(j.Item.Path) || underReal(j.Real, r.base) || underReal(r.base, j.Real) {
		return "", "", errors.New("原位置记录无效，已保留")
	}
	parent := filepath.Dir(j.Real)
	if p, e := filepath.EvalSymlinks(parent); e != nil || p != parent {
		return "", "", errors.New("原目录发生变化，已保留")
	}
	name := ".synohub-" + j.Item.ID
	return filepath.Join(parent, name), path.Join(path.Dir(j.Item.Path), name), nil
}
func missingFile(p string) bool { _, e := os.Lstat(p); return os.IsNotExist(e) }
func (r *recycle) sourceTrash(sid string, j record) (item, error) {
	p, virtual, e := r.sourcePaths(j)
	if e != nil {
		return item{}, e
	}
	if !missingFile(p) {
		return item{}, errors.New("暂存名称冲突，原项目已保留")
	}
	if e = r.write(j); e != nil {
		return item{}, e
	}
	err := r.fs.rename(sid, j.Item.Path, path.Base(virtual))
	if r.sourceVerified(sid, virtual, p, j) && missingFile(j.Real) {
		j.Item.Status = "stored"
		return j.Item, r.write(j)
	}
	if err != nil && missingFile(p) && r.sourceVerified(sid, j.Item.Path, j.Real, j) {
		_ = r.forget(j)
		return item{}, err
	}
	return j.Item, errors.New("DSM 未确认同一对象已改名，已保留记录待核对")
}
func (r *recycle) sourceRestore(sid string, j record) error {
	p, virtual, e := r.sourcePaths(j)
	if e != nil {
		return e
	}
	if !r.sourceVerified(sid, virtual, p, j) {
		return errors.New("暂存项目已变化，保留待核对")
	}
	if !missingFile(j.Real) {
		return fsError(414)
	}
	j.Item.Status = "restoring"
	if e = r.write(j); e != nil {
		return e
	}
	err := r.fs.rename(sid, virtual, j.Item.Name)
	if r.sourceVerified(sid, j.Item.Path, j.Real, j) && missingFile(p) {
		return r.forget(j)
	}
	if r.sourceVerified(sid, virtual, p, j) {
		j.Item.Status = "stored"
		if e = r.write(j); e != nil {
			return e
		}
	}
	if err != nil {
		return err
	}
	return errors.New("DSM 未确认原位还原，保留待核对")
}
func (r *recycle) sourceRecover(j record) error {
	return r.sourceRecoverAs("", j)
}
func (r *recycle) sourceRecoverAs(sid string, j record) error {
	p, virtual, e := r.sourcePaths(j)
	if e != nil {
		return nil
	} // a missing/unmounted share is not a failed daemon
	if r.sourceVerified(sid, virtual, p, j) && !same(j.Real, j) {
		j.Item.Status = "stored"
		return r.write(j)
	}
	if missingFile(p) && r.sourceVerified(sid, j.Item.Path, j.Real, j) {
		return r.forget(j)
	}
	return nil
}
