package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path"
	"strconv"
	"strings"
	"time"
)

type fsObject struct {
	Path       string
	IsDir      bool `json:"isdir"`
	Code       int
	Additional struct {
		RealPath string `json:"real_path"`
		Size     int64
		Time     *struct{ Mtime int64 }
		Owner    *struct{ UID, GID int }
		Perm     *objectPerm `json:"perm"`
		Mount    string      `json:"mount_point_type"`
	}
}
type objectPerm struct {
	Posix int
	IsACL bool `json:"is_acl_mode"`
}
type fileStation interface {
	who(string) (int, error)
	stat(sid, p string) (fsObject, error)
	children(sid, p string) ([]fsObject, error)
	move(sid, p, to string) error
	copy(sid, p, to string) error
	digest(sid, p string, size int64) (string, error)
	accessProof(sid, real string) (string, error)
	mkdir(sid, v string) error
	put(sid, v, source string, size int64, mtime int64, replace bool) error
	rename(sid, p, name string) error
	removeOne(sid, p string) error
}
type dsm struct {
	endpoint string
	client   *http.Client
}
type unresolvedMove struct{ error }

func inFlight(err error) bool { var u unresolvedMove; return errors.As(err, &u) }

type fsError int

func (e fsError) Error() string {
	switch e {
	case 105, 403, 407, 411:
		return "DSM 拒绝访问此目录"
	case 106, 107, 119:
		return "DSM 登录已过期"
	case 408:
		return "DSM 文件或目录不存在"
	case 414, 1003, 1004:
		return "目标已有同名项目，请先移开后还原"
	}
	return fmt.Sprintf("File Station 错误 %d", int(e))
}
func arr(s string) string { v, _ := json.Marshal([]string{s}); return string(v) }
func (d dsm) call(sid, api, method string, params url.Values, out any) error {
	params.Set("api", "SYNO.FileStation."+api)
	params.Set("method", method)
	params.Set("version", "2")
	if api == "CopyMove" {
		params.Set("version", "3")
	}
	params.Set("_sid", sid)
	r, e := d.client.PostForm(d.endpoint, params)
	if e != nil {
		return errors.New("File Station 连接失败")
	}
	defer r.Body.Close()
	var v struct {
		Success bool
		Error   struct{ Code int }
		Data    json.RawMessage
	}
	if r.StatusCode != 200 || json.NewDecoder(io.LimitReader(r.Body, 2<<20)).Decode(&v) != nil {
		return errors.New("File Station 响应无效")
	}
	if !v.Success {
		return fsError(v.Error.Code)
	}
	if out != nil {
		return json.Unmarshal(v.Data, out)
	}
	return nil
}
func (d dsm) who(sid string) (int, error) {
	var v struct{ UID int }
	e := d.call(sid, "Info", "get", url.Values{}, &v)
	if e != nil || v.UID <= 0 {
		return 0, errors.New("DSM 登录无效或已过期")
	}
	return v.UID, nil
}
func (d dsm) stat(sid, p string) (fsObject, error) {
	var v struct{ Files []fsObject }
	e := d.call(sid, "List", "getinfo", url.Values{"path": {arr(p)}, "additional": {fileDetails}}, &v)
	if e != nil {
		return fsObject{}, e
	}
	if len(v.Files) != 1 {
		return fsObject{}, errors.New("File Station 未确认路径")
	}
	f := v.Files[0]
	if f.Code != 0 {
		return f, fsError(f.Code)
	}
	if f.Path != p || f.Additional.RealPath == "" {
		return f, errors.New("File Station 返回的路径不匹配")
	}
	return f, nil
}

const fileDetails = `["size","real_path","time","owner","mount_point_type","perm"]`

func (d dsm) children(sid, p string) ([]fsObject, error) {
	var rows []fsObject
	for {
		var page struct {
			Total, Offset int
			Files         []fsObject
		}
		if e := d.call(sid, "List", "list", url.Values{"folder_path": {p}, "offset": {strconv.Itoa(len(rows))}, "limit": {"200"}, "sort_by": {"name"}, "sort_direction": {"asc"}, "additional": {fileDetails}}, &page); e != nil {
			return nil, e
		}
		if page.Offset != len(rows) || page.Total < page.Offset+len(page.Files) || len(page.Files) > 200 {
			return nil, errors.New("DSM 目录列表发生变化")
		}
		rows = append(rows, page.Files...)
		if len(rows) == page.Total {
			return rows, nil
		}
		if len(page.Files) == 0 || len(rows) > 100000 {
			return nil, errors.New("DSM 目录列表不完整")
		}
	}
}
func (d dsm) move(sid, p, to string) error {
	return d.copyMove(sid, p, to, true)
}
func (d dsm) copy(sid, p, to string) error { return d.copyMove(sid, p, to, false) }
func (d dsm) copyMove(sid, p, to string, remove bool) error {
	dest := path.Join(to, path.Base(p))
	if _, e := d.stat(sid, dest); e == nil {
		return fsError(414)
	} else if !errors.Is(e, fsError(408)) {
		return e
	}
	var start struct {
		TaskID string `json:"taskid"`
	}
	if e := d.call(sid, "CopyMove", "start", url.Values{"path": {arr(p)}, "dest_folder_path": {to}, "remove_src": {strconv.FormatBool(remove)}, "accurate_progress": {"false"}}, &start); e != nil {
		var denied fsError
		if errors.As(e, &denied) {
			return e
		}
		return unresolvedMove{e}
	}
	if start.TaskID == "" {
		return unresolvedMove{errors.New("未收到 DSM 移动任务回执")}
	}
	deadline := time.Now().Add(15 * time.Minute)
	for {
		var v struct {
			Finished bool
			Errors   []struct{ Code int }
			Status   string
			Progress float64
		}
		if e := d.call(sid, "CopyMove", "status", url.Values{"taskid": {start.TaskID}}, &v); e != nil {
			return unresolvedMove{e}
		}
		if len(v.Errors) > 0 {
			return fsError(v.Errors[0].Code)
		}
		if v.Finished {
			return nil
		}
		if time.Now().After(deadline) {
			return unresolvedMove{errors.New("DSM 移动尚未确认，请稍后刷新")}
		}
		time.Sleep(250 * time.Millisecond)
	}
}
func (d dsm) rename(sid, p, name string) error {
	var v struct{ Files []fsObject }
	if e := d.call(sid, "Rename", "rename", url.Values{"path": {arr(p)}, "name": {arr(name)}}, &v); e != nil {
		return e
	}
	if len(v.Files) != 1 {
		return errors.New("DSM 未确认改名")
	}
	if v.Files[0].Code != 0 {
		return fsError(v.Files[0].Code)
	}
	if v.Files[0].Path != path.Join(path.Dir(p), name) {
		return errors.New("DSM 改名回执位置不符")
	}
	return nil
}
func (d dsm) removeOne(sid, p string) error {
	return d.call(sid, "Delete", "delete", url.Values{"path": {arr(p)}, "recursive": {"false"}}, nil)
}
func dsmClient() dsm {
	port, e := strconv.Atoi(strings.TrimSpace(os.Getenv("SYNOHUB_DSM_PORT")))
	if e != nil || port < 1 || port > 65535 {
		port = 5000
	}
	return dsm{fmt.Sprintf("http://127.0.0.1:%d/webapi/entry.cgi", port), &http.Client{Timeout: 40 * time.Second, Transport: &http.Transport{Proxy: nil}, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}}
}
