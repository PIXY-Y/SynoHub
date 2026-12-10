package main

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"
)

type cloudStamp struct {
	Size      int64
	Validator string
}

func downloadValidator(h http.Header) string {
	if tag := h.Get("ETag"); strings.HasPrefix(tag, "\"") && strings.HasSuffix(tag, "\"") {
		return tag
	}
	last := h.Get("Last-Modified")
	if _, e := http.ParseTime(last); e == nil {
		return last
	}
	return ""
}

// Private per-job files; neither their names nor their contents are served to the phone.
func cloudCheckpoint(dir, source string) string {
	sum := sha256.Sum256([]byte(source))
	return filepath.Join(dir, hex.EncodeToString(sum[:])+".part")
}

func hasCloudCheckpoint(dir string) bool {
	files, _ := os.ReadDir(dir)
	for _, f := range files {
		if !strings.HasSuffix(f.Name(), ".part") {
			continue
		}
		if info, e := f.Info(); e != nil || info.Size() == 0 || !info.Mode().IsRegular() {
			continue
		}
		var stamp cloudStamp
		b, e := os.ReadFile(filepath.Join(dir, f.Name()+".json"))
		if e == nil && json.Unmarshal(b, &stamp) == nil && stamp.Size > 0 && stamp.Validator != "" {
			return true
		}
	}
	return false
}

func stageCloudDownload(ctx context.Context, client *http.Client, rawURL, file string, size int64, counter *sourceCounter, phase func(string)) (*os.File, error) {
	if e := os.MkdirAll(filepath.Dir(file), 0700); e != nil {
		return nil, e
	}
	var stamp cloudStamp
	meta, _ := os.ReadFile(file + ".json")
	info, _ := os.Stat(file)
	offset := int64(0)
	if size > 0 && info != nil && info.Mode().IsRegular() && info.Size() <= size &&
		json.Unmarshal(meta, &stamp) == nil && stamp.Size == size && stamp.Validator != "" {
		offset = info.Size()
		if offset == size {
			offset--
		} // verify even a fully cached file with a conditional Range
	}
	fetch := func(start int64) (*http.Response, error) {
		req, e := http.NewRequestWithContext(ctx, "GET", rawURL, nil)
		if e != nil {
			return nil, e
		}
		req.Header.Set("Accept-Encoding", "identity")
		if start > 0 {
			req.Header.Set("Range", fmt.Sprintf("bytes=%d-", start))
			req.Header.Set("If-Range", stamp.Validator)
		}
		return client.Do(req)
	}
	r, e := fetch(offset)
	if e != nil {
		return nil, fail("网盘读取中断，可以重试")
	}
	if offset > 0 {
		want := fmt.Sprintf("bytes %d-%d/%d", offset, size-1, size)
		switch {
		case r.StatusCode == http.StatusPartialContent && r.Header.Get("Content-Range") == want &&
			downloadValidator(r.Header) == stamp.Validator:
			// verified exact continuation of the saved representation
		case r.StatusCode == http.StatusOK:
			offset = 0 // If-Range failed or provider ignored Range: this is a complete representation.
		case r.StatusCode == http.StatusPartialContent || r.StatusCode == http.StatusRequestedRangeNotSatisfiable:
			r.Body.Close()
			offset = 0
			r, e = fetch(0)
			if e != nil {
				return nil, fail("网盘读取中断，可以重试")
			}
		default:
			r.Body.Close()
			return nil, fmt.Errorf("网盘读取返回 HTTP %d", r.StatusCode)
		}
	}
	defer r.Body.Close()
	if offset == 0 && r.StatusCode != http.StatusOK || r.ContentLength >= 0 && r.ContentLength != size-offset ||
		r.Header.Get("Content-Encoding") != "" && r.Header.Get("Content-Encoding") != "identity" {
		return nil, fail("网盘返回的文件长度或响应不正确")
	}
	f, e := os.OpenFile(file, os.O_RDWR|os.O_CREATE, 0600)
	if e != nil {
		return nil, e
	}
	keepOpen := false
	defer func() {
		if !keepOpen {
			f.Close()
		}
	}()
	if e = f.Truncate(offset); e != nil {
		return nil, e
	}
	if _, e = f.Seek(offset, io.SeekStart); e != nil {
		return nil, e
	}
	next, _ := json.Marshal(cloudStamp{Size: size, Validator: downloadValidator(r.Header)})
	if e = os.WriteFile(file+".json", next, 0600); e != nil {
		return nil, e
	}
	base := counter.done.Add(offset)
	phase("restored_offset")
	counter.report(base, counter.total)
	phase("receiving_cloud")
	counter.last = time.Now()
	// Write the private file first so progress reflects bytes actually retained.
	if n, e := io.CopyN(io.MultiWriter(f, counter), r.Body, size-offset); e != nil || n != size-offset {
		_ = f.Sync()
		return nil, fail("网盘读取中断，可以重试")
	}
	if e = f.Sync(); e != nil {
		return nil, e
	}
	counter.report(counter.done.Load(), counter.total)
	if _, e = f.Seek(0, io.SeekStart); e != nil {
		return nil, e
	}
	keepOpen = true
	return f, nil
}
