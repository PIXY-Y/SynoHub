package main

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"mime"
	"mime/multipart"
	"net/http"
	"net/url"
	"path"
	"strconv"
	"strings"
)

// File bytes stay on DSM loopback. Control requests keep their ordinary timeout;
// bulk reads/writes can take longer than a control request on large files.
func (d dsm) bulkClient() *http.Client { c := *d.client; c.Timeout = 0; return &c }
func (d dsm) stream(sid, p string) (io.ReadCloser, error) {
	q := url.Values{"api": {"SYNO.FileStation.Download"}, "method": {"download"}, "version": {"2"}, "mode": {"download"}, "path": {arr(p)}, "_sid": {sid}}
	resp, e := d.bulkClient().PostForm(d.endpoint, q)
	if e != nil {
		return nil, errors.New("读取文件数据失败")
	}
	kind, _, _ := mime.ParseMediaType(resp.Header.Get("Content-Disposition"))
	if resp.StatusCode != http.StatusOK || kind != "attachment" {
		resp.Body.Close()
		return nil, errors.New("DSM 未返回文件数据")
	}
	return resp.Body, nil
}
func (d dsm) digest(sid, p string, size int64) (string, error) {
	in, e := d.stream(sid, p)
	if e != nil {
		return "", e
	}
	defer in.Close()
	h := sha256.New()
	n, e := io.Copy(h, in)
	if e != nil || n != size {
		return "", errors.New("文件读取中断或大小变化")
	}
	return hex.EncodeToString(h.Sum(nil)), nil
}
func (d dsm) mkdir(sid, v string) error {
	var out struct{ Folders []fsObject }
	if e := d.call(sid, "CreateFolder", "create", url.Values{"folder_path": {arr(path.Dir(v))}, "name": {arr(path.Base(v))}, "force_parent": {"false"}}, &out); e != nil {
		return e
	}
	if len(out.Folders) != 1 || out.Folders[0].Code != 0 || out.Folders[0].Path != v {
		return errors.New("DSM 未确认新建目录")
	}
	return nil
}
func (d dsm) put(sid, v, source string, size, mtime int64, replace bool) error {
	var body io.Reader = strings.NewReader("")
	if source != "" && size > 0 {
		in, e := d.stream(sid, source)
		if e != nil {
			return e
		}
		defer in.Close()
		body = in
	}
	var prefix bytes.Buffer
	w := multipart.NewWriter(&prefix)
	fields := [][2]string{{"path", path.Dir(v)}, {"create_parents", "false"}, {"mtime", strconv.FormatInt(mtime*1000, 10)}}
	if replace {
		fields = append(fields, [2]string{"overwrite", "true"})
	}
	for _, kv := range fields {
		if e := w.WriteField(kv[0], kv[1]); e != nil {
			return e
		}
	}
	if _, e := w.CreateFormFile("file", path.Base(v)); e != nil {
		return e
	}
	head := prefix.Len()
	if e := w.Close(); e != nil {
		return e
	}
	raw := prefix.Bytes()
	r, e := http.NewRequest(http.MethodPost, d.endpoint+"?api=SYNO.FileStation.Upload&version=2&method=upload", io.MultiReader(bytes.NewReader(raw[:head]), body, bytes.NewReader(raw[head:])))
	if e != nil {
		return e
	}
	r.AddCookie(&http.Cookie{Name: "id", Value: sid})
	r.ContentLength = int64(len(raw)) + size
	r.Header.Set("Content-Type", w.FormDataContentType())
	resp, e := d.bulkClient().Do(r)
	if e != nil {
		return errors.New("写入还原文件失败")
	}
	defer resp.Body.Close()
	var out struct {
		Success bool
		Error   struct{ Code int }
	}
	if resp.StatusCode != 200 || json.NewDecoder(io.LimitReader(resp.Body, 2<<20)).Decode(&out) != nil {
		return errors.New("DSM 文件写入回执无效")
	}
	if !out.Success {
		return fsError(out.Error.Code)
	}
	return nil
}
