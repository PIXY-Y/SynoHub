package main

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"mime"
	"net/http"
	"net/url"
	"path"
	"strconv"
	"strings"
	"sync/atomic"
	"time"
)

type dsmSourceFile struct {
	Name, Path string
	Dir        bool `json:"isdir"`
	Code       int
	Additional struct{ Size *int64 }
}

// Read via File Station as the submitting DSM user, never via a filesystem path.
// POST keeps the DSM SID out of URLs; neither peer is chosen by the caller.
func (s *control) sourceRequest(ctx context.Context, sid, api, method string, fields url.Values) (*http.Response, error) {
	fields.Set("api", "SYNO.FileStation."+api)
	if fields.Get("version") == "" {
		fields.Set("version", "2")
	}
	fields.Set("method", method)
	fields.Set("_sid", sid)
	r, e := http.NewRequestWithContext(ctx, "POST", s.authURL, strings.NewReader(fields.Encode()))
	if e != nil {
		return nil, fail("File Station 地址无效")
	}
	r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	c := &http.Client{CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	resp, e := c.Do(r)
	if e != nil {
		return nil, fail("File Station 读取请求失败")
	}
	if resp.StatusCode != http.StatusOK {
		resp.Body.Close()
		return nil, fmt.Errorf("File Station 返回 HTTP %d", resp.StatusCode)
	}
	return resp, nil
}

func (s *control) sourcePage(ctx context.Context, sid, method string, fields url.Values) ([]dsmSourceFile, int, error) {
	fields.Set("additional", `["size"]`)
	resp, e := s.sourceRequest(ctx, sid, "List", method, fields)
	if e != nil {
		return nil, 0, e
	}
	defer resp.Body.Close()
	var envelope struct {
		Success bool
		Error   struct{ Code int }
		Data    struct {
			Files []dsmSourceFile
			Total int
		}
	}
	if e = json.NewDecoder(io.LimitReader(resp.Body, 4<<20)).Decode(&envelope); e != nil {
		return nil, 0, fail("File Station 没有返回有效的文件列表")
	}
	if !envelope.Success {
		return nil, 0, fmt.Errorf("File Station 读取目录失败（%d）", envelope.Error.Code)
	}
	return envelope.Data.Files, envelope.Data.Total, nil
}

type sourceCounter struct {
	done   atomic.Int64
	total  int64
	last   time.Time
	report func(int64, int64)
}

func (c *sourceCounter) Write(b []byte) (int, error) {
	done := c.done.Add(int64(len(b)))
	if time.Since(c.last) >= 250*time.Millisecond {
		c.report(done, c.total)
		c.last = time.Now()
	}
	return len(b), nil
}

func (s *control) runDSMUpload(ctx context.Context, uid int, q request, progress func(done, total int64)) error {
	if !clean(q.Dir) || !strings.HasPrefix(q.Dir, "/") || q.Dir == "/" || !validName(q.Name) || q.Sid == "" || nasPath(q.Destination) {
		return fail("请选择 File Station 中的源文件和已挂载网盘目标目录")
	}
	v, e := s.view(uid)
	if e != nil {
		return e
	}
	if e = v.check(q.Destination, false, false); e != nil {
		return e
	}
	base, _ := v.mount(q.Destination)
	targetAllowed := func(dest string) error {
		if e := v.check(dest, true, true); e != nil {
			return e
		}
		if m, ok := v.mount(dest); !ok || m.Mount != base.Mount {
			return fail("目标跨越另一个网盘挂载")
		}
		return nil
	}
	src := path.Join(q.Dir, q.Name)
	encoded, _ := json.Marshal([]string{src})
	rows, _, e := s.sourcePage(ctx, q.Sid, "getinfo", url.Values{"path": {string(encoded)}})
	if e != nil {
		return e
	}
	if len(rows) != 1 || rows[0].Code != 0 || rows[0].Path != src || rows[0].Name != q.Name {
		return fail("所选文件不存在或当前账号没有读取权限")
	}
	p, e := s.worker(uid)
	if e != nil {
		return e
	}
	token, e := s.loginWorker(p)
	if e != nil {
		return e
	}
	c := sourceCounter{total: -1, report: progress}
	if n := rows[0].Additional.Size; !rows[0].Dir && n != nil && *n >= 0 {
		c.total = *n
	}
	c.report(0, c.total)
	var walk func(dsmSourceFile, string) error
	walk = func(f dsmSourceFile, parent string) error {
		if e := ctx.Err(); e != nil {
			return e
		}
		if !validName(f.Name) || f.Code != 0 {
			return fail("源文件名称或权限无效")
		}
		dst := path.Join(parent, f.Name)
		if e := targetAllowed(dst); e != nil {
			return e
		}
		if !f.Dir {
			return s.uploadSourceFile(ctx, q.Sid, token, f, dst, &c)
		}
		if e := s.callAs(token, "fs/mkdir", obj{"path": dst}, nil); e != nil {
			return e
		}
		for offset := 0; ; {
			files, total, e := s.sourcePage(ctx, q.Sid, "list", url.Values{"folder_path": {f.Path}, "offset": {strconv.Itoa(offset)}, "limit": {"100"}, "sort_by": {"name"}, "sort_direction": {"asc"}})
			if e != nil {
				return e
			}
			for _, child := range files {
				if child.Path != path.Join(f.Path, child.Name) {
					return fail("File Station 返回了不属于所选目录的项目")
				}
				if e := walk(child, dst); e != nil {
					return e
				}
			}
			offset += len(files)
			if offset >= total {
				break
			}
			if len(files) == 0 {
				return fail("源目录在读取过程中发生变化，请重试")
			}
		}
		return nil
	}
	if e = walk(rows[0], q.Destination); e != nil {
		return e
	}
	done := c.done.Load()
	c.report(done, done)
	return nil
}

func (s *control) uploadSourceFile(ctx context.Context, sid, token string, f dsmSourceFile, dst string, count *sourceCounter) error {
	encoded, _ := json.Marshal([]string{f.Path})
	resp, e := s.sourceRequest(ctx, sid, "Download", "download", url.Values{"path": {string(encoded)}, "mode": {"download"}})
	if e != nil {
		return e
	}
	defer resp.Body.Close()
	// DSM reports JSON errors with HTTP 200. An actual JSON file, like any other
	// file requested in download mode, is returned as an attachment.
	disposition, _, _ := mime.ParseMediaType(resp.Header.Get("Content-Disposition"))
	if !strings.EqualFold(disposition, "attachment") {
		return fail("File Station 未返回下载文件，请检查读取权限与登录状态")
	}
	size := resp.ContentLength
	if f.Additional.Size != nil && *f.Additional.Size >= 0 {
		if size >= 0 && size != *f.Additional.Size {
			return fail("源文件大小已变化，请重新上传")
		}
		size = *f.Additional.Size
	}
	// Reading the request into the localhost OpenList buffer is not cloud progress.
	sent := &byteCounter{}
	r, e := http.NewRequestWithContext(ctx, "PUT", "http://localhost/api/fs/put", io.TeeReader(resp.Body, sent))
	if e != nil {
		return e
	}
	r.ContentLength = size
	if size == 0 {
		r.Body = http.NoBody
	}
	r.Header.Set("Authorization", token)
	r.Header.Set("File-Path", url.PathEscape(dst))
	r.Header.Set("Overwrite", "false")
	c := *s.upstream
	c.Timeout = 0
	c.CheckRedirect = func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }
	out, e := c.Do(r)
	if e != nil {
		return fail("向网盘发送文件失败")
	}
	defer out.Body.Close()
	var reply struct {
		Code    int
		Message string
	}
	if out.StatusCode != 200 || json.NewDecoder(io.LimitReader(out.Body, 1<<20)).Decode(&reply) != nil {
		return fail("网盘上传响应无效")
	}
	if reply.Code != 200 {
		if reply.Message == "file exists" {
			return fail("网盘目标已存在同名文件，未覆盖")
		}
		return fmt.Errorf("网盘未确认上传成功（%d）", reply.Code)
	}
	if size >= 0 && sent.Load() != size {
		return fail("上传文件长度不符")
	}
	count.report(count.done.Add(sent.Load()), count.total)
	return nil
}

type byteCounter struct{ atomic.Int64 }

func (c *byteCounter) Write(b []byte) (int, error) { c.Add(int64(len(b))); return len(b), nil }
