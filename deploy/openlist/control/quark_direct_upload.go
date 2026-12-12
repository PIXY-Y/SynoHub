package main

import (
	"bytes"
	"context"
	"crypto/md5"
	"crypto/sha1"
	"crypto/tls"
	"encoding"
	"encoding/base64"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"encoding/xml"
	"errors"
	"fmt"
	"hash"
	"html"
	"io"
	"mime"
	"net"
	"net/http"
	"net/url"
	"path"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

const (
	quarkDefaultAPIBase = "https://drive.quark.cn/1/clouddrive"
	quarkWebReferer     = "https://pan.quark.cn"
	quarkOSSReferer     = "https://pan.quark.cn/"
	quarkUserAgent      = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) quark-cloud-drive/2.5.20 Chrome/100.0.4896.160 Electron/18.3.5.4-b478491100 Safari/537.36 Channel/pckk_other_ch"
	quarkOSSUserAgent   = "aliyun-sdk-js/1.0.0 Chrome 145.0.0.0 on Windows 10 64-bit"
	quarkDefaultPart    = 4 << 20
	quarkMaxParallelMem = 96 << 20
)

type quarkAddition struct {
	Cookie       string `json:"cookie"`
	RootFolderID string `json:"root_folder_id"`
}

func quarkStorageCredentials(r storage) (cookie, rootFid string, ok bool) {
	if r.Driver != "Quark" {
		return "", "", false
	}
	var add quarkAddition
	if json.Unmarshal([]byte(r.Addition), &add) != nil {
		return "", "", false
	}
	cookie = strings.TrimSpace(add.Cookie)
	if cookie == "" {
		return "", "", false
	}
	rootFid = strings.TrimSpace(add.RootFolderID)
	if rootFid == "" {
		rootFid = "0"
	}
	return cookie, rootFid, true
}

type quarkClient struct {
	mu        sync.Mutex
	cookie    string
	apiBase   string
	ossBase   string
	http      *http.Client
	closeIdle func()
}

func (s *control) newQuarkClient(cookie string) *quarkClient {
	tr := s.identityTransport
	var closeIdle func()
	if tr == nil {
		// Force HTTP/1.1 multi-connection transport so parallel workers open independent TCP streams.
		ht := &http.Transport{
			Proxy:                 http.ProxyFromEnvironment,
			DialContext:           (&net.Dialer{Timeout: 30 * time.Second, KeepAlive: 30 * time.Second}).DialContext,
			MaxIdleConns:          16,
			MaxIdleConnsPerHost:   12,
			IdleConnTimeout:       90 * time.Second,
			TLSHandshakeTimeout:   15 * time.Second,
			ExpectContinueTimeout: 2 * time.Second,
			WriteBufferSize:       64 << 10,
			ForceAttemptHTTP2:     false,
			TLSNextProto:          make(map[string]func(authority string, c *tls.Conn) http.RoundTripper),
		}
		tr = ht
		closeIdle = ht.CloseIdleConnections
	}
	apiBase := strings.TrimRight(s.quarkAPIBase, "/")
	if apiBase == "" {
		apiBase = quarkDefaultAPIBase
	}
	return &quarkClient{
		cookie:    cookie,
		apiBase:   apiBase,
		ossBase:   strings.TrimRight(s.quarkOSSBase, "/"),
		http:      &http.Client{Transport: tr},
		closeIdle: closeIdle,
	}
}

func (c *quarkClient) close() {
	if c != nil && c.closeIdle != nil {
		c.closeIdle()
	}
}

func (c *quarkClient) getCookie() string {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.cookie
}

func (c *quarkClient) updatePuus(resp *http.Response) {
	if resp == nil {
		return
	}
	for _, ck := range resp.Cookies() {
		if ck.Name != "__puus" || ck.Value == "" {
			continue
		}
		c.mu.Lock()
		c.cookie = replaceCookiePair(c.cookie, "__puus", ck.Value)
		c.mu.Unlock()
	}
}

func replaceCookiePair(raw, name, value string) string {
	parts := strings.Split(raw, ";")
	out := make([]string, 0, len(parts)+1)
	found := false
	for _, p := range parts {
		trimmed := strings.TrimSpace(p)
		if trimmed == "" {
			continue
		}
		eq := strings.IndexByte(trimmed, '=')
		if eq > 0 && strings.TrimSpace(trimmed[:eq]) == name {
			if !found {
				out = append(out, name+"="+value)
				found = true
			}
			continue
		}
		out = append(out, trimmed)
	}
	if !found {
		out = append(out, name+"="+value)
	}
	return strings.Join(out, "; ")
}

type quarkRespHeader struct {
	Status  int    `json:"status"`
	Code    int    `json:"code"`
	Message string `json:"message"`
}

func (c *quarkClient) doJSON(ctx context.Context, method, pathname string, query url.Values, body any, out any) error {
	u, err := url.Parse(c.apiBase + pathname)
	if err != nil {
		return err
	}
	q := u.Query()
	for k, vs := range query {
		for _, v := range vs {
			q.Set(k, v)
		}
	}
	q.Set("pr", "ucpro")
	q.Set("fr", "pc")
	u.RawQuery = q.Encode()

	var rd io.Reader
	if body != nil {
		raw, err := json.Marshal(body)
		if err != nil {
			return err
		}
		rd = bytes.NewReader(raw)
	}
	req, err := http.NewRequestWithContext(ctx, method, u.String(), rd)
	if err != nil {
		return err
	}
	req.Header.Set("Cookie", c.getCookie())
	req.Header.Set("Accept", "application/json, text/plain, */*")
	req.Header.Set("Referer", quarkWebReferer)
	req.Header.Set("User-Agent", quarkUserAgent)
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}

	resp, err := c.http.Do(req)
	if err != nil {
		return fmt.Errorf("夸克网盘请求失败：%w", err)
	}
	defer resp.Body.Close()
	c.updatePuus(resp)

	rawBody, err := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	if err != nil {
		return fmt.Errorf("读取夸克网盘响应失败：%w", err)
	}
	var hdr quarkRespHeader
	if len(rawBody) > 0 && json.Unmarshal(rawBody, &hdr) == nil {
		if hdr.Status >= 400 || hdr.Code != 0 {
			msg := strings.TrimSpace(hdr.Message)
			if msg == "" {
				msg = fmt.Sprintf("status=%d code=%d", hdr.Status, hdr.Code)
			}
			return fmt.Errorf("夸克网盘接口错误：%s", msg)
		}
	}
	if resp.StatusCode >= 400 {
		return fmt.Errorf("夸克网盘返回 HTTP %d", resp.StatusCode)
	}
	if out != nil && len(rawBody) > 0 {
		if err := json.Unmarshal(rawBody, out); err != nil {
			return fmt.Errorf("解析夸克网盘响应失败：%w", err)
		}
	}
	return nil
}

type quarkFileItem struct {
	Fid      string `json:"fid"`
	FileName string `json:"file_name"`
	File     bool   `json:"file"`
}

func (c *quarkClient) listFolder(ctx context.Context, fid string) ([]quarkFileItem, error) {
	const pageSize = 100
	var out []quarkFileItem
	for page := 1; ; page++ {
		q := url.Values{
			"pdir_fid":             {fid},
			"_size":                {strconv.Itoa(pageSize)},
			"_page":                {strconv.Itoa(page)},
			"_fetch_total":         {"1"},
			"fetch_all_file":       {"1"},
			"fetch_risk_file_name": {"1"},
		}
		var resp struct {
			Data struct {
				List []quarkFileItem `json:"list"`
			} `json:"data"`
			Metadata struct {
				Total int `json:"_total"`
			} `json:"metadata"`
		}
		if err := c.doJSON(ctx, http.MethodGet, "/file/sort", q, nil, &resp); err != nil {
			return nil, err
		}
		for i := range resp.Data.List {
			resp.Data.List[i].FileName = html.UnescapeString(resp.Data.List[i].FileName)
		}
		out = append(out, resp.Data.List...)
		if page*pageSize >= resp.Metadata.Total || len(resp.Data.List) == 0 {
			break
		}
	}
	return out, nil
}

func (c *quarkClient) resolveParentAndCheckDuplicate(ctx context.Context, rootFid, relPath string) (string, error) {
	trimmed := strings.Trim(relPath, "/")
	if trimmed == "" {
		return "", fail("夸克网盘目标路径无效")
	}
	segs := strings.Split(trimmed, "/")
	targetName := segs[len(segs)-1]
	dirSegs := segs[:len(segs)-1]

	fid := rootFid
	if fid == "" {
		fid = "0"
	}
	for _, seg := range dirSegs {
		var found string
		for attempt := 0; attempt < 2; attempt++ {
			items, err := c.listFolder(ctx, fid)
			if err != nil {
				return "", err
			}
			for _, item := range items {
				if !item.File && item.FileName == seg {
					found = item.Fid
					break
				}
			}
			if found != "" || attempt == 1 {
				break
			}
			select {
			case <-ctx.Done():
				return "", ctx.Err()
			case <-time.After(200 * time.Millisecond):
			}
		}
		if found == "" {
			return "", fmt.Errorf("夸克网盘目标目录不存在：%s", seg)
		}
		fid = found
	}

	items, err := c.listFolder(ctx, fid)
	if err != nil {
		return "", err
	}
	for _, item := range items {
		if item.FileName == targetName {
			return "", fail("网盘目标已存在同名文件，未覆盖")
		}
	}
	return fid, nil
}

type quarkUpPreResp struct {
	Data struct {
		TaskId     string          `json:"task_id"`
		Finish     bool            `json:"finish"`
		UploadId   string          `json:"upload_id"`
		ObjKey     string          `json:"obj_key"`
		UploadUrl  string          `json:"upload_url"`
		Bucket     string          `json:"bucket"`
		Callback   json.RawMessage `json:"callback"`
		FormatType string          `json:"format_type"`
		AuthInfo   json.RawMessage `json:"auth_info"`
	} `json:"data"`
	Metadata struct {
		PartThread int `json:"part_thread"`
		PartSize   int `json:"part_size"`
	} `json:"metadata"`
}

func (c *quarkClient) upPre(ctx context.Context, fileName, mimeType, parentFid string, size int64) (quarkUpPreResp, error) {
	now := time.Now().UnixMilli()
	body := obj{
		"ccp_hash_update": true,
		"parallel_upload": true,
		"dir_name":        "",
		"file_name":       fileName,
		"format_type":     mimeType,
		"l_created_at":    now,
		"l_updated_at":    now,
		"pdir_fid":        parentFid,
		"size":            size,
	}
	var resp quarkUpPreResp
	err := c.doJSON(ctx, http.MethodPost, "/file/upload/pre", nil, body, &resp)
	return resp, err
}

func (c *quarkClient) upHash(ctx context.Context, md5Hex, sha1Hex, taskID string) (bool, error) {
	body := obj{
		"md5":     md5Hex,
		"sha1":    sha1Hex,
		"task_id": taskID,
	}
	var resp struct {
		Data struct {
			Finish bool `json:"finish"`
		} `json:"data"`
	}
	err := c.doJSON(ctx, http.MethodPost, "/file/update/hash", nil, body, &resp)
	return resp.Data.Finish, err
}

func (c *quarkClient) upAuth(ctx context.Context, taskID string, authInfo json.RawMessage, authMeta string) (string, error) {
	var ai any = ""
	if trimmed := bytes.TrimSpace(authInfo); len(trimmed) > 0 {
		ai = json.RawMessage(trimmed)
	}
	body := obj{
		"auth_info": ai,
		"auth_meta": authMeta,
		"task_id":   taskID,
	}
	var resp struct {
		Data struct {
			AuthKey string `json:"auth_key"`
		} `json:"data"`
	}
	if err := c.doJSON(ctx, http.MethodPost, "/file/upload/auth", nil, body, &resp); err != nil {
		return "", err
	}
	if resp.Data.AuthKey == "" {
		return "", fail("夸克网盘未返回上传签名")
	}
	return resp.Data.AuthKey, nil
}

func (c *quarkClient) ossObjectURL(pre quarkUpPreResp) (string, error) {
	key := strings.TrimLeft(pre.Data.ObjKey, "/")
	if c.ossBase != "" {
		return c.ossBase + "/" + key, nil
	}
	host := strings.TrimPrefix(strings.TrimPrefix(pre.Data.UploadUrl, "https://"), "http://")
	host = strings.TrimRight(host, "/")
	if pre.Data.Bucket == "" || host == "" || key == "" {
		return "", fail("夸克网盘未返回有效的上传地址")
	}
	return fmt.Sprintf("https://%s.%s/%s", pre.Data.Bucket, host, key), nil
}

type quarkHashCtx struct {
	HashType string `json:"hash_type"`
	H0       string `json:"h0"`
	H1       string `json:"h1"`
	H2       string `json:"h2"`
	H3       string `json:"h3"`
	H4       string `json:"h4"`
	Nl       string `json:"Nl"`
	Nh       string `json:"Nh"`
	Data     string `json:"data"`
	Num      string `json:"num"`
}

func hashCtxFromSHA1Binary(state []byte) (*quarkHashCtx, error) {
	if len(state) < 96 {
		return nil, fmt.Errorf("无效的 SHA-1 内部状态长度：%d", len(state))
	}
	h0 := binary.BigEndian.Uint32(state[4:8])
	h1 := binary.BigEndian.Uint32(state[8:12])
	h2 := binary.BigEndian.Uint32(state[12:16])
	h3 := binary.BigEndian.Uint32(state[16:20])
	h4 := binary.BigEndian.Uint32(state[20:24])
	totalBytes := binary.BigEndian.Uint64(state[len(state)-8:])
	totalBits := totalBytes * 8
	nl := uint32(totalBits & 0xFFFFFFFF)
	nh := uint32(totalBits >> 32)
	return &quarkHashCtx{
		HashType: "sha1",
		H0:       strconv.FormatUint(uint64(h0), 10),
		H1:       strconv.FormatUint(uint64(h1), 10),
		H2:       strconv.FormatUint(uint64(h2), 10),
		H3:       strconv.FormatUint(uint64(h3), 10),
		H4:       strconv.FormatUint(uint64(h4), 10),
		Nl:       strconv.FormatUint(uint64(nl), 10),
		Nh:       strconv.FormatUint(uint64(nh), 10),
		Data:     "",
		Num:      "0",
	}, nil
}

func snapshotSHA1HashCtx(h hash.Hash) (*quarkHashCtx, error) {
	marshaler, ok := h.(encoding.BinaryMarshaler)
	if !ok {
		return nil, fail("SHA-1 哈希器不支持状态导出")
	}
	state, err := marshaler.MarshalBinary()
	if err != nil {
		return nil, fmt.Errorf("导出 SHA-1 哈希状态失败：%w", err)
	}
	return hashCtxFromSHA1Binary(state)
}

func encodeQuarkHashCtx(hctx *quarkHashCtx) (string, error) {
	if hctx == nil {
		return "", nil
	}
	raw, err := json.Marshal(hctx)
	if err != nil {
		return "", err
	}
	return base64.StdEncoding.EncodeToString(raw), nil
}

type quarkHTTPError struct {
	statusCode int
	msg        string
}

func (e *quarkHTTPError) Error() string { return e.msg }

func isQuarkRetryableErr(err error) bool {
	if err == nil || errors.Is(err, context.Canceled) {
		return false
	}
	if errors.Is(err, context.DeadlineExceeded) || errors.Is(err, io.EOF) || errors.Is(err, io.ErrUnexpectedEOF) {
		return true
	}
	var netErr net.Error
	if errors.As(err, &netErr) {
		return true
	}
	var httpErr *quarkHTTPError
	if errors.As(err, &httpErr) {
		return httpErr.statusCode == http.StatusTooManyRequests ||
			httpErr.statusCode == http.StatusRequestTimeout ||
			httpErr.statusCode >= 500
	}
	s := strings.ToLower(err.Error())
	for _, pat := range []string{"eof", "connection reset", "connection refused", "broken pipe", "timeout", "timed out", "closed network connection"} {
		if strings.Contains(s, pat) {
			return true
		}
	}
	return false
}

func (c *quarkClient) upPart(ctx context.Context, pre quarkUpPreResp, mimeType string, partNumber int, hashCtx *quarkHashCtx, body io.Reader, partLen int64) (string, error) {
	timeStr := time.Now().UTC().Format(http.TimeFormat)
	var metaBuf strings.Builder
	fmt.Fprintf(&metaBuf, "PUT\n\n%s\n%s\n", mimeType, timeStr)
	var hashCtxStr string
	if partNumber >= 2 && hashCtx != nil {
		var herr error
		hashCtxStr, herr = encodeQuarkHashCtx(hashCtx)
		if herr != nil {
			return "", herr
		}
		fmt.Fprintf(&metaBuf, "X-Oss-Hash-Ctx:%s\n", hashCtxStr)
	}
	fmt.Fprintf(&metaBuf, "x-oss-date:%s\nx-oss-user-agent:%s\n/%s/%s?partNumber=%d&uploadId=%s",
		timeStr, quarkOSSUserAgent,
		pre.Data.Bucket, pre.Data.ObjKey, partNumber, pre.Data.UploadId,
	)
	authKey, err := c.upAuth(ctx, pre.Data.TaskId, pre.Data.AuthInfo, metaBuf.String())
	if err != nil {
		return "", err
	}
	uStr, err := c.ossObjectURL(pre)
	if err != nil {
		return "", err
	}
	u, err := url.Parse(uStr)
	if err != nil {
		return "", err
	}
	q := u.Query()
	q.Set("partNumber", strconv.Itoa(partNumber))
	q.Set("uploadId", pre.Data.UploadId)
	u.RawQuery = q.Encode()

	req, err := http.NewRequestWithContext(ctx, http.MethodPut, u.String(), body)
	if err != nil {
		return "", err
	}
	req.ContentLength = partLen
	req.Header.Set("Authorization", authKey)
	req.Header.Set("Content-Type", mimeType)
	req.Header.Set("Referer", quarkOSSReferer)
	req.Header.Set("x-oss-date", timeStr)
	req.Header.Set("x-oss-user-agent", quarkOSSUserAgent)
	if hashCtxStr != "" {
		req.Header.Set("X-Oss-Hash-Ctx", hashCtxStr)
	}

	resp, err := c.http.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		raw, _ := io.ReadAll(io.LimitReader(resp.Body, 4096))
		bodyStr := strings.TrimSpace(string(raw))
		if resp.StatusCode == http.StatusConflict && strings.Contains(bodyStr, "PartAlreadyExist") {
			var ossErr struct {
				PartEtag string `xml:"PartEtag"`
			}
			if xml.Unmarshal(raw, &ossErr) == nil && strings.TrimSpace(ossErr.PartEtag) != "" {
				return strings.TrimSpace(ossErr.PartEtag), nil
			}
		}
		return "", &quarkHTTPError{
			statusCode: resp.StatusCode,
			msg:        fmt.Sprintf("夸克 OSS 分片上传失败（%d）：%s", resp.StatusCode, bodyStr),
		}
	}
	etag := resp.Header.Get("Etag")
	if etag == "" {
		return "", fail("夸克 OSS 未返回分片 ETag")
	}
	return etag, nil
}

func (c *quarkClient) upCommit(ctx context.Context, pre quarkUpPreResp, etags []string) error {
	var xmlBuf strings.Builder
	xmlBuf.WriteString("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<CompleteMultipartUpload>\n")
	for i, tag := range etags {
		xmlBuf.WriteString(fmt.Sprintf("<Part>\n<PartNumber>%d</PartNumber>\n<ETag>%s</ETag>\n</Part>\n", i+1, tag))
	}
	xmlBuf.WriteString("</CompleteMultipartUpload>")
	xmlBody := xmlBuf.String()

	sum := md5.Sum([]byte(xmlBody))
	contentMD5 := base64.StdEncoding.EncodeToString(sum[:])

	var cbCompact bytes.Buffer
	if len(bytes.TrimSpace(pre.Data.Callback)) > 0 {
		if err := json.Compact(&cbCompact, pre.Data.Callback); err != nil {
			cbCompact.Write(pre.Data.Callback)
		}
	} else {
		cbCompact.WriteString("{}")
	}
	callbackBase64 := base64.StdEncoding.EncodeToString(cbCompact.Bytes())

	timeStr := time.Now().UTC().Format(http.TimeFormat)
	authMeta := fmt.Sprintf(
		"POST\n%s\napplication/xml\n%s\nx-oss-callback:%s\nx-oss-date:%s\nx-oss-user-agent:%s\n/%s/%s?uploadId=%s",
		contentMD5, timeStr, callbackBase64, timeStr, quarkOSSUserAgent,
		pre.Data.Bucket, pre.Data.ObjKey, pre.Data.UploadId,
	)
	authKey, err := c.upAuth(ctx, pre.Data.TaskId, pre.Data.AuthInfo, authMeta)
	if err != nil {
		return err
	}
	uStr, err := c.ossObjectURL(pre)
	if err != nil {
		return err
	}
	u, err := url.Parse(uStr)
	if err != nil {
		return err
	}
	q := u.Query()
	q.Set("uploadId", pre.Data.UploadId)
	u.RawQuery = q.Encode()

	req, err := http.NewRequestWithContext(ctx, http.MethodPost, u.String(), strings.NewReader(xmlBody))
	if err != nil {
		return err
	}
	req.ContentLength = int64(len(xmlBody))
	req.Header.Set("Authorization", authKey)
	req.Header.Set("Content-MD5", contentMD5)
	req.Header.Set("Content-Type", "application/xml")
	req.Header.Set("Referer", quarkOSSReferer)
	req.Header.Set("x-oss-callback", callbackBase64)
	req.Header.Set("x-oss-date", timeStr)
	req.Header.Set("x-oss-user-agent", quarkOSSUserAgent)

	resp, err := c.http.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		raw, _ := io.ReadAll(io.LimitReader(resp.Body, 4096))
		return fmt.Errorf("夸克 OSS 合并分片失败（%d）：%s", resp.StatusCode, strings.TrimSpace(string(raw)))
	}
	return nil
}

func (c *quarkClient) upFinish(ctx context.Context, pre quarkUpPreResp) error {
	body := obj{
		"obj_key": pre.Data.ObjKey,
		"task_id": pre.Data.TaskId,
	}
	return c.doJSON(ctx, http.MethodPost, "/file/upload/finish", nil, body, nil)
}

type livePartReader struct {
	rd          io.Reader
	attemptSent *int64
	liveBytes   *atomic.Int64
	baseDone    int64
	fileSize    int64
	count       *sourceCounter
	lastNano    *atomic.Int64
}

func (l *livePartReader) Read(p []byte) (int, error) {
	n, err := l.rd.Read(p)
	if n > 0 {
		*l.attemptSent += int64(n)
		l.liveBytes.Add(int64(n))
		now := time.Now().UnixNano()
		prev := l.lastNano.Load()
		if now-prev >= int64(250*time.Millisecond) && l.lastNano.CompareAndSwap(prev, now) {
			shown := l.liveBytes.Load()
			if l.fileSize > 0 && shown >= l.fileSize {
				shown = l.fileSize - 1
			}
			if shown < 0 {
				shown = 0
			}
			l.count.report(l.baseDone+shown, l.count.total)
		}
	}
	return n, err
}

type quarkPartJob struct {
	partIdx int
	data    []byte
	hashCtx *quarkHashCtx
}

func (s *control) uploadSourceFileQuarkDirect(
	ctx context.Context,
	sid, token string,
	mount storage,
	cookie, rootFid string,
	f dsmSourceFile,
	dst string,
	count *sourceCounter,
	hooks uploadHooks,
) error {
	relPath := strings.TrimPrefix(dst, mount.Mount)
	qc := s.newQuarkClient(cookie)
	defer qc.close()
	parentFid, err := qc.resolveParentAndCheckDuplicate(ctx, rootFid, relPath)
	if err != nil {
		return err
	}

	// Pass 1: stream from File Station to compute MD5 and SHA1 with zero disk temp copy.
	encoded, _ := json.Marshal([]string{f.Path})
	resp, err := s.sourceRequest(ctx, sid, "Download", "download", url.Values{"path": {string(encoded)}, "mode": {"download"}})
	if err != nil {
		return err
	}
	disposition, _, _ := mime.ParseMediaType(resp.Header.Get("Content-Disposition"))
	if !strings.EqualFold(disposition, "attachment") {
		_ = resp.Body.Close()
		return fail("File Station 未返回下载文件，请检查读取权限与登录状态")
	}
	size := resp.ContentLength
	if f.Additional.Size != nil && *f.Additional.Size >= 0 {
		if size >= 0 && size != *f.Additional.Size {
			_ = resp.Body.Close()
			return fail("源文件大小已变化，请重新上传")
		}
		size = *f.Additional.Size
	}
	if size <= 0 {
		_ = resp.Body.Close()
		return s.uploadSourceFile(ctx, sid, token, f, dst, count, hooks)
	}
	mimeType := resolveUploadContentType(f.Name, resp.Header.Get("Content-Type"))

	if hooks.phase != nil {
		hooks.phase("hashing_upload")
	}
	stage := &stagingCounter{total: size, report: hooks.stage}
	md5H := md5.New()
	sha1H := sha1.New()
	nCopied, err := io.Copy(io.MultiWriter(md5H, sha1H, stage), resp.Body)
	_ = resp.Body.Close()
	if err != nil {
		if ctx.Err() != nil {
			return ctx.Err()
		}
		return fmt.Errorf("读取源文件校验失败：%w", err)
	}
	if nCopied != size {
		return fail("上传文件长度不符")
	}
	if hooks.stage != nil {
		hooks.stage(size, size)
	}
	md5Hex := hex.EncodeToString(md5H.Sum(nil))
	sha1Hex := hex.EncodeToString(sha1H.Sum(nil))

	// Pre-upload & rapid-upload check.
	pre, err := qc.upPre(ctx, f.Name, mimeType, parentFid, size)
	if err != nil {
		return err
	}
	refreshDir := func() {
		_ = s.callAs(token, "fs/list", obj{"path": path.Dir(dst), "page": 1, "per_page": 1, "refresh": true}, nil)
	}
	if pre.Data.Finish {
		count.report(count.done.Add(size), count.total)
		refreshDir()
		return nil
	}
	if finish, err := qc.upHash(ctx, md5Hex, sha1Hex, pre.Data.TaskId); err != nil {
		return err
	} else if finish {
		count.report(count.done.Add(size), count.total)
		refreshDir()
		return nil
	}

	// Pass 2: stream once from File Station into a bounded parallel worker pool
	// sending X-Oss-Hash-Ctx chains so Quark accepts concurrent multipart uploads.
	partSize := int64(pre.Metadata.PartSize)
	if partSize <= 0 {
		partSize = quarkDefaultPart
	}
	uploadNums := int((size + partSize - 1) / partSize)

	workers := pre.Metadata.PartThread
	if workers < 1 {
		workers = 1
	}
	if workers > 6 {
		workers = 6
	}
	for workers > 1 && int64(workers+1)*partSize > quarkMaxParallelMem {
		workers--
	}
	if workers > uploadNums {
		workers = uploadNums
	}

	if hooks.phase != nil {
		hooks.phase("uploading_cloud")
	}
	baseDone := count.done.Load()
	count.report(baseDone, count.total)

	partCtx, cancelParts := context.WithCancel(ctx)
	defer cancelParts()

	srcResp, oerr := s.sourceRequest(partCtx, sid, "Download", "download", url.Values{"path": {string(encoded)}, "mode": {"download"}})
	if oerr != nil {
		return oerr
	}
	defer srcResp.Body.Close()
	disp, _, _ := mime.ParseMediaType(srcResp.Header.Get("Content-Disposition"))
	if !strings.EqualFold(disp, "attachment") {
		return fail("File Station 未返回下载文件，请检查读取权限与登录状态")
	}

	etags := make([]string, uploadNums)
	var liveBytes atomic.Int64
	var lastReport atomic.Int64
	var firstErr error
	var errOnce sync.Once
	setErr := func(e error) {
		if e != nil {
			errOnce.Do(func() {
				firstErr = e
				cancelParts()
			})
		}
	}

	uploadPartBuf := func(job quarkPartJob) error {
		partLen := int64(len(job.data))
		var lastErr error
		for attempt := 0; attempt <= 3; attempt++ {
			if partCtx.Err() != nil {
				return partCtx.Err()
			}
			var attemptSent int64
			lr := &livePartReader{
				rd:          bytes.NewReader(job.data),
				attemptSent: &attemptSent,
				liveBytes:   &liveBytes,
				baseDone:    baseDone,
				fileSize:    size,
				count:       count,
				lastNano:    &lastReport,
			}
			etag, uerr := qc.upPart(partCtx, pre, mimeType, job.partIdx+1, job.hashCtx, lr, partLen)
			if uerr == nil {
				etags[job.partIdx] = etag
				return nil
			}
			liveBytes.Add(-attemptSent)
			lastErr = uerr
			if partCtx.Err() != nil {
				return partCtx.Err()
			}
			if !isQuarkRetryableErr(uerr) || attempt == 3 {
				break
			}
			backoff := time.Duration(1<<attempt) * time.Second
			select {
			case <-partCtx.Done():
				return partCtx.Err()
			case <-time.After(backoff):
			}
		}
		return lastErr
	}

	jobCh := make(chan quarkPartJob)
	var wg sync.WaitGroup
	for w := 0; w < workers; w++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for job := range jobCh {
				if err := uploadPartBuf(job); err != nil {
					setErr(err)
					return
				}
			}
		}()
	}

	cumSHA1 := sha1.New()
	var prevHashCtx *quarkHashCtx
	for partIdx := 0; partIdx < uploadNums; partIdx++ {
		if partCtx.Err() != nil {
			break
		}
		partLen := min(partSize, size-int64(partIdx)*partSize)
		buf := make([]byte, partLen)
		if _, rerr := io.ReadFull(srcResp.Body, buf); rerr != nil {
			if partCtx.Err() == nil {
				setErr(fmt.Errorf("读取源文件分片失败：%w", rerr))
			}
			break
		}
		var currentHashCtx *quarkHashCtx
		if partIdx >= 1 {
			currentHashCtx = prevHashCtx
		}
		if partIdx+1 < uploadNums {
			cumSHA1.Write(buf)
			hctx, herr := snapshotSHA1HashCtx(cumSHA1)
			if herr != nil {
				setErr(herr)
				break
			}
			prevHashCtx = hctx
		}
		job := quarkPartJob{
			partIdx: partIdx,
			data:    buf,
			hashCtx: currentHashCtx,
		}
		select {
		case jobCh <- job:
		case <-partCtx.Done():
		}
	}
	close(jobCh)
	wg.Wait()
	_ = srcResp.Body.Close()

	if firstErr != nil {
		return firstErr
	}
	if err := ctx.Err(); err != nil {
		return err
	}
	for i, tag := range etags {
		if tag == "" {
			return fmt.Errorf("夸克 OSS 分片 %d 缺失 ETag", i+1)
		}
	}

	if err := qc.upCommit(ctx, pre, etags); err != nil {
		return err
	}
	if err := qc.upFinish(ctx, pre); err != nil {
		return err
	}
	count.report(count.done.Add(size), count.total)
	refreshDir()
	return nil
}
