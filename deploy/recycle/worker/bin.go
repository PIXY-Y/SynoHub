package main

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"
	"unsafe"
)

const binDSM = "/SynoHub/回收站"

var idPattern = regexp.MustCompile("^[0-9a-f]{32}$")
var localVolume = regexp.MustCompile("^/volume[1-9][0-9]*/[^/]+(/|$)")

func freshID() (string, error) {
	var b [16]byte
	_, e := rand.Read(b[:])
	return hex.EncodeToString(b[:]), e
}
func properSource(p string) bool {
	if !strings.HasPrefix(p, "/") || path.Clean(p) != p || path.Dir(p) == "/" || strings.ContainsAny(p, "\\\r\n\x00") || p == binDSM || strings.HasPrefix(p, binDSM+"/") {
		return false
	}
	for _, n := range strings.Split(p[1:], "/") {
		if strings.HasPrefix(n, "@") || strings.HasPrefix(n, "#") || n == ".snapshot" || n == ".vault" || strings.HasPrefix(n, ".synohub-") {
			return false
		}
	}
	return true
}

type item struct {
	ID      string `json:"id"`
	Path    string `json:"path"`
	Name    string `json:"name"`
	Dir     bool   `json:"is_dir"`
	Size    int64  `json:"size"`
	Deleted int64  `json:"deleted_at"`
	Status  string `json:"status"`
}
type record struct {
	Item          item
	UID           int
	Device, Inode uint64
	Real          string
	Tree          string
	Central       bool          `json:",omitempty"`
	Manifest      []centralNode `json:",omitempty"`
	Stage         []centralNode `json:",omitempty"`
	CentralTree   string        `json:",omitempty"`
	SourceSide    bool          `json:",omitempty"`
	Receipt       []receiptNode `json:",omitempty"`
}
type recycle struct {
	mu                 sync.Mutex
	fs                 fileStation
	base, vault, state string
	now                func() time.Time
	validReal          func(string) bool
}

func openRecycle(share, private string, fs fileStation) (*recycle, error) {
	r := &recycle{base: filepath.Join(share, "回收站"), state: filepath.Join(private, "recycle-data"), fs: fs, now: time.Now, validReal: localVolume.MatchString}
	r.vault = filepath.Join(r.base, ".vault")
	for _, d := range []struct {
		p string
		m os.FileMode
	}{{r.base, 0711}, {r.vault, 0700}, {r.state, 0700}} {
		if e := ensureHoldingDir(d.p, d.m, private, isLinuxDirectory); e != nil {
			return nil, fmt.Errorf("%s: %w", filepath.Base(d.p), e)
		}
	}
	return r, nil
}

// The receiving pocket grants access to exactly the DSM UID and the package owner.
// Without a supported ACL we do not fall back to world-writable permissions.
func grantPocket(p string, uid int) error {
	if uid == os.Geteuid() {
		return nil
	}
	// Linux POSIX ACL xattr: owner, named user, owner group, mask, others.
	b := make([]byte, 4+8*5)
	binary.LittleEndian.PutUint32(b, 2)
	for i, v := range []struct {
		tag, perm uint16
		id        uint32
	}{{1, 7, ^uint32(0)}, {2, 7, uint32(uid)}, {4, 0, ^uint32(0)}, {16, 7, ^uint32(0)}, {32, 0, ^uint32(0)}} {
		off := 4 + i*8
		binary.LittleEndian.PutUint16(b[off:], v.tag)
		binary.LittleEndian.PutUint16(b[off+2:], v.perm)
		binary.LittleEndian.PutUint32(b[off+4:], v.id)
	}
	if e := syscall.Setxattr(p, "system.posix_acl_access", b, 0); e != nil {
		if errors.Is(e, syscall.EOPNOTSUPP) {
			if _, why := os.Stat(aclTool); why == nil {
				return grantDsmPocket(p, uid)
			}
		}
		return fmt.Errorf("文件系统不支持隔离该账号的回收目录：%w", e)
	}
	return nil
}
func binIdentity(p string) (uint64, uint64, error) {
	st, e := os.Lstat(p)
	if e != nil {
		return 0, 0, e
	}
	if !st.Mode().IsRegular() && !st.IsDir() {
		return 0, 0, errors.New("不是普通文件或目录")
	}
	info := st.Sys().(*syscall.Stat_t)
	return uint64(info.Dev), uint64(info.Ino), nil
}
func same(p string, r record) bool {
	d, i, e := binIdentity(p)
	return e == nil && d == r.Device && i == r.Inode
}

// Save a compact identity of every entry of the tree before taking custody.
// Never clean blindly if a still-open folder descriptor, mount, symlink or
// another process introduced new contents after the original operation.
type treeNode struct {
	p        string
	dev, ino uint64
}

func treeIdentity(root string, dev uint64) (string, error) { return inspectTree(root, dev, nil) }
func inspectTree(root string, dev uint64, nodes *[]treeNode) (string, error) {
	h := sha256.New()
	mountInfo, err := os.ReadFile("/proc/self/mountinfo")
	if err != nil {
		return "", err
	}
	unescape := strings.NewReplacer("\\040", " ", "\\011", "\t", "\\012", "\n", "\\134", "\\")
	for _, line := range strings.Split(string(mountInfo), "\n") {
		fields := strings.Fields(line)
		if len(fields) > 4 && underReal(unescape.Replace(fields[4]), root) {
			return "", errors.New("目录中有独立挂载点，已保留")
		}
	}
	e := filepath.WalkDir(root, func(p string, d os.DirEntry, e error) error {
		if e != nil {
			return e
		}
		i, e := d.Info()
		if e != nil {
			return e
		}
		if !i.IsDir() && !i.Mode().IsRegular() {
			return errors.New("回收项包含链接或特殊文件，已保留")
		}
		st := i.Sys().(*syscall.Stat_t)
		if uint64(st.Dev) != dev {
			return errors.New("目录包含跨文件系统数据，已保留")
		}
		if nodes != nil {
			*nodes = append(*nodes, treeNode{p, uint64(st.Dev), st.Ino})
		}
		sub, e := filepath.Rel(root, p)
		if e != nil {
			return e
		}
		fmt.Fprintf(h, "%d:%s:%d:%d:%d:%d:%d:%d:%d;", len(sub), sub, st.Ino, st.Uid, st.Gid, i.Mode(), i.Size(), st.Mtim.Sec, st.Mtim.Nsec)
		n, xerr := syscall.Listxattr(p, nil)
		if xerr != nil && !errors.Is(xerr, syscall.ENOTSUP) {
			return xerr
		}
		if n > 0 {
			names := make([]byte, n)
			n, xerr = syscall.Listxattr(p, names)
			if xerr != nil {
				return xerr
			}
			keys := strings.Split(string(names[:n]), "\x00")
			sort.Strings(keys)
			for _, k := range keys {
				if !strings.Contains(strings.ToLower(k), "acl") {
					continue
				}
				sz, e := syscall.Getxattr(p, k, nil)
				if e != nil {
					return e
				}
				val := make([]byte, sz)
				if _, e = syscall.Getxattr(p, k, val); e != nil {
					return e
				}
				fmt.Fprintf(h, "%d:%s:%d:", len(k), k, len(val))
				h.Write(val)
			}
		}
		return nil
	})
	if e != nil {
		return "", e
	}
	return hex.EncodeToString(h.Sum(nil)), nil
}
func verified(p string, j record) bool {
	if !same(p, j) || j.Tree == "" {
		return false
	}
	v, e := treeIdentity(p, j.Device)
	return e == nil && v == j.Tree
}
func renameNew(from, to string) error {
	// Linux x86_64 renameat2(RENAME_NOREPLACE) leaves both objects intact on conflict or EXDEV.
	f, e := syscall.BytePtrFromString(from)
	if e != nil {
		return e
	}
	t, e := syscall.BytePtrFromString(to)
	if e != nil {
		return e
	}
	const atFdcwd = ^uintptr(99)
	_, _, errno := syscall.Syscall6(316, atFdcwd, uintptr(unsafe.Pointer(f)), atFdcwd, uintptr(unsafe.Pointer(t)), 1, 0)
	if errno != 0 {
		return errno
	}
	return nil
}
func atomicFile(p string, data any) error {
	b, e := json.Marshal(data)
	if e != nil {
		return e
	}
	t, e := os.CreateTemp(filepath.Dir(p), ".write-")
	if e != nil {
		return e
	}
	defer os.Remove(t.Name())
	_, e = t.Write(b)
	if e == nil {
		e = t.Sync()
	}
	cerr := t.Close()
	if e != nil {
		return e
	}
	if cerr != nil {
		return cerr
	}
	return os.Rename(t.Name(), p)
}
func (r *recycle) write(j record) error {
	return atomicFile(filepath.Join(r.state, j.Item.ID+".json"), j)
}
func (r *recycle) read(id string) (record, error) {
	var j record
	if !idPattern.MatchString(id) {
		return j, errors.New("回收项编号无效")
	}
	b, e := os.ReadFile(filepath.Join(r.state, id+".json"))
	if e != nil {
		return j, errors.New("回收项不存在")
	}
	if json.Unmarshal(b, &j) != nil || j.Item.ID != id || j.UID <= 0 || j.Item.Name != path.Base(j.Item.Path) || !properSource(j.Item.Path) {
		return record{}, errors.New("回收项记录无效")
	}
	return j, nil
}
func (r *recycle) paths(j record) (string, string, string) {
	n := ".synohub-" + j.Item.ID
	return filepath.Join(r.base, n), path.Join(binDSM, n), filepath.Join(r.vault, j.Item.ID)
}
func (r *recycle) pocket(j record) error {
	p, _, _ := r.paths(j)
	if e := os.Mkdir(p, 0700); e != nil {
		return e
	}
	if e := grantPocket(p, j.UID); e != nil {
		_ = os.Remove(p)
		return e
	}
	return nil
}
func (r *recycle) forget(j record) error { return os.Remove(filepath.Join(r.state, j.Item.ID+".json")) }
func underReal(p, base string) bool {
	return p == base || strings.HasPrefix(p, base+string(os.PathSeparator))
}
func (r *recycle) restore(sid string, j record) error {
	if j.Item.Status != "stored" {
		return errors.New("该项目尚待核对")
	}
	if j.Central {
		return r.restoreFromCentral(sid, j)
	}
	parent := path.Dir(j.Item.Path)
	f, e := r.fs.stat(sid, parent)
	if e != nil {
		return e
	}
	real, e := filepath.EvalSymlinks(f.Additional.RealPath)
	if e != nil || !f.IsDir || real != filepath.Dir(j.Real) {
		return errors.New("原目录不存在或指向其他位置")
	}
	if _, e = r.fs.stat(sid, j.Item.Path); e == nil {
		return fsError(414)
	} else if !errors.Is(e, fsError(408)) {
		return e
	}
	if j.SourceSide {
		return r.sourceRestore(sid, j)
	}
	pocket, drop, vault := r.paths(j)
	if !verified(vault, j) {
		return errors.New("回收项身份已变化，已保留")
	}
	if e = r.pocket(j); e != nil {
		return e
	}
	staged := filepath.Join(pocket, j.Item.Name)
	j.Item.Status = "restoring"
	if e = r.write(j); e != nil {
		_ = os.Remove(pocket)
		return e
	}
	if e = renameNew(vault, staged); e != nil {
		_ = os.Remove(pocket)
		j.Item.Status = "stored"
		_ = r.write(j)
		return e
	}
	moveErr := r.fs.move(sid, path.Join(drop, j.Item.Name), parent)
	if verified(j.Real, j) {
		_ = os.Remove(pocket)
		return r.forget(j)
	}
	if !inFlight(moveErr) && same(staged, j) && renameNew(staged, vault) == nil {
		_ = os.Remove(pocket)
		j.Item.Status = "stored"
		_ = r.write(j)
	}
	if moveErr != nil {
		return moveErr
	}
	return errors.New("DSM 未确认原位还原；保留记录供核对")
}
func (r *recycle) purge(j record) error {
	return r.purgeFor("", j)
}
func (r *recycle) purgeFor(sid string, j record) error {
	if j.Item.Status != "stored" {
		return errors.New("回收项状态待核对，未清除")
	}
	if j.Central {
		return r.centralPurge(sid, j)
	}
	_, _, vault := r.paths(j)
	dsmPath := ""
	if j.SourceSide {
		var err error
		vault, dsmPath, err = r.sourcePaths(j)
		if err != nil {
			return err
		}
		if len(j.Receipt) > 0 {
			return r.purgeReceipt(sid, j, vault, dsmPath)
		}
	}
	var entries []treeNode
	snapshot, e := inspectTree(vault, j.Device, &entries)
	if e != nil || j.Tree == "" || snapshot != j.Tree || !same(vault, j) {
		return errors.New("回收项已变化，未清除")
	}
	if j.SourceSide && sid == "" {
		// Avoid a partial offline purge when the protected parent needs the owner's DSM session.
		for _, n := range entries {
			if syscall.Access(filepath.Dir(n.p), 3) != nil {
				return errors.New("将在此账号下次打开回收站时清理")
			}
		}
	}
	// Unlink the exact recorded children in reverse order, never recurse into a new child.
	for i := len(entries) - 1; i >= 0; i-- {
		n := entries[i]
		d, ino, e := binIdentity(n.p)
		if e != nil || d != n.dev || ino != n.ino {
			return errors.New("回收项内容已变化，已停止清除")
		}
		if j.SourceSide && sid != "" {
			sub, _ := filepath.Rel(vault, n.p)
			virtual := path.Join(dsmPath, sub)
			f, err := r.fs.stat(sid, virtual)
			if err != nil || f.Additional.RealPath != n.p {
				return errors.New("DSM 未确认原暂存位置，已停止清除")
			}
			e = r.fs.removeOne(sid, virtual)
		} else {
			e = os.Remove(n.p)
		}
		if e != nil {
			return errors.New("有新内容或权限不足，已停止清除")
		}
	}
	return r.forget(j)
}
func (r *recycle) records() ([]record, error) {
	names, e := os.ReadDir(r.state)
	if e != nil {
		return nil, e
	}
	var all []record
	for _, n := range names {
		if n.Type().IsRegular() && strings.HasSuffix(n.Name(), ".json") {
			id := strings.TrimSuffix(n.Name(), ".json")
			if !idPattern.MatchString(id) {
				continue
			}
			j, e := r.read(id)
			if e != nil {
				return nil, e
			}
			all = append(all, j)
		}
	}
	return all, nil
}
func (r *recycle) recover() error {
	all, e := r.records()
	if e != nil {
		return e
	}
	for _, j := range all {
		if j.Item.Status == "stored" {
			continue
		}
		if j.Central {
			continue
		}
		if j.SourceSide {
			if e = r.sourceRecover(j); e != nil {
				return e
			}
			continue
		}
		p, _, v := r.paths(j)
		staged := filepath.Join(p, j.Item.Name)
		if same(v, j) || same(staged, j) && renameNew(staged, v) == nil {
			_ = os.Remove(p)
			j.Item.Status = "stored"
			if e = r.write(j); e != nil {
				return e
			}
		} else if j.Item.Status == "restoring" && same(j.Real, j) {
			_ = os.Remove(p)
			if e = r.forget(j); e != nil {
				return e
			}
		}
	}
	return nil
}
func (r *recycle) days(uid int) (int, error) {
	var days int
	b, e := os.ReadFile(filepath.Join(r.state, "ttl-"+strconv.Itoa(uid)))
	if os.IsNotExist(e) {
		return 0, nil
	}
	if e != nil {
		return 0, e
	}
	if json.Unmarshal(b, &days) != nil || days < 0 || days > 3650 {
		return 0, errors.New("保留天数无效")
	}
	return days, nil
}
func (r *recycle) sweep() error {
	r.mu.Lock()
	defer r.mu.Unlock()
	all, e := r.records()
	if e != nil {
		return e
	}
	for _, j := range all {
		d, e := r.days(j.UID)
		if e != nil {
			return e
		}
		if d > 0 && j.Item.Status == "stored" && r.now().Unix()-j.Item.Deleted >= int64(d)*86400 {
			_ = r.purge(j)
		}
	}
	return nil
}

type input struct {
	Sid, Action string
	Paths, IDs  []string
	Days        *int
}
type answer struct {
	ID    string `json:"id,omitempty"`
	Path  string `json:"path,omitempty"`
	OK    bool   `json:"ok"`
	Error string `json:"error,omitempty"`
}

func (r *recycle) handle(sid string, uid int, q input) (any, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	switch q.Action {
	case "retention":
		if q.Days == nil || *q.Days < 0 || *q.Days > 3650 {
			return nil, errors.New("保留天数须在 0 至 3650 之间")
		}
		e := atomicFile(filepath.Join(r.state, "ttl-"+strconv.Itoa(uid)), *q.Days)
		return map[string]int{"retention_days": *q.Days}, e
	case "list":
		all, e := r.records()
		if e != nil {
			return nil, e
		}
		d, e := r.days(uid)
		if e != nil {
			return nil, e
		}
		items := []item{}
		for _, j := range all {
			if j.UID == uid {
				if j.Central && j.Item.Status != "stored" {
					if e := r.centralRecover(sid, j); e != nil {
						return nil, e
					}
					if missingFile(filepath.Join(r.state, j.Item.ID+".json")) {
						continue
					}
					j, e = r.read(j.Item.ID)
					if e != nil {
						return nil, e
					}
				}
				if j.SourceSide && len(j.Receipt) > 0 && j.Item.Status != "stored" {
					if e := r.sourceRecoverAs(sid, j); e != nil {
						return nil, e
					}
					if missingFile(filepath.Join(r.state, j.Item.ID+".json")) {
						continue
					}
					j, e = r.read(j.Item.ID)
					if e != nil {
						return nil, e
					}
				}
				if (j.SourceSide || j.Central) && j.Item.Status == "stored" && d > 0 && r.now().Unix()-j.Item.Deleted >= int64(d)*86400 && r.purgeFor(sid, j) == nil {
					continue
				}
				items = append(items, j.Item)
			}
		}
		sort.Slice(items, func(i, j int) bool { return items[i].Deleted > items[j].Deleted })
		return map[string]any{"items": items, "retention_days": d, "central_storage": true}, e
	case "trash", "restore", "purge":
		vals := q.IDs
		if q.Action == "trash" {
			vals = q.Paths
		}
		if len(vals) == 0 || len(vals) > 150 {
			return nil, errors.New("请每次选择 1–150 项")
		}
		rows := []answer{}
		for _, v := range vals {
			var a answer
			var e error
			if q.Action == "trash" {
				a.Path = v
				var it item
				it, e = r.trash(sid, uid, v)
				a.ID = it.ID
			} else {
				a.ID = v
				j, err := r.read(v)
				if err != nil || j.UID != uid {
					e = errors.New("未找到当前账号的回收项")
				} else {
					a.Path = j.Item.Path
					if q.Action == "restore" {
						e = r.restore(sid, j)
					} else {
						e = r.purgeFor(sid, j)
					}
				}
			}
			a.OK = e == nil
			if e != nil {
				a.Error = e.Error()
			}
			rows = append(rows, a)
		}
		return map[string]any{"items": rows}, nil
	}
	return nil, errors.New("未知的回收站操作")
}
