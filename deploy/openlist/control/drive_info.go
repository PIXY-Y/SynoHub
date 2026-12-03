package main

import (
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"time"
)

// Only fs/get of a single mount needs details. Do not enable admin list details:
// polling storage/list for background tasks must not query every provider.
func (s *control) enableMountQuota() error {
	const key = "hide_storage_details"
	var setting obj
	if err := s.call("admin/setting/get?key="+key, nil, &setting); err != nil {
		return err
	}
	if setting["key"] != key {
		return fail("quota setting missing")
	}
	if setting["value"] == "false" {
		return nil
	}
	setting["value"] = "false"
	b, err := json.Marshal([]obj{setting})
	if err != nil {
		return err
	}
	return s.exchange(s.admin, "admin/setting/save", "POST", bytes.NewReader(b), nil)
}

// Only these display fields can cross the NAS boundary. Missing != zero or free.
type driveMetadata struct {
	Account    string `json:"account,omitempty"`
	Membership string `json:"membership,omitempty"`
	Used       *int64 `json:"used_bytes,omitempty"`
	Total      *int64 `json:"total_bytes,omitempty"`
}

func (s *control) driveInfo(uid, id int) (driveMetadata, error) {
	var m driveMetadata
	rows, err := s.storages()
	if err != nil {
		return m, err
	}
	prefix := fmt.Sprintf("/SynoHub/%d/", uid)
	for _, r := range rows {
		if r.ID != id || !strings.HasPrefix(r.Mount, prefix) || !validName(strings.TrimPrefix(r.Mount, prefix)) || fields[r.Driver] == nil {
			continue
		}
		if r.Status != "work" {
			return m, nil
		}
		s.displayIdentity(r, &m)
		if r.Driver != "WebDav" && (m.Used == nil || m.Total == nil) {
			var data struct {
				Details *struct {
					Used  *int64 `json:"used_space"`
					Total *int64 `json:"total_space"`
				} `json:"mount_details"`
			}
			if s.call("fs/get", obj{"path": r.Mount}, &data) == nil && data.Details != nil {
				m.setQuota(data.Details.Used, data.Details.Total)
			}
		}
		return m, nil
	}
	return m, fail("网盘不在当前账户中")
}

func (m *driveMetadata) setQuota(used, total *int64) {
	if used != nil && *used >= 0 {
		m.Used = used
	}
	// Google Drive represents no published user limit as zero.
	if total != nil && *total > 0 {
		m.Total = total
	}
}

// Read-only provider endpoints from the bundled v4.2.10 drivers. No refresh,
// redirects, credential capture or logging. A failed profile call leaves the
// fields unknown and does not affect browsing or NAS copy jobs.
func (s *control) displayIdentity(r storage, m *driveMetadata) {
	var cfg struct {
		Username, Cookie, AccessToken string
		Token                         string `json:"access_token"`
	}
	if json.Unmarshal([]byte(r.Addition), &cfg) != nil {
		return
	}
	if r.Driver == "WebDav" {
		m.Account = cfg.Username
		return
	}
	var uri string
	method := "GET"
	token := cfg.AccessToken
	switch r.Driver {
	case "Quark":
		if cfg.Cookie == "" {
			return
		}
		uri = "https://drive.quark.cn/1/clouddrive/member?pr=ucpro&fr=pc&fetch_subscribe=false&_ch=home&fetch_identity=false"
	case "BaiduNetdisk":
		if token == "" {
			return
		}
		uri = "https://pan.baidu.com/rest/2.0/xpan/nas?method=uinfo&access_token=" + url.QueryEscape(token)
	case "115 Open":
		token = cfg.Token
		if token == "" {
			return
		}
		uri = "https://proapi.115.com/open/user/info"
	case "AliyundriveOpen":
		if token == "" {
			return
		}
		method, uri = "POST", "https://openapi.alipan.com/adrive/v1.0/user/getDriveInfo"
	default:
		// In GoogleDrive and Onedrive the access token lives only in the
		// running upstream driver; do not mint another token to display a name.
		return
	}
	var body io.Reader
	if method == "POST" {
		body = strings.NewReader("{}")
	}
	req, err := http.NewRequest(method, uri, body)
	if err != nil {
		return
	}
	req.Header.Set("Accept", "application/json")
	switch r.Driver {
	case "Quark":
		req.Header.Set("Cookie", cfg.Cookie)
		req.Header.Set("Referer", "https://pan.quark.cn")
	case "115 Open", "AliyundriveOpen":
		req.Header.Set("Authorization", "Bearer "+token)
		if method == "POST" {
			req.Header.Set("Content-Type", "application/json")
		}
	}
	client := http.Client{Transport: s.identityTransport, Timeout: 5 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	if r.Driver == "Quark" {
		m.Account = quarkDisplayName(&client, cfg.Cookie)
	}
	resp, err := client.Do(req)
	if err != nil {
		return
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return
	}
	decode := json.NewDecoder(io.LimitReader(resp.Body, 256<<10)).Decode
	switch r.Driver {
	case "Quark":
		var v struct {
			Code   *int
			Status int
			Data   struct {
				Member string `json:"member_type"`
				Used   *int64 `json:"use_capacity"`
				Total  *int64 `json:"total_capacity"`
			}
		}
		if decode(&v) == nil && v.Code != nil && *v.Code == 0 && v.Status < 400 {
			m.Membership = v.Data.Member
			m.setQuota(v.Data.Used, v.Data.Total)
		}
	case "BaiduNetdisk":
		var v struct {
			Errno     *int
			Name      string `json:"netdisk_name"`
			BaiduName string `json:"baidu_name"`
			VIP       *int   `json:"vip_type"`
		}
		if decode(&v) == nil && v.Errno != nil && *v.Errno == 0 {
			m.Account = v.Name
			if m.Account == "" {
				m.Account = v.BaiduName
			}
			if v.VIP != nil {
				m.Membership = map[int]string{0: "FREE", 1: "VIP", 2: "SVIP"}[*v.VIP]
			}
		}
	case "115 Open":
		var v struct {
			State bool
			Data  struct {
				Name string `json:"user_name"`
				VIP  struct {
					Level  string `json:"level_name"`
					Expire int64  `json:"expire"`
				} `json:"vip_info"`
			}
		}
		if decode(&v) == nil && v.State {
			m.Account = v.Data.Name
			m.Membership = v.Data.VIP.Level
			if expiry := v.Data.VIP.Expire; expiry > 0 && expiry <= time.Now().Unix() {
				m.Membership = "EXPIRED"
			}
		}
	case "AliyundriveOpen":
		var v struct {
			Name string `json:"name"`
			ID   string `json:"user_id"`
		}
		if decode(&v) == nil && v.ID != "" {
			m.Account = v.Name
		}
	}
}

// The Quark website serves its own logged-in profile separately from the
// drive's space/member endpoint. Neither URLs nor cookie destinations come
// from a form, upstream reply, or redirect.
func quarkDisplayName(c *http.Client, authorization string) string {
	req, _ := http.NewRequest("GET", "https://pan.quark.cn/account/info?fr=pc&platform=pc", nil)
	req.Header.Set("Cookie", authorization)
	req.Header.Set("Accept", "application/json")
	res, err := c.Do(req)
	if err != nil {
		return ""
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusOK {
		return ""
	}
	var v struct {
		Success bool
		Code    string
		Data    struct{ Nickname string }
	}
	if json.NewDecoder(io.LimitReader(res.Body, 256<<10)).Decode(&v) != nil || !v.Success || v.Code != "OK" {
		return ""
	}
	return strings.TrimSpace(v.Data.Nickname)
}
