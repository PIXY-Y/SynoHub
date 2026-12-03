package main

import (
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
)

// The installer grants its dedicated share. An additional /NAS/<share> mount
// is usable only if the package also owns a DSM data-share link to THAT share.
// Never turn an arbitrary /volume* path from the database into a browsable share.
func grantedShareRoots(links string) map[string]string {
	grants := map[string]string{}
	items, _ := os.ReadDir(links)
	for _, entry := range items {
		n := entry.Name()
		if n == "SynoHubDrive" || n == "SynoHub" || !validName(n) || strings.EqualFold(n, "homes") || strings.EqualFold(n, "home") || strings.HasPrefix(n, "@") || strings.HasPrefix(n, ".") {
			continue
		}
		if entry.Type()&os.ModeSymlink == 0 {
			continue
		}
		root, e := filepath.EvalSymlinks(filepath.Join(links, n))
		if e != nil || filepath.Base(root) != n {
			continue
		}
		// Physical root must be a direct child of a DSM storage volume, not a volume itself.
		vol := filepath.Base(filepath.Dir(root))
		num, e := strconv.Atoi(strings.TrimPrefix(vol, "volume"))
		if e != nil || num < 1 || vol != fmt.Sprintf("volume%d", num) || filepath.Dir(filepath.Dir(root)) != "/" {
			continue
		}
		if checkShareRW(root) == nil {
			grants["/NAS/"+n] = root
		}
	}
	return grants
}
func checkShareRW(root string) error {
	f, e := os.CreateTemp(root, ".synohub-rw-")
	if e != nil {
		return fail("共享文件夹缺少套件写权限")
	}
	defer os.Remove(f.Name())
	// A successful create does not guarantee read-back on an ACL-controlled share.
	content := make([]byte, 32)
	if _, e = rand.Read(content); e == nil {
		_, e = f.Write(content)
	}
	closeErr := f.Close()
	if e != nil {
		return e
	}
	if closeErr != nil {
		return closeErr
	}
	got, e := os.ReadFile(f.Name())
	if e != nil || string(got) != string(content) {
		return fail("共享目录读回校验失败")
	}
	return nil
}

type scopeView struct {
	rows      []storage
	local     map[string]string
	uidPrefix string
}

func (s *control) view(uid int) (scopeView, error) {
	rows, e := s.storages()
	v := scopeView{rows: rows, local: map[string]string{}, uidPrefix: fmt.Sprintf("/SynoHub/%d/", uid)}
	if e != nil {
		return v, e
	}
	for _, r := range rows {
		if r.Driver != "Local" || r.Status != "work" {
			continue
		}
		grant := s.shares[r.Mount]
		if r.Mount == "/NAS" {
			grant = s.local
		}
		if grant == "" {
			continue
		}
		var add struct {
			Root string `json:"root_folder_path"`
		}
		if json.Unmarshal([]byte(r.Addition), &add) != nil {
			continue
		}
		resolved, e := filepath.EvalSymlinks(add.Root)
		if e == nil && resolved == grant {
			v.local[r.Mount] = grant
		}
	}
	return v, nil
}
func under(p, root string) bool { return p == root || strings.HasPrefix(p, root+"/") }
func (v scopeView) mount(p string) (storage, bool) {
	var winner storage
	if !clean(p) {
		return winner, false
	}
	for _, r := range v.rows {
		if under(p, r.Mount) && len(r.Mount) > len(winner.Mount) {
			winner = r
		}
	}
	if winner.Mount == "" || winner.Status != "work" {
		return winner, false
	}
	if nasPath(p) {
		_, ok := v.local[winner.Mount]
		return winner, ok
	}
	return winner, fields[winner.Driver] != nil && strings.HasPrefix(winner.Mount, v.uidPrefix) && validName(strings.TrimPrefix(winner.Mount, v.uidPrefix))
}
func (v scopeView) roots() []obj {
	roots := make([]string, 0, len(v.local))
	for p := range v.local {
		roots = append(roots, p)
	}
	sort.Strings(roots)
	out := make([]obj, 0, len(roots))
	for _, p := range roots {
		name := path.Base(p)
		if p == "/NAS" {
			name = driveLocalLabel(v.local[p])
		}
		out = append(out, obj{"path": p, "name": name})
	}
	return out
}

// Never ask the Local driver (which follows symlinks) to traverse an alias
// outside its actual share. For recursive uploads reject symlinks in the tree
// rather than following them; do not enumerate or transfer file contents here.
func (v scopeView) check(p string, tree, allowMissing bool) error {
	m, ok := v.mount(p)
	if !ok {
		return fail("该目录未挂载或不属于当前账号")
	}
	if tree {
		// A folder containing another storage must be copied one mounted root at a time.
		for _, nested := range v.rows {
			if nested.Mount != p && under(nested.Mount, p) {
				return fail("目录内包含另一项挂载，请分别选择各挂载中的文件")
			}
		}
	}
	root := v.local[m.Mount]
	if root == "" {
		return nil
	}
	sub := strings.TrimPrefix(strings.TrimPrefix(p, m.Mount), "/")
	current := root
	for _, seg := range strings.Split(sub, "/") {
		if seg == "" {
			continue
		}
		current = filepath.Join(current, seg)
		stat, e := os.Lstat(current)
		if allowMissing && errors.Is(e, os.ErrNotExist) && current == filepath.Join(root, sub) {
			return nil
		}
		if e != nil {
			return fail("共享目录不存在或套件没有访问权限")
		}
		if stat.Mode()&os.ModeSymlink != 0 {
			return fail("请直接选择共享目录内的真实文件，不通过符号链接")
		}
	}
	if tree {
		return filepath.WalkDir(current, func(_ string, entry fs.DirEntry, e error) error {
			if e != nil {
				return fail("套件无法读取所选目录")
			}
			if entry.Type()&os.ModeSymlink != 0 {
				return fail("所选目录中包含符号链接，请选择真实文件或目录")
			}
			return nil
		})
	}
	return nil
}
func copyNames(q request) ([]string, error) {
	ns := q.Names
	if ns == nil {
		ns = []string{q.Name}
	} else if q.Name != "" {
		return nil, fail("传输选择不明确")
	}
	if len(ns) == 0 {
		return nil, fail("请至少选择一项")
	}
	seen := map[string]bool{}
	for _, n := range ns {
		if !validName(n) || seen[n] {
			return nil, fail("文件名无效或重复")
		}
		seen[n] = true
	}
	return ns, nil
}

// Each DSM account submits copies as its own internal, non-admin OpenList user.
// Recursive child tasks inherit Creator in upstream v4.2.10, but have no parent
// ID in /task/copy. A principal lets us track/cancel them without parsing names.
type principal struct {
	Username string `json:"username"`
	Password string `json:"password"`
}

func (s *control) principalFile(uid int) string {
	return filepath.Join(s.root, ".worker-"+strconv.Itoa(uid)+".json")
}
func (s *control) readPrincipal(uid int) (principal, error) {
	var p principal
	b, e := os.ReadFile(s.principalFile(uid))
	if e != nil {
		return p, e
	}
	e = json.Unmarshal(b, &p)
	if e != nil || !strings.HasPrefix(p.Username, "synohub-copy-") || p.Password == "" {
		return p, fail("内部传输身份记录无效")
	}
	return p, nil
}
func (s *control) worker(uid int) (principal, error) {
	s.writes.Lock()
	defer s.writes.Unlock()
	p, e := s.readPrincipal(uid)
	if !errors.Is(e, os.ErrNotExist) {
		return p, e
	}
	b := make([]byte, 48)
	if _, e = rand.Read(b); e != nil {
		return p, e
	}
	p = principal{Username: "synohub-copy-" + hex.EncodeToString(b[:16]), Password: hex.EncodeToString(b[16:])}
	e = s.call("admin/user/create", obj{"username": p.Username, "password": p.Password, "role": 0, "base_path": "/", "permission": (1 << 3) | (1 << 6)}, nil)
	if e != nil {
		return p, e
	}
	record, _ := json.Marshal(p)
	tmp, e := os.CreateTemp(s.root, ".worker-init-")
	if e != nil {
		return p, e
	}
	defer os.Remove(tmp.Name())
	if _, e = tmp.Write(record); e != nil {
		tmp.Close()
		return p, e
	}
	if e = tmp.Close(); e != nil {
		return p, e
	}
	return p, os.Rename(tmp.Name(), s.principalFile(uid))
}
func (s *control) loginWorker(p principal) (string, error) {
	var r struct{ Token string }
	e := s.callAs("", "auth/login", obj{"username": p.Username, "password": p.Password}, &r)
	if e != nil || r.Token == "" {
		return "", fail("NAS 传输身份认证失败")
	}
	return r.Token, nil
}
func (s *control) copyItems(uid int, q request) (any, error) {
	names, e := copyNames(q)
	if e != nil {
		return nil, e
	}
	if nasPath(q.Dir) == nasPath(q.Destination) {
		return nil, fail("请选择网盘与 NAS 中的两个目录")
	}
	v, e := s.view(uid)
	if e != nil {
		return nil, e
	}
	if e = v.check(q.Dir, false, false); e != nil {
		return nil, e
	}
	if e = v.check(q.Destination, false, false); e != nil {
		return nil, e
	}
	for _, n := range names {
		if e = v.check(path.Join(q.Dir, n), true, false); e != nil {
			return nil, e
		}
		if e = v.check(path.Join(q.Destination, n), false, true); e != nil {
			return nil, e
		}
	}
	p, e := s.worker(uid)
	if e != nil {
		return nil, e
	}
	token, e := s.loginWorker(p)
	if e != nil {
		return nil, e
	}
	var r struct{ Tasks []struct{ ID string } }
	e = s.callAs(token, "fs/copy", obj{"src_dir": q.Dir, "dst_dir": q.Destination, "names": names, "overwrite": false}, &r)
	return len(r.Tasks), e
}
func (s *control) ownedTasks(uid int, q request) (any, error) {
	legacy := func(id string) bool {
		if !validName(id) || strings.HasPrefix(id, ".") {
			return false
		}
		b, e := os.ReadFile(filepath.Join(s.root, id))
		return e == nil && string(b) == strconv.Itoa(uid)
	}
	p, e := s.readPrincipal(uid)
	if e != nil && !errors.Is(e, os.ErrNotExist) {
		return nil, e
	}
	if q.Action != "tasks" {
		if !validName(q.Task) {
			return nil, fail("任务编号无效")
		}
		target := "task/copy/" + q.Action + "?tid=" + url.QueryEscape(q.Task)
		if legacy(q.Task) {
			return true, s.call(target, obj{}, nil)
		}
		if p.Username == "" {
			return nil, fail("任务不存在")
		}
		token, e := s.loginWorker(p)
		if e != nil {
			return nil, e
		}
		// Upstream checks creator ID, not merely a guessable client-supplied task ID.
		return true, s.callAs(token, target, obj{}, nil)
	}
	out := []obj{}
	seen := map[string]int{}
	for _, k := range []string{"undone", "done"} {
		var rows []obj
		if e := s.call("task/copy/"+k, nil, &rows); e != nil {
			return nil, e
		}
		for _, v := range rows {
			id, _ := v["id"].(string)
			creator, _ := v["creator"].(string)
			if (p.Username == "" || creator != p.Username) && !legacy(id) {
				continue
			}
			state, _ := v["state"].(float64)
			status, _ := v["status"].(string)
			row := obj{"id": id, "name": v["name"], "state": v["state"], "progress": v["progress"], "total_bytes": v["total_bytes"], "expanded": state == 2 && status == "src object is dir, added all copy tasks of objs"}
			if i, ok := seen[id]; ok {
				out[i] = row
			} else {
				seen[id] = len(out)
				out = append(out, row)
			}
		}
	}
	return out, nil
}
