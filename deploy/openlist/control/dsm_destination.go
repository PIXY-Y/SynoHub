package main

import (
	"bytes"
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"mime"
	"mime/multipart"
	"net/http"
	"net/url"
	"os"
	"path"
	"strconv"
)

type destinationError int

func (e destinationError) Error() string {
	switch e {
	case 106, 107, 119:
		return "DSM 登录已过期，请重新登录后重试"
	case 105, 407, 411:
		return "当前 DSM 账号没有目标目录写权限"
	case 414, 1805:
		return "目标已存在，未覆盖原文件"
	}
	return fmt.Sprintf("File Station 操作失败（%d）", int(e))
}
func dsmResult(r io.Reader, out any) error {
	var v struct {
		Success bool
		Error   struct{ Code int }
		Data    json.RawMessage
	}
	if json.NewDecoder(io.LimitReader(r, 8<<20)).Decode(&v) != nil {
		return fail("File Station 回执无效")
	}
	if !v.Success {
		return destinationError(v.Error.Code)
	}
	if out != nil {
		return json.Unmarshal(v.Data, out)
	}
	return nil
}
func oneDSMPath(p string) string { b, _ := json.Marshal([]string{p}); return string(b) }
func (s *control) destAPI(ctx context.Context, sid, api, method string, v url.Values, out any) error {
	r, e := s.sourceRequest(ctx, sid, api, method, v)
	if e != nil {
		return e
	}
	defer r.Body.Close()
	return dsmResult(r.Body, out)
}

type destEntry struct {
	Path       string
	Dir        bool `json:"isdir"`
	Code       int
	Additional struct {
		Size *int64
		Time struct{ Mtime *int64 }
	}
}

func (s *control) destStat(ctx context.Context, sid, p string) (destEntry, error) {
	var v struct{ Files []destEntry }
	e := s.destAPI(ctx, sid, "List", "getinfo", url.Values{"path": {oneDSMPath(p)}, "additional": {`["size","time"]`}}, &v)
	if e != nil {
		return destEntry{}, e
	}
	if len(v.Files) != 1 {
		return destEntry{}, fail("File Station 未确认所选路径")
	}
	f := v.Files[0]
	if f.Code != 0 {
		return destEntry{}, destinationError(f.Code)
	}
	if f.Path != p {
		return destEntry{}, fail("File Station 返回的路径不匹配")
	}
	return f, nil
}
func (s *control) ensureDestDir(ctx context.Context, sid, parent, n string) error {
	p := path.Join(parent, n)
	f, e := s.destStat(ctx, sid, p)
	if e == nil {
		if f.Dir {
			return nil
		}
		return fail("同名目标是文件，未覆盖")
	}
	if !errors.Is(e, destinationError(408)) {
		return e
	}
	var v struct{ Folders []destEntry }
	e = s.destAPI(ctx, sid, "CreateFolder", "create", url.Values{"folder_path": {oneDSMPath(parent)}, "name": {oneDSMPath(n)}}, &v)
	if e == nil && len(v.Folders) == 1 && v.Folders[0].Code == 0 && v.Folders[0].Path == p && v.Folders[0].Dir {
		return nil
	}
	// Concurrent downloads may create the same provider or child directory.
	f, check := s.destStat(ctx, sid, p)
	if check == nil && f.Dir {
		return nil
	}
	if e != nil {
		return e
	}
	if check != nil {
		return check
	}
	return fail("目标不是目录")
}

type cloudEntry struct {
	Name, Sign string
	Dir        bool `json:"is_dir"`
	Size       int64
}

type downloadJournal struct {
	dir   string
	prior []dsmOutput
	phase func(string)
}

func (s *control) runDSMDownload(ctx context.Context, uid int, q request, progress func(done, total int64), created func(dsmOutput) error, journals ...downloadJournal) error {
	if q.Sid == "" || !validName(q.Name) || !validDSMDir(q.Destination) || !clean(q.Dir) || nasPath(q.Dir) {
		return fail("传输目录无效")
	}
	view, e := s.view(uid)
	if e != nil {
		return e
	}
	m, ok := view.mount(q.Dir)
	if !ok || nasPath(q.Dir) {
		return fail("源网盘不属于当前账户")
	}
	src := path.Join(q.Dir, q.Name)
	if e = view.check(src, true, false); e != nil {
		return e
	}
	origin, ok := view.mount(src)
	if !ok || origin.Mount != m.Mount {
		return fail("源跨越另一个挂载")
	}
	folder := map[string]string{"Quark": "夸克网盘", "BaiduNetdisk": "百度网盘", "AliyundriveOpen": "阿里云盘", "115 Open": "115网盘", "WebDav": "WebDAV", "GoogleDrive": "Google Drive", "Onedrive": "OneDrive"}[m.Driver]
	if folder == "" {
		return fail("未知来源网盘类型")
	}
	parent := q.Destination
	if path.Base(parent) != folder {
		if e = s.ensureDestDir(ctx, q.Sid, parent, folder); e != nil {
			return e
		}
		parent = path.Join(parent, folder)
	}
	var root cloudEntry
	if e = s.call("fs/get", obj{"path": src}, &root); e != nil {
		return e
	}
	if root.Name != q.Name {
		return fail("源文件信息不匹配")
	}
	counter := &sourceCounter{total: root.Size, report: progress}
	if root.Dir {
		counter.total = -1
	}
	var journal downloadJournal
	if len(journals) > 0 {
		journal = journals[0]
	}
	progress(0, counter.total)
	var walk func(string, string, cloudEntry) error
	walk = func(p, dst string, item cloudEntry) error {
		if e := ctx.Err(); e != nil {
			return e
		}
		if !validName(item.Name) || path.Base(p) != item.Name {
			return fail("源文件名无效")
		}
		if r, ok := view.mount(p); !ok || r.Mount != m.Mount {
			return fail("源目录跨越挂载")
		}
		if item.Dir {
			if e := s.ensureDestDir(ctx, q.Sid, dst, item.Name); e != nil {
				return e
			}
			next := path.Join(dst, item.Name)
			for page, n := 1, 0; ; page++ {
				var r struct {
					Content []cloudEntry
					Total   int
				}
				if e := s.call("fs/list", obj{"path": p, "page": page, "per_page": 80}, &r); e != nil {
					return e
				}
				for _, c := range r.Content {
					if e := walk(path.Join(p, c.Name), next, c); e != nil {
						return e
					}
				}
				n += len(r.Content)
				if n >= r.Total {
					break
				}
				if len(r.Content) == 0 {
					return fail("源目录分页发生变化，请重试")
				}
			}
			return nil
		}
		if item.Size < 0 {
			return fail("来源网盘没有报告文件长度")
		}
		pOut := path.Join(dst, item.Name)
		for _, receipt := range journal.prior {
			if receipt.Path != pOut {
				continue
			}
			e := s.verifyOutput(ctx, q.Sid, pOut, receipt)
			if errors.Is(e, destinationError(408)) {
				break
			}
			if e != nil {
				return e
			}
			if receipt.Size != item.Size {
				return fail("来源文件大小已变化，保留原下载文件")
			}
			journal.phase("restored_offset")
			counter.report(counter.done.Add(receipt.Size), counter.total)
			return nil
		}
		local := url.URL{Scheme: "http", Host: "localhost", Path: "/p" + p}
		values := url.Values{"force": {"true"}, "d": {"true"}}
		if item.Sign != "" {
			values.Set("sign", item.Sign)
		}
		local.RawQuery = values.Encode()
		req, e := http.NewRequestWithContext(ctx, "GET", local.String(), nil)
		if e != nil {
			return e
		}
		// The OpenList socket proxies provider-specific headers. Never follow an external URL with credentials.
		client := http.Client{Transport: s.upstream.Transport, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
		hash := sha256.New()
		checkpoint := ""
		if journal.dir != "" {
			checkpoint = cloudCheckpoint(journal.dir, p)
			f, e := stageCloudDownload(ctx, &client, local.String(), checkpoint, item.Size, counter, journal.phase)
			if e != nil {
				return e
			}
			journal.phase("writing_dsm")
			e = s.destUpload(ctx, q.Sid, dst, item.Name, item.Size, io.TeeReader(f, hash))
			_ = f.Close()
			if e != nil {
				return e
			}
		} else {
			r, e := client.Do(req)
			if e != nil {
				return fail("网盘读取失败")
			}
			defer r.Body.Close()
			if r.StatusCode != 200 || r.ContentLength >= 0 && r.ContentLength != item.Size {
				return fail("网盘返回的文件长度或响应不正确")
			}
			body := io.TeeReader(io.LimitReader(r.Body, item.Size), io.MultiWriter(hash, counter))
			if e = s.destUpload(ctx, q.Sid, dst, item.Name, item.Size, body); e != nil {
				return e
			}
		}
		f, e := s.destStat(ctx, q.Sid, pOut)
		if e != nil {
			return e
		}
		if f.Dir || f.Additional.Size == nil || *f.Additional.Size != item.Size {
			return fail("File Station 未确认已下载的文件长度")
		}
		if f.Additional.Time.Mtime != nil && *f.Additional.Time.Mtime > 0 {
			if e := created(dsmOutput{Path: pOut, Size: item.Size, Mtime: *f.Additional.Time.Mtime, SHA256: hex.EncodeToString(hash.Sum(nil))}); e != nil {
				return e
			}
		}
		if checkpoint != "" {
			_ = os.Remove(checkpoint)
			_ = os.Remove(checkpoint + ".json")
		}
		return nil // Successfully written, but no verifiable identity: never offer deletion for this file.
	}
	e = walk(src, parent, root)
	if e == nil {
		progress(counter.done.Load(), counter.done.Load())
	}
	return e
}

func (s *control) destUpload(ctx context.Context, sid, folder, name string, size int64, data io.Reader) error {
	return s.fileStationUpload(ctx, sid, folder, name, size, data, false, false)
}
func (s *control) fileStationUpload(ctx context.Context, sid, folder, name string, size int64, data io.Reader, createParents, overwrite bool) error {
	var header bytes.Buffer
	w := multipart.NewWriter(&header)
	routing := url.Values{"api": {"SYNO.FileStation.Upload"}, "version": {"2"}, "method": {"upload"}, "_sid": {sid}}
	for k, v := range routing {
		if e := w.WriteField(k, v[0]); e != nil {
			return e
		}
	}
	// File Station's documented exclusive-create mode omits overwrite (false means skip).
	if e := w.WriteField("path", folder); e != nil {
		return e
	}
	if e := w.WriteField("create_parents", strconv.FormatBool(createParents)); e != nil {
		return e
	}
	if overwrite {
		if e := w.WriteField("overwrite", "true"); e != nil {
			return e
		}
	}
	if _, e := w.CreateFormFile("file", name); e != nil {
		return e
	}
	prefix := header.Len()
	if e := w.Close(); e != nil {
		return e
	}
	bytesAll := header.Bytes()
	u, e := url.Parse(s.authURL)
	if e != nil {
		return fail("File Station 地址无效")
	}
	u.RawQuery = routing.Encode()
	req, e := http.NewRequestWithContext(ctx, "POST", u.String(), io.MultiReader(bytes.NewReader(bytesAll[:prefix]), data, bytes.NewReader(bytesAll[prefix:])))
	if e != nil {
		return fail("File Station 上传请求无效")
	}
	req.Header.Set("Content-Type", w.FormDataContentType())
	req.ContentLength = int64(len(bytesAll)) + size
	client := http.Client{CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	resp, e := client.Do(req)
	if e != nil {
		return fail("File Station 写入中断")
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return fmt.Errorf("File Station 上传返回 HTTP %d", resp.StatusCode)
	}
	return dsmResult(resp.Body, nil)
}
func (s *control) renameResult(ctx context.Context, sid, from, toName string) error {
	var v struct{ Files []destEntry }
	if e := s.destAPI(ctx, sid, "Rename", "rename", url.Values{"path": {oneDSMPath(from)}, "name": {oneDSMPath(toName)}}, &v); e != nil {
		return e
	}
	if len(v.Files) != 1 {
		return fail("重命名回执无效")
	}
	f := v.Files[0]
	if f.Code != 0 {
		return destinationError(f.Code)
	}
	if f.Path != path.Join(path.Dir(from), toName) {
		return fail("重命名回执路径不匹配")
	}
	return nil
}
func (s *control) verifyOutput(ctx context.Context, sid, p string, f dsmOutput) error {
	row, e := s.destStat(ctx, sid, p)
	if e != nil {
		return e
	}
	if row.Dir || row.Additional.Size == nil || *row.Additional.Size != f.Size || row.Additional.Time.Mtime == nil || *row.Additional.Time.Mtime != f.Mtime {
		return fail("文件已变化，保留 NAS 文件")
	}
	r, e := s.sourceRequest(ctx, sid, "Download", "download", url.Values{"path": {p}, "mode": {"download"}})
	if e != nil {
		return e
	}
	defer r.Body.Close()
	disposition, _, _ := mime.ParseMediaType(r.Header.Get("Content-Disposition"))
	if disposition != "attachment" {
		return fail("未能验证 NAS 文件内容，已保留")
	}
	h := sha256.New()
	n, e := io.Copy(h, io.LimitReader(r.Body, f.Size+1))
	if e != nil || n != f.Size || hex.EncodeToString(h.Sum(nil)) != f.SHA256 {
		return fail("文件内容已变化，保留 NAS 文件")
	}
	return nil
}
func (s *control) deleteDSMOutput(ctx context.Context, sid string, f dsmOutput) error {
	if !validDSMDir(f.Path) || path.Dir(f.Path) == "/" || !validName(path.Base(f.Path)) || f.Size < 0 || f.Mtime <= 0 || len(f.SHA256) != 64 {
		return fail("文件下载回执无效")
	}
	if e := s.verifyOutput(ctx, sid, f.Path, f); e != nil {
		if errors.Is(e, destinationError(408)) {
			return nil
		}
		return e
	}
	// File Station lacks conditional delete. Rename first, verify under a unique name, never recursively delete.
	var nonce [16]byte
	if _, e := rand.Read(nonce[:]); e != nil {
		return e
	}
	n := "synohub-delete-" + hex.EncodeToString(nonce[:])
	tmp := path.Join(path.Dir(f.Path), n)
	if e := s.renameResult(ctx, sid, f.Path, n); e != nil {
		return e
	}
	e := s.verifyOutput(ctx, sid, tmp, f)
	if e == nil {
		e = s.destAPI(ctx, sid, "Delete", "delete", url.Values{"path": {oneDSMPath(tmp)}, "recursive": {"false"}}, nil)
	}
	if e == nil {
		return nil
	}
	if restore := s.renameResult(context.WithoutCancel(ctx), sid, tmp, path.Base(f.Path)); restore != nil {
		return fmt.Errorf("%v；原名未恢复，文件保留在 %s", e, tmp)
	}
	return e
}
