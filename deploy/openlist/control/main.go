// NAS-side service. The phone sends commands; File Station and OpenList handle file data on the NAS.
package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"path"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"
)

type obj = map[string]any
type result struct {
	Code int             `json:"code"`
	Data json.RawMessage `json:"data"`
}
type request struct {
	Sid, Action, Driver, Name, Dir, Destination, Task string
	ID, Page                                          int
	Values                                            map[string]string
	Names                                             []string
}
type storage struct {
	ID             int
	Driver, Status string
	Mount          string `json:"mount_path"`
	Addition       string
}
type item struct {
	Name    string
	Type    string
	Default any
}
type control struct {
	admin                string
	upstream             *http.Client
	local, root, authURL string
	shares               map[string]string
	writes               sync.Mutex
	identityTransport    http.RoundTripper
	directMu             sync.Mutex
	direct               map[string]*dsmTransfer
	directSlots          chan struct{}
}

var fields = map[string][]string{"Quark": {"cookie"}, "BaiduNetdisk": {"refresh_token"}, "AliyundriveOpen": {"refresh_token"}, "115 Open": {"access_token", "refresh_token"}, "Onedrive": {"refresh_token", "client_id", "client_secret"}, "GoogleDrive": {"refresh_token", "client_id", "client_secret"}, "WebDav": {"address", "username", "password"}}

func fail(msg string) error { return errors.New(msg) }
func (s *control) call(route string, body obj, out any) error {
	return s.callAs(s.admin, route, body, out)
}
func (s *control) callAs(token, route string, body obj, out any) error {
	var rd io.Reader
	method := "GET"
	if body != nil {
		b, _ := json.Marshal(body)
		rd = bytes.NewReader(b)
		method = "POST"
	}
	return s.exchange(token, route, method, rd, out)
}
func (s *control) exchange(token, route, method string, rd io.Reader, out any) error {
	r, e := http.NewRequest(method, "http://localhost/api/"+route, rd)
	if e != nil {
		return e
	}
	if token != "" {
		r.Header.Set("Authorization", token)
	}
	r.Header.Set("Content-Type", "application/json")
	resp, e := s.upstream.Do(r)
	if e != nil {
		return fail("网盘服务未就绪")
	}
	defer resp.Body.Close()
	var v result
	if json.NewDecoder(io.LimitReader(resp.Body, 8<<20)).Decode(&v) != nil || v.Code != 200 {
		return fmt.Errorf("网盘操作未成功（%d）", v.Code)
	}
	if out == nil {
		return nil
	}
	return json.Unmarshal(v.Data, out)
}
func (s *control) storages() ([]storage, error) {
	var rows []storage
	for i := 1; ; i++ {
		var p struct {
			Content []storage
			Total   int
		}
		if e := s.call(fmt.Sprintf("admin/storage/list?page=%d&per_page=100", i), nil, &p); e != nil {
			return nil, e
		}
		rows = append(rows, p.Content...)
		if len(rows) >= p.Total || len(p.Content) == 0 {
			return rows, nil
		}
	}
}
func validName(n string) bool {
	return n != "" && n != "." && n != ".." && len(n) <= 180 && !strings.ContainsAny(n, "/\\\r\n\x00")
}
func nasPath(p string) bool { return p == "/NAS" || strings.HasPrefix(p, "/NAS/") }
func clean(p string) bool {
	return p != "" && path.Clean(p) == p && !strings.ContainsAny(p, "\\\x00\r\n")
}
func (s *control) initLocal(links string) error {
	s.shares = grantedShareRoots(links)
	rows, e := s.storages()
	if e != nil {
		return e
	}
	for _, v := range rows {
		if v.Mount == "/NAS" {
			var a struct {
				Root string `json:"root_folder_path"`
			}
			_ = json.Unmarshal([]byte(v.Addition), &a)
			if v.Driver == "Local" && v.Status == "work" && trustedDriveLocation(a.Root) {
				s.local = a.Root
				return checkShareRW(s.local)
			}
			return fail("已有 /NAS 挂载冲突；未覆盖原目录")
		}
	}
	root, e := newDriveLocation(links)
	if e != nil { return e }
	s.local = root
	if e = checkShareRW(root); e != nil { return e }
	a, _ := json.Marshal(obj{"root_folder_path": root, "show_hidden": false})
	return s.call("admin/storage/create", obj{"driver": "Local", "mount_path": "/NAS", "addition": string(a), "cache_expiration": 0}, nil)
}
func (s *control) adminUID(sid string) (int, error) {
	if sid == "" || len(sid) > 1024 {
		return 0, fail("401")
	}
	c := http.Client{Timeout: 6 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	res, e := c.PostForm(s.authURL, url.Values{"api": {"SYNO.FileStation.Info"}, "version": {"2"}, "method": {"get"}, "_sid": {sid}})
	if e != nil {
		return 0, fail("DSM 会话验证暂不可用")
	}
	defer res.Body.Close()
	var r struct {
		Success bool
		Data    struct {
			UID   int
			Admin bool `json:"is_manager"`
		}
	}
	if json.NewDecoder(io.LimitReader(res.Body, 32768)).Decode(&r) != nil || !r.Success {
		return 0, fail("401")
	}
	if !r.Data.Admin || r.Data.UID <= 0 {
		return 0, fail("403")
	}
	return r.Data.UID, nil
}
func cast(i item) any {
	if i.Default == nil {
		return nil
	}
	v := fmt.Sprint(i.Default)
	switch i.Type {
	case "bool":
		return v == "true"
	case "number":
		n, _ := strconv.Atoi(v)
		return n
	case "float":
		n, _ := strconv.ParseFloat(v, 64)
		return n
	}
	return v
}
func (s *control) handle(uid int, q request) (any, error) {
	prefix := fmt.Sprintf("/SynoHub/%d/", uid)
	switch q.Action {
	case "home":
		v, e := s.view(uid)
		if e != nil {
			return nil, e
		}
		ds := []obj{}
		for _, r := range v.rows {
			if fields[r.Driver] != nil && strings.HasPrefix(r.Mount, prefix) && validName(strings.TrimPrefix(r.Mount, prefix)) {
				ds = append(ds, obj{"id": r.ID, "driver": r.Driver, "name": strings.TrimPrefix(r.Mount, prefix), "path": r.Mount, "ready": r.Status == "work"})
			}
		}
		return obj{"drives": ds, "drive_info": true, "copy_to_dsm": true, "copy_from_dsm": true, "nas": "/NAS", "share": driveLocalLabel(s.local), "nas_roots": v.roots()}, nil
	case "drive_info":
		return s.driveInfo(uid, q.ID)
	case "mkdir":
		if !validName(q.Name) {
			return nil, fail("文件夹名称无效")
		}
		v, e := s.view(uid)
		if e != nil {
			return nil, e
		}
		if e = v.check(q.Dir, false, false); e != nil {
			return nil, e
		}
		dest := path.Join(q.Dir, q.Name)
		if e = v.check(dest, false, true); e != nil {
			return nil, e
		}
		return true, s.call("fs/mkdir", obj{"path": dest}, nil)
	case "drivers":
		var names []string
		if e := s.call("admin/driver/names", nil, &names); e != nil {
			return nil, e
		}
		out := []string{}
		for _, n := range names {
			if _, ok := fields[n]; ok {
				out = append(out, n)
			}
		}
		return out, nil
	case "add":
		ks, ok := fields[q.Driver]
		if !ok || !validName(q.Name) {
			return nil, fail("网盘类型或名称无效")
		}
		s.writes.Lock()
		defer s.writes.Unlock()
		rows, e := s.storages()
		if e != nil {
			return nil, e
		}
		mount := prefix + q.Name
		for _, v := range rows {
			if v.Mount == mount {
				return nil, fail("已有同名网盘；请刷新列表")
			}
		}
		var schema struct{ Additional []item }
		if e = s.call("admin/driver/info?driver="+url.QueryEscape(q.Driver), nil, &schema); e != nil {
			return nil, e
		}
		a := obj{}
		for _, i := range schema.Additional {
			if v := cast(i); v != nil {
				a[i.Name] = v
			}
		}
		for _, k := range ks {
			v := strings.TrimSpace(q.Values[k])
			if v == "" {
				return nil, fail("请填写网盘授权信息")
			}
			a[k] = v
		}
		if q.Driver == "BaiduNetdisk" {
			a["download_api"] = "official"
		}
		if q.Driver == "Onedrive" || q.Driver == "GoogleDrive" {
			a["use_online_api"] = false
		}
		addition, _ := json.Marshal(a)
		e = s.call("admin/storage/create", obj{"driver": q.Driver, "mount_path": mount, "addition": string(addition), "cache_expiration": 0}, nil)
		if e != nil {
			return nil, fail("添加未成功，请刷新列表并检查授权")
		}
		return true, nil
	case "delete":
		s.writes.Lock()
		defer s.writes.Unlock()
		rows, e := s.storages()
		if e != nil {
			return nil, e
		}
		for _, v := range rows {
			if v.ID == q.ID && strings.HasPrefix(v.Mount, prefix) && fields[v.Driver] != nil {
				return true, s.call(fmt.Sprintf("admin/storage/delete?id=%d", v.ID), obj{}, nil)
			}
		}
		return nil, fail("网盘不存在")
	case "list":
		v, e := s.view(uid)
		if e != nil {
			return nil, e
		}
		if e = v.check(q.Dir, false, false); e != nil {
			return nil, e
		}
		if q.Page < 1 {
			return nil, fail("目录无效")
		}
		var p struct {
			Content []struct {
				Name string `json:"name"`
				Dir  bool   `json:"is_dir"`
				Size int64  `json:"size"`
			} `json:"content"`
			Total int `json:"total"`
		}
		e = s.call("fs/list", obj{"path": q.Dir, "page": q.Page, "per_page": 80, "refresh": true}, &p)
		if e == nil {
			filtered := p.Content[:0]
			for _, child := range p.Content {
				if _, ok := v.mount(path.Join(q.Dir, child.Name)); ok {
					filtered = append(filtered, child)
				}
			}
			p.Content = filtered
		}
		return p, e
	case "copy":
		return s.copyItems(uid, q)
	case "copy_to_dsm", "copy_from_dsm":
		return s.submitDirect(uid, q)
	case "tasks":
		upstream, e := s.ownedTasks(uid, q)
		if e != nil { return nil, e }
		direct, e := s.directRows(uid)
		if e != nil { return nil, e }
		return append(upstream.([]obj), direct...), nil
	case "delete_output", "cancel", "retry":
		if strings.HasPrefix(q.Task, "dsmx-") { return s.directAction(uid, q) }
		if q.Action == "delete_output" { return nil, fail("此旧任务没有可核对的下载文件记录") }
		return s.ownedTasks(uid, q)
	}
	return nil, fail("不支持此操作")
}
func main() {
	v := os.Getenv("SYNOPKG_PKGVAR")
	base := os.Getenv("SYNOPKG_PKGDEST")
	if v == "" || base == "" {
		panic("missing package context")
	}
	sock := filepath.Join(v, "api.sock")
	client := &http.Client{Timeout: 48 * time.Second, Transport: &http.Transport{DialContext: func(ctx context.Context, _, _ string) (net.Conn, error) {
		return (&net.Dialer{}).DialContext(ctx, "unix", sock)
	}}}
	out, e := exec.Command(base+"/bin/openlist", "admin", "token", "--data", v+"/data").Output()
	if e != nil {
		panic("token initialization failed")
	}
	key := ""
	for _, line := range strings.Split(string(out), "\n") {
		if strings.HasPrefix(line, "Admin token:") {
			key = strings.TrimSpace(strings.TrimPrefix(line, "Admin token:"))
		}
	}
	if len(key) < 16 {
		panic("missing service credential")
	}
	port := os.Getenv("SYNOHUB_DSM_PORT")
	if port == "" {
		port = "5000"
	}
	if _, e = strconv.ParseUint(port, 10, 16); e != nil {
		panic("DSM port")
	}
	s := &control{admin: key, upstream: client, root: v + "/jobs", authURL: "http://127.0.0.1:" + port + "/webapi/entry.cgi"}
	if e = os.MkdirAll(s.root, 0700); e != nil {
		panic(e)
	}
	if e = s.initLocal("/var/packages/SynoHubOpenList/shares"); e != nil {
		panic(e)
	}
	if e = s.enableMountQuota(); e != nil {
		fmt.Fprintln(os.Stderr, "Mount quota display unavailable")
	}
	ctl := v + "/control.sock"
	os.Remove(ctl)
	l, e := net.Listen("unix", ctl)
	if e != nil {
		panic(e)
	}
	if e = os.Chmod(ctl, 0666); e != nil {
		panic(e)
	}
	http.Serve(l, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		send := func(code int, data any, msg string) {
			_ = json.NewEncoder(w).Encode(obj{"code": code, "data": data, "message": msg})
		}
		var q request
		if r.Method != "POST" || r.URL.Path != "/control" || json.NewDecoder(http.MaxBytesReader(w, r.Body, 65536)).Decode(&q) != nil {
			send(400, nil, "请求无效")
			return
		}
		uid, e := s.adminUID(q.Sid)
		if e != nil {
			switch e.Error() {
			case "401":
				send(401, nil, "DSM 会话已过期")
			case "403":
				send(403, nil, "请使用 DSM 管理员账号")
			default:
				send(503, nil, e.Error())
			}
			return
		}
		data, e := s.handle(uid, q)
		if e != nil {
			send(400, nil, e.Error())
			return
		}
		send(200, data, "")
	}))
}
