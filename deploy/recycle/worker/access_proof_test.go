package main

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestDSMAccessProofComparesACLNotCurrentUsersEffectivePermissions(t *testing.T) {
	ace := map[string]any{"level": 0, "owner_type": "user", "owner_name": "shown", "owner_id": 1031, "inherit": map[string]bool{"this_folder": true}, "permission": map[string]bool{"read_data": true}, "permission_type": "allow"}
	acl := map[string]any{"is_acl": true, "is_inherited": false, "acl": []any{ace}}
	fingerprint := func() string {
		b, _ := json.Marshal(acl)
		h, e := aclFingerprint(b)
		if e != nil {
			t.Fatal(e)
		}
		return h
	}
	before := fingerprint()
	ace["owner_name"] = "renamed"
	if fingerprint() != before {
		t.Fatal("display name changed ACL identity")
	}
	ace["owner_id"] = 1040
	if fingerprint() == before {
		t.Fatal("different grantee accepted")
	}
	ace["owner_id"] = 1031
	acl["is_inherited"] = true
	if fingerprint() == before {
		t.Fatal("inherited ACL confused with explicit")
	}
	acl["is_inherited"] = false
	ace["permission_type"] = "deny"
	if fingerprint() == before {
		t.Fatal("deny confused with allow")
	}
	if _, e := aclFingerprint([]byte(`{"is_acl":true}`)); e == nil {
		t.Fatal("incomplete ACL")
	}
}
func TestDSMAccessProofWire(t *testing.T) {
	h := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		r.ParseForm()
		for k, v := range map[string]string{"api": "SYNO.Core.ACL", "method": "get", "version": "1", "file_path": "/volume1/fixture/private", "type": "all", "include_noname_rules": "true", "_sid": "session"} {
			if r.PostForm.Get(k) != v {
				t.Error(k)
			}
		}
		if r.URL.RawQuery != "" || r.Method != "POST" {
			t.Error("wrong transport")
		}
		fmt.Fprint(w, `{"success":true,"data":{"is_acl":false}}`)
	}))
	defer h.Close()
	got, e := (dsm{h.URL, h.Client()}).accessProof("session", "/volume1/fixture/private")
	if e != nil || got != "posix" {
		t.Fatal(got, e)
	}
}
