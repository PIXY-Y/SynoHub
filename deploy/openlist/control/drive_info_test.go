package main

import (
	"encoding/json"
	"io"
	"net/http"
	"strings"
	"testing"
)

type infoTransport func(*http.Request) (*http.Response, error)

func (t infoTransport) RoundTrip(r *http.Request) (*http.Response, error) { return t(r) }
func infoResponse(body string) *http.Response {
	return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(body)), Header: make(http.Header)}
}

func TestDriveInfoProviderScopesAndDisplayedFields(t *testing.T) {
	tests := []struct{ driver, addition, host, body, account, member string }{
		{"Quark", `{"cookie":"fixture=private"}`, "drive.quark.cn", `{"status":200,"code":0,"data":{"member_type":"SUPER_VIP","use_capacity":0,"total_capacity":128}}`, "", "SUPER_VIP"},
		{"BaiduNetdisk", `{"AccessToken":"test-oauth"}`, "pan.baidu.com", `{"errno":0,"netdisk_name":"provider-name","vip_type":2}`, "provider-name", "SVIP"},
		{"BaiduNetdisk", `{"AccessToken":"test-oauth"}`, "pan.baidu.com", `{"errno":0,"baidu_name":"provider-fallback","vip_type":0}`, "provider-fallback", "FREE"},
		{"BaiduNetdisk", `{"AccessToken":"test-oauth"}`, "pan.baidu.com", `{"errno":-6,"netdisk_name":"ignored","vip_type":0}`, "", ""},
		{"115 Open", `{"access_token":"test-oauth"}`, "proapi.115.com", `{"state":true,"data":{"user_name":"fixture-user","vip_info":{"level_name":"VIP"}}}`, "fixture-user", "VIP"},
		{"115 Open", `{"access_token":"test-oauth"}`, "proapi.115.com", `{"state":true,"data":{"user_name":"expired-user","vip_info":{"level_name":"VIP","expire":1}}}`, "expired-user", "EXPIRED"},
		{"AliyundriveOpen", `{"AccessToken":"test-oauth"}`, "openapi.alipan.com", `{"user_id":"100","name":"Fixture Ali"}`, "Fixture Ali", ""},
		{"WebDav", `{"username":"dav-fixture","password":"never-disclose"}`, "", "", "dav-fixture", ""},
		{"GoogleDrive", `{"refresh_token":"never-disclose"}`, "", "", "", ""},
	}
	for _, tt := range tests {
		t.Run(tt.driver, func(t *testing.T) {
			s := control{identityTransport: infoTransport(func(r *http.Request) (*http.Response, error) {
				if tt.driver == "Quark" && r.URL.Scheme == "https" && r.URL.Host == "pan.quark.cn" && r.URL.Path == "/account/info" {
					return infoResponse(`{"success":true,"code":"OK","data":{}}`), nil
				}
				if tt.host == "" || r.URL.Scheme != "https" || r.URL.Host != tt.host {
					t.Fatalf("unexpected provider origin")
				}
				return infoResponse(tt.body), nil
			})}
			m := driveMetadata{}
			s.displayIdentity(storage{Driver: tt.driver, Addition: tt.addition}, &m)
			if m.Account != tt.account || m.Membership != tt.member {
				t.Errorf("%#v", m)
			}
			if tt.driver == "Quark" && (m.Used == nil || *m.Used != 0 || m.Total == nil || *m.Total != 128) {
				t.Fatal("real zero usage or quota lost")
			}
			raw, _ := json.Marshal(m)
			if strings.Contains(string(raw), "private") || strings.Contains(string(raw), "never-disclose") || strings.Contains(string(raw), "test-oauth") {
				t.Fatal("credential in metadata")
			}
		})
	}
}

func TestQuarkNicknameOnlyFromOfficialSuccessfulProfile(t *testing.T) {
	for _, tc := range []struct{ reply, want string }{
		{`{"success":true,"code":"OK","data":{"nickname":"测试昵称","phone":"unused"}}`, "测试昵称"},
		{`{"success":true,"code":"OK","data":{}}`, ""},
		{`{"success":false,"code":"FAILED","data":{"nickname":"ignored"}}`, ""},
	} {
		c := http.Client{Transport: infoTransport(func(r *http.Request) (*http.Response, error) {
			if r.Method != "GET" || r.URL.String() != "https://pan.quark.cn/account/info?fr=pc&platform=pc" || r.Header.Get("Cookie") != "test-profile" {
				t.Fatal("unexpected profile request")
			}
			return infoResponse(tc.reply), nil
		})}
		if got := quarkDisplayName(&c, "test-profile"); got != tc.want {
			t.Fatalf("mismatched nickname: %q", got)
		}
	}
}

func TestDriveInfoRejectsOtherOwnerAndOnlyReadsOwnedRoot(t *testing.T) {
	var paths []string
	ctl := control{upstream: &http.Client{Transport: infoTransport(func(r *http.Request) (*http.Response, error) {
		switch r.URL.Path {
		case "/api/admin/storage/list":
			return infoResponse(`{"code":200,"data":{"total":2,"content":[{"id":7,"mount_path":"/SynoHub/44/test","driver":"GoogleDrive","status":"work"},{"id":8,"mount_path":"/SynoHub/99/private","driver":"GoogleDrive","status":"work"}]}}`), nil
		case "/api/fs/get":
			var q struct{ Path string }
			if err := json.NewDecoder(r.Body).Decode(&q); err != nil {
				t.Fatal(err)
			}
			paths = append(paths, q.Path)
			return infoResponse(`{"code":200,"data":{"mount_details":{"used_space":42,"total_space":2048}}}`), nil
		default:
			t.Fatalf("unexpected route: %s", r.URL.Path)
			return nil, nil
		}
	})}}
	if _, err := ctl.driveInfo(44, 8); err == nil {
		t.Fatal("other owner's mount accepted")
	}
	meta, err := ctl.driveInfo(44, 7)
	if err != nil || len(paths) != 1 || paths[0] != "/SynoHub/44/test" || meta.Used == nil || *meta.Used != 42 || meta.Total == nil || *meta.Total != 2048 {
		t.Fatalf("owned mount quota: %#v %v", meta, err)
	}
}
