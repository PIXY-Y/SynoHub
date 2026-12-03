package main

import (
	"errors"
	"fmt"
	"os"
	"os/exec"
	"os/user"
	"strconv"
	"strings"
)

const pocketOwnerRights = "rwxpdDaARWcCo"
const pocketAccountRights = "rwxpdDaARWc--"

func safeAceUser(name string) bool {
	return name != "" && !strings.ContainsAny(name, ":\r\n\x00")
}

func pocketAccount(uid int) (string, error) {
	u, e := user.LookupId(strconv.Itoa(uid))
	if e != nil || u.Uid != strconv.Itoa(uid) || !safeAceUser(u.Username) {
		return "", errors.New("未能将 DSM 账号 UID 对应到系统用户，未移动文件")
	}
	return u.Username, nil
}

// Accept exactly the two explicit, non-inheriting user entries. No groups,
// everyone, administrator wildcard, or permissions inherited from the share.
func checkPocketACEs(text, owner, account string) error {
	allowed := map[string]bool{"user:" + owner + ":allow:" + pocketOwnerRights + ":----": false,
		"user:" + account + ":allow:" + pocketAccountRights + ":----": false}
	var acl, archive bool
	for _, line := range strings.Split(text, "\n") {
		s := strings.TrimSpace(line)
		switch {
		case strings.Trim(s, "-") == "" || strings.HasPrefix(s, "Owner:"):
		case strings.HasPrefix(s, "ACL version:"):
			acl = strings.TrimSpace(strings.TrimPrefix(s, "ACL version:")) == "1"
		case strings.HasPrefix(s, "Archive:"):
			flags := strings.FieldsFunc(strings.TrimPrefix(s, "Archive:"), func(c rune) bool { return c == ',' || c == ' ' || c == '\t' })
			for _, f := range flags {
				if f == "has_ACL" {
					archive = true
				} else if f != "is_support_ACL" {
					return errors.New("暂存目录仍继承其他 ACL 标记")
				}
			}
		case strings.HasPrefix(s, "["):
			close := strings.IndexByte(s, ']')
			if close < 2 {
				return errors.New("DSM ACL 条目格式无效")
			}
			entry := strings.TrimSpace(s[close+1:])
			rule, explicit := strings.CutSuffix(entry, "(level:0)")
			rule = strings.TrimSpace(rule)
			seen, ok := allowed[rule]
			if !explicit || !ok || seen {
				return errors.New("暂存目录向其他账号授权或含继承 ACL，未移动文件")
			}
			allowed[rule] = true
		default:
			return errors.New("无法验证暂存目录的 DSM ACL")
		}
	}
	if !acl || !archive || len(allowed) != 2 {
		return errors.New("DSM 未确认启用独立 ACL")
	}
	for _, seen := range allowed {
		if !seen {
			return errors.New("DSM 未确认两个账号的独立访问权")
		}
	}
	return nil
}

func grantDsmPocket(p string, uid int) error {
	orig, e := ownedDirectory(p)
	if e != nil {
		return e
	}
	owner, e := pocketAccount(os.Geteuid())
	if e != nil {
		return e
	}
	account, e := pocketAccount(uid)
	if e != nil {
		return e
	}
	// p was created exclusively for this one transfer. Never change the
	// source, share, recycle root, or permissions of anything already stored.
	run := func(args ...string) (string, error) {
		out, e := exec.Command(aclTool, args...).CombinedOutput()
		return string(out), e
	}
	for _, entry := range []string{"user:" + owner + ":allow:" + pocketOwnerRights + ":----", "user:" + account + ":allow:" + pocketAccountRights + ":----"} {
		if _, e := run("-add", p, entry); e != nil {
			return fmt.Errorf("创建独立 DSM 暂存 ACL：%w", e)
		}
	}
	out, e := run("-get", p)
	if e != nil {
		return fmt.Errorf("读取独立 DSM 暂存 ACL：%w", e)
	}
	if e = checkPocketACEs(out, owner, account); e != nil {
		return e
	}
	st, e := ownedDirectory(p)
	if e != nil || !os.SameFile(orig, st) {
		return errors.New("暂存目录已变更，未移动文件")
	}
	return nil
}
