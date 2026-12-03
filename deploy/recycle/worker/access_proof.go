package main

import (
	"crypto/sha256"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
)

// DSM's additional.perm is the effective permission of *this* user; it does not
// tell us who else would gain access after a cross-share restore. Compare full
// ACLs obtained as the same user on already verified physical paths.
func (d dsm) accessProof(sid, real string) (string, error) {
	r, e := d.client.PostForm(d.endpoint, url.Values{"api": {"SYNO.Core.ACL"}, "version": {"1"}, "method": {"get"}, "file_path": {real}, "type": {"all"}, "include_noname_rules": {"true"}, "_sid": {sid}})
	if e != nil {
		return "", errors.New("连接 DSM 读取文件权限失败")
	}
	defer r.Body.Close()
	var v struct {
		Success bool
		Error   struct{ Code int }
		Data    json.RawMessage
	}
	if r.StatusCode != http.StatusOK || json.NewDecoder(io.LimitReader(r.Body, 2<<20)).Decode(&v) != nil {
		return "", errors.New("DSM 权限响应无效")
	}
	if !v.Success {
		return "", fsError(v.Error.Code)
	}
	return aclFingerprint(v.Data)
}

func aclFingerprint(raw []byte) (string, error) {
	var a struct {
		ACL       []map[string]json.RawMessage
		IsACL     *bool `json:"is_acl"`
		Inherited *bool `json:"is_inherited"`
	}
	if json.Unmarshal(raw, &a) != nil || a.IsACL == nil {
		return "", errors.New("DSM 未说明文件权限类型")
	}
	if !*a.IsACL {
		return "posix", nil
	}
	if a.Inherited == nil || a.ACL == nil {
		return "", errors.New("DSM 未返回完整的 ACL 规则")
	}
	var rules []map[string]any
	for _, entry := range a.ACL {
		for _, k := range []string{"level", "owner_type", "inherit", "permission", "permission_type"} {
			if _, ok := entry[k]; !ok {
				return "", errors.New("DSM 权限条目不完整")
			}
		}
		row := map[string]any{}
		var ownerID *int64
		_ = json.Unmarshal(entry["owner_id"], &ownerID)
		for k, b := range entry {
			if k == "owner_name" && ownerID != nil && *ownerID >= 0 {
				continue
			}
			var v any
			if json.Unmarshal(b, &v) != nil {
				return "", errors.New("DSM 权限条目格式不符")
			}
			row[k] = v
		}
		rules = append(rules, row)
	}
	// encoding/json sorts map keys; keep DSM's ACE order (it can affect access).
	b, e := json.Marshal(struct {
		Inherited bool
		Rules     []map[string]any
	}{*a.Inherited, rules})
	if e != nil {
		return "", e
	}
	return fmt.Sprintf("synoacl-v1:%x", sha256.Sum256(b)), nil
}
