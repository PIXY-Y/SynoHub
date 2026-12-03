package main

import (
	"errors"
	"os"
	"path"
	"path/filepath"
	"strings"
)

// Use the active user's File Station view of the share. In particular /home
// resolves to /volumeN/homes/<account>, not to /volumeN/home. The package UID
// need not have filesystem search permission in that user's private directories.
func (r *recycle) dsmSourcePath(sid, virtual string) (fsObject, error) {
	if !properSource(virtual) {
		return fsObject{}, errors.New("请选择共享文件夹内的普通文件或目录")
	}
	f, err := r.dsmMappedPath(sid, virtual)
	if err != nil {
		return fsObject{}, err
	}
	real := f.Additional.RealPath
	if underReal(real, r.base) || underReal(r.base, real) {
		return fsObject{}, errors.New("回收站及其上级目录不能作为回收来源")
	}
	return f, nil
}

// Also accepts the share root, so restore can verify the original parent.
// DSM getinfo, unlike list, rejects special files and symbolic links on DSM 7.
// Walk each component under the same session rather than infer /volume1/... or
// use the package account's access as a substitute for the user's.
func (r *recycle) dsmMappedPath(sid, virtual string) (fsObject, error) {
	if sid == "" || len(virtual) < 2 || virtual[0] != '/' || path.Clean(virtual) != virtual || strings.ContainsAny(virtual, "\\\x00\r\n") {
		return fsObject{}, errors.New("DSM 文件路径无效")
	}
	var f fsObject
	var v, real string
	parts := strings.Split(virtual[1:], "/")
	for i, part := range parts {
		v += "/" + part
		var err error
		f, err = r.fs.stat(sid, v)
		if err != nil {
			return fsObject{}, err
		}
		if i == 0 {
			real = f.Additional.RealPath
		} else {
			real = filepath.Join(real, part)
		}
		if f.Code != 0 || f.Path != v || !filepath.IsAbs(real) || filepath.Clean(real) != real || !r.validReal(real) ||
			f.Additional.RealPath != real || ((i == 0 || i < len(parts)-1) && !f.IsDir) ||
			(f.Additional.Mount != "" && f.Additional.Mount != "none") {
			return fsObject{}, errors.New("DSM 返回的位置不是该本地共享中的普通文件或目录")
		}
		canonical, err := filepath.EvalSymlinks(real)
		if os.IsPermission(err) {
			continue // valid per-component DSM getinfo under the user's SID
		}
		if err != nil || canonical != real {
			return fsObject{}, errors.New("来源位置已变更或属于链接，原项目已保留")
		}
		st, err := os.Lstat(real)
		if os.IsPermission(err) {
			continue
		}
		if err != nil || !(st.IsDir() || st.Mode().IsRegular()) || st.IsDir() != f.IsDir {
			return fsObject{}, errors.New("来源不是 DSM 返回的普通文件或目录，原项目已保留")
		}
	}
	return f, nil
}
