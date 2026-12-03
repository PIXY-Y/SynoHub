package main

import (
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"syscall"
)

const legacyControl = "/SynoHubBT"
const centralControl = "/SynoHub/BT"

func (q *queue) control() string {
	if q.controlRoot == "" {
		return legacyControl
	}
	return q.controlRoot
}
func inControl(p, root string) bool { return p == root || strings.HasPrefix(p, root+"/") }
func validControlRoot(p string) bool {
	return (filepath.Base(p) == "SynoHubBT" && vol.MatchString(filepath.Dir(p))) || (filepath.Base(p) == "BT" && filepath.Base(filepath.Dir(p)) == "SynoHub" && vol.MatchString(filepath.Dir(filepath.Dir(p))))
}

// At a shared parent, read/traverse is acceptable: BT has its own private ACL.
// Writers must be DSM administrators or one of the exact installed service
// identities trusted to administer this particular SynoHub shared directory.
func trustedParentACL(out string) bool {
	if !strings.Contains(out, "ACL version:") {
		return false
	}
	admins, worker := false, false
	for _, line := range strings.Split(out, "\n") {
		s := strings.TrimSpace(line)
		if !strings.HasPrefix(s, "[") {
			continue
		}
		_, rule, ok := strings.Cut(s, "]")
		if !ok {
			return false
		}
		f := strings.Split(strings.TrimSpace(rule), ":")
		if len(f) < 5 {
			return false
		}
		if f[2] == "deny" {
			continue
		}
		if f[2] != "allow" {
			return false
		}
		writes := strings.ContainsAny(f[3], "wpdDAWCo")
		who := f[0] + ":" + f[1]
		if !writes {
			continue
		}
		switch who {
		case "group:administrators":
			admins = true
		case "user:SynoHubBT":
			worker = true
		case "user:root", "user:SYSTEM", "user:SynoHubRecycle", "user:SynoHubOpenList":
		default:
			return false
		}
	}
	return admins && worker
}
func guardParent(p string) error {
	a, e := aclGet(p)
	if e != nil || !trustedParentACL(string(a)) {
		return errors.New("SynoHub 根目录允许其他账号修改子目录，未开放 BT 控制队列；请在 DSM 检查共享权限")
	}
	return nil
}
func legacyPath() (string, error) {
	p, e := filepath.EvalSymlinks(base + "/shares/SynoHubBT")
	if e != nil {
		out, x := exec.Command("/usr/syno/sbin/synoshare", "--get-real-path", "SynoHubBT").Output()
		if x != nil {
			// DSM drops the old package resource link on upgrade. Its administrator-only
			// CLI is not available to the package UID; read DSM's root-owned map instead.
			const m = "/usr/syno/etc/share_right.map"
			st, err := os.Lstat(m)
			if err != nil || !st.Mode().IsRegular() || st.Sys().(*syscall.Stat_t).Uid != 0 || st.Mode().Perm()&0022 != 0 {
				return "", errors.New("旧 BT 共享登记不可读；保留现有任务")
			}
			b, err := os.ReadFile(m)
			if err != nil {
				return "", err
			}
			p, err = legacyRegisteredPath(string(b))
			if err != nil {
				return "", err
			}
		} else {
			p = strings.TrimSpace(string(out))
		}
	}
	if !vol.MatchString(filepath.Dir(p)) || filepath.Base(p) != "SynoHubBT" {
		return "", errors.New("旧 BT 共享路径无效")
	}
	return p, nil
}
func layout(private *os.Root) (string, string, error) {
	marker, e := private.ReadFile("bt-layout")
	if e != nil && !os.IsNotExist(e) {
		return "", "", e
	}
	mode := strings.TrimSpace(string(marker))
	if e == nil && mode != centralControl && mode != legacyControl {
		return "", "", errors.New("BT 布局记录无效")
	}
	if mode == "" {
		for _, name := range []string{"tasks.json", "worker.lock", "worker.ready"} {
			if _, e := private.Lstat(name); e == nil {
				mode = legacyControl
				break
			} else if !os.IsNotExist(e) {
				return "", "", e
			}
		}
	}
	if mode == legacyControl {
		p, e := legacyPath()
		return mode, p, e
	}
	return centralLayout()
}
func centralLayout() (string, string, error) {
	share, e := filepath.EvalSymlinks(base + "/shares/SynoHub")
	if e != nil || filepath.Base(share) != "SynoHub" || !vol.MatchString(filepath.Dir(share)) {
		return "", "", errors.New("集中 SynoHub 共享未挂载")
	}
	if e = guardParent(share); e != nil {
		return "", "", e
	}
	p := filepath.Join(share, "BT")
	st, e := os.Lstat(p)
	if e == nil {
		if !st.IsDir() {
			return "", "", errors.New("BT 位置不是普通目录")
		}
		return centralControl, p, guardDir(p)
	}
	if !os.IsNotExist(e) {
		return "", "", e
	}
	if e = os.Mkdir(p, 0700); e != nil {
		return "", "", e
	}
	// Only configure the fresh empty directory that we created. Never rewrite an
	// existing layout, widen a user's share, or grant rights to other principals.
	init := func() error {
		if e := os.Chmod(p, 0700); e != nil {
			return e
		}
		// DSM may still retain inherited ACEs after chmod. Drop those on the new folder only.
		if a, e := aclGet(p); e == nil && strings.Contains(string(a), "ACL version:") {
			if e = exec.Command("/usr/syno/bin/synoacltool", "-del", p).Run(); e != nil {
				return e
			}
		}
		for _, ace := range []string{"group:administrators:allow:rwxpdDaARWc--:fd--", "user:SynoHubBT:allow:rwxpdDaARWc--:fd--"} {
			if e := exec.Command("/usr/syno/bin/synoacltool", "-add", p, ace).Run(); e != nil {
				return fmt.Errorf("初始化 BT 独立 ACL：%w", e)
			}
		}
		return guardDir(p)
	}
	if e = init(); e != nil {
		_ = os.Remove(p)
		return "", "", e
	}
	return centralControl, p, nil
}

func legacyRegisteredPath(conf string) (string, error) {
	selected := false
	candidate := ""
	for _, line := range strings.Split(conf, "\n") {
		s := strings.TrimSpace(line)
		if strings.HasPrefix(s, "[") {
			selected = s == "[SynoHubBT]"
			continue
		}
		if selected {
			k, v, ok := strings.Cut(s, "=")
			if ok && strings.TrimSpace(k) == "path" {
				v = strings.TrimSpace(v)
				if candidate != "" || filepath.Base(v) != "SynoHubBT" || !vol.MatchString(filepath.Dir(v)) || filepath.Clean(v) != v {
					return "", errors.New("旧 BT 共享登记不一致")
				}
				candidate = v
			}
		}
	}
	if candidate == "" {
		return "", errors.New("未找到旧 BT 共享的 DSM 登记")
	}
	return candidate, nil
}
