package main

import (
	"errors"
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"syscall"
)

const aclTool = "/usr/syno/bin/synoacltool"

// On DSM, the Linux-mode answer may itself have a non-zero exit status. An
// unsuccessful command with no such answer is NOT evidence of a Linux directory.
func reportedLinuxACL(out string, err error) (bool, error) {
	s := strings.TrimSpace(strings.ToLower(out))
	if strings.HasSuffix(strings.TrimRight(s, ".!"), "it's linux mode") || s == "linux mode" {
		return true, nil
	}
	if err != nil {
		return false, fmt.Errorf("synoacltool -get: %w", err)
	}
	// DSM 7.4 on a share may keep the capability bit even after -del has
	// removed all ACLs. "is_support_ACL" means this volume supports ACLs;
	// it does not itself grant access. Never accept active/inherited bits.
	var noACL, supportOnly bool
	for _, line := range strings.Split(s, "\n") {
		line = strings.TrimSpace(line)
		if line == "acl version: no acl" {
			noACL = true
		}
		if flags, ok := strings.CutPrefix(line, "archive:"); ok {
			supportOnly = true
			for _, flag := range strings.FieldsFunc(flags, func(c rune) bool { return c == ' ' || c == ',' || c == '\t' }) {
				if flag != "is_support_acl" && flag != "none" {
					supportOnly = false
				}
			}
		}
	}
	if noACL && supportOnly {
		return true, nil
	}
	if strings.Contains(s, "acl version:") || strings.Contains(s, "archive:") {
		return false, nil
	}
	return false, errors.New("synoacltool -get 未返回可辨识的 ACL 类型")
}

func isLinuxDirectory(p string) (bool, error) {
	if _, e := os.Stat(aclTool); os.IsNotExist(e) {
		return true, nil // Linux fixture without Synology ACLs.
	} else if e != nil {
		return false, e
	}
	out, e := exec.Command(aclTool, "-get", p).CombinedOutput()
	return reportedLinuxACL(string(out), e)
}

func ownedDirectory(p string) (os.FileInfo, error) {
	s, e := os.Lstat(p)
	if e != nil {
		return nil, e
	}
	if !s.IsDir() || int(s.Sys().(*syscall.Stat_t).Uid) != os.Geteuid() {
		return nil, errors.New("路径不是套件自己的目录，未更改")
	}
	return s, nil
}

func ensureHoldingDir(p string, mode os.FileMode, stagingParent string, linuxACL func(string) (bool, error)) error {
	e := os.Mkdir(p, mode)
	if e != nil && !os.IsExist(e) {
		return e
	}
	original, e := ownedDirectory(p)
	if e != nil {
		return e
	}
	if posix, queryErr := linuxACL(p); queryErr == nil && posix && original.Mode().Perm() == mode {
		return nil // healthy directories, including those already holding items, are left alone
	}

	// Older versions could leave an empty package-owned folder with inherited
	// Synology ACLs. fchmod only after checking the opened inode and its contents.
	dir, e := os.OpenFile(p, os.O_RDONLY|syscall.O_DIRECTORY|syscall.O_NOFOLLOW, 0)
	if e == nil {
		defer dir.Close()
		st, e := dir.Stat()
		if e != nil || !os.SameFile(st, original) {
			return errors.New("工作目录在检查期间已更换")
		}
		if _, e = dir.Readdirnames(1); e == nil {
			return errors.New("已有目录含数据且权限不符，保留其内容与权限")
		} else if e != io.EOF {
			return e
		}
		if e = dir.Chmod(mode); e == nil {
			st, e = dir.Stat()
			if same, err := ownedDirectory(p); e == nil && err == nil && os.SameFile(st, same) && st.Mode().Perm() == mode {
				if posix, err := linuxACL(p); err == nil && posix {
					return nil
				}
			}
		}
		// On DSM volumes that keep inherited ACLs after chmod, the owning
		// package may be allowed to clear that one empty folder's ACL. Do not
		// issue this command for unknown ACL output, a substituted path, or
		// existing contents. The exit code alone never grants acceptance.
		if posix, err := linuxACL(p); err == nil && !posix {
			if now, err := ownedDirectory(p); err == nil && os.SameFile(original, now) {
				if entries, err := os.ReadDir(p); err == nil && len(entries) == 0 {
					if err = exec.Command(aclTool, "-del", p).Run(); err == nil && dir.Chmod(mode) == nil {
						if plain, err := linuxACL(p); err == nil && plain {
							if checked, err := ownedDirectory(p); err == nil && os.SameFile(original, checked) && checked.Mode().Perm() == mode {
								return nil
							}
						}
					}
				}
			}
		}
	} else if !os.IsPermission(e) {
		return e
	}

	// Some shares retain Synology ACLs even after chmod. Stage a plain inode in
	// package-private storage and rename it into place. Linux replaces an empty
	// directory only, never merges contents or copies across volumes/subvolumes.
	e = replaceEmptyDirectory(p, original, mode, stagingParent, linuxACL)
	if errors.Is(e, syscall.EXDEV) && filepath.Clean(stagingParent) != filepath.Dir(p) {
		// DSM Btrfs shared folders can be separate subvolumes. For an unreadable
		// 000 residue we must not chmod it to see its contents: use rename(2)'s
		// empty-target guarantee with a fresh verified inode in the same parent.
		return replaceEmptyDirectory(p, original, mode, filepath.Dir(p), linuxACL)
	}
	return e
}

func replaceEmptyDirectory(p string, original os.FileInfo, mode os.FileMode, stagingParent string, linuxACL func(string) (bool, error)) error {
	stage, e := os.MkdirTemp(stagingParent, ".recycle-dir-")
	if e != nil {
		return e
	}
	defer os.Remove(stage) // empty package-created staging directory only
	if plain, err := linuxACL(stage); err != nil {
		return err
	} else if !plain {
		// Only the unique directory this package just created, never its parent.
		if err = exec.Command(aclTool, "-del", stage).Run(); err != nil {
			return fmt.Errorf("清除新建暂存目录继承 ACL：%w", err)
		}
	}
	if e = os.Chmod(stage, mode); e != nil {
		return e
	}
	newDir, e := ownedDirectory(stage)
	if e != nil || newDir.Mode().Perm() != mode {
		return errors.New("暂存目录的属主或权限不符")
	}
	if posix, err := linuxACL(stage); err != nil {
		return fmt.Errorf("无法验证套件私有目录：%w", err)
	} else if !posix {
		return errors.New("套件私有目录仍含继承 ACL")
	}
	before, e := ownedDirectory(p)
	if e != nil || !os.SameFile(original, before) {
		return errors.New("工作目录已更换，未替换")
	}
	// os.Rename on Go Unix explicitly rejects an existing target directory.
	// rename(2) itself implements the required atomic empty-directory check.
	if e = syscall.Rename(stage, p); e != nil {
		return fmt.Errorf("替换包属空目录：%w", e)
	}
	final, e := ownedDirectory(p)
	if e != nil || !os.SameFile(newDir, final) || final.Mode().Perm() != mode {
		return errors.New("工作目录替换后权限未确认")
	}
	if posix, err := linuxACL(p); err != nil {
		return err
	} else if !posix {
		return errors.New("目录替换后仍含继承 ACL")
	}
	return nil
}
