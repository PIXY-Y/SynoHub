package main

import (
	"bufio"
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"mime"
	"net/http"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"syscall"
	"time"
	"unicode"
)

const (
	phoneChunkBytes  = 4 << 20
	phoneHeaderBytes = 4096
	phoneReceiving   = "receiving"
	phoneCommitting  = "committing"
	phoneCompleted   = "completed"
	phoneFailed      = "failed"
)

var phoneTaskID = regexp.MustCompile(`^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$`)

type phoneJob struct {
	Dir, Name, SHA256 string
	Total, Offset     int64
	Overwrite         bool
	State, Message    string
	DSMCode           int
	Uncertain         bool
}

type phoneReply struct {
	Code    int    `json:"code"`
	Data    any    `json:"data"`
	Message string `json:"message"`
}

func phoneAction(action string) bool {
	switch action {
	case "upload_capabilities", "upload_begin", "upload_status", "upload_chunk", "upload_commit", "upload_discard":
		return true
	}
	return false
}

func (s *control) serveControl(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	send := func(code int, data any, message string) {
		_ = json.NewEncoder(w).Encode(phoneReply{code, data, message})
	}
	if r.Method != http.MethodPost || r.URL.Path != "/control" {
		send(400, nil, "请求无效")
		return
	}
	var q request
	var binary *bufio.Reader
	switch r.Header.Get("Content-Type") {
	case "application/octet-stream":
		binary = bufio.NewReaderSize(http.MaxBytesReader(w, r.Body, phoneHeaderBytes+phoneChunkBytes), phoneHeaderBytes)
		header, e := binary.ReadSlice('\n')
		if e != nil || json.Unmarshal(header, &q) != nil || q.Action != "upload_chunk" {
			send(400, nil, "上传分片请求无效")
			return
		}
	default:
		if json.NewDecoder(http.MaxBytesReader(w, r.Body, 65536)).Decode(&q) != nil || q.Action == "upload_chunk" {
			send(400, nil, "请求无效")
			return
		}
	}
	uid, e := s.sessionUID(q.Sid, !phoneAction(q.Action))
	if e != nil {
		switch e.Error() {
		case "401":
			send(401, nil, "DSM 会话已过期")
		case "403":
			if phoneAction(q.Action) {
				send(403, nil, "DSM 账号没有权限")
			} else {
				send(403, nil, "请使用 DSM 管理员账号")
			}
		default:
			send(503, nil, "DSM 会话验证暂不可用")
		}
		return
	}
	if phoneAction(q.Action) {
		var chunk []byte
		if binary != nil {
			chunk, e = io.ReadAll(io.LimitReader(binary, phoneChunkBytes+1))
			if e != nil || len(chunk) == 0 || len(chunk) > phoneChunkBytes {
				send(400, nil, "分片大小无效或接收中断")
				return
			}
		}
		response := s.phoneUpload(r.Context(), uid, q, chunk)
		send(response.Code, response.Data, response.Message)
		return
	}
	data, e := s.handle(uid, q)
	if e != nil {
		send(400, nil, e.Error())
		return
	}
	send(200, data, "")
}

func phoneSHA(value string) bool {
	if len(value) != 64 || strings.ToLower(value) != value {
		return false
	}
	_, e := hex.DecodeString(value)
	return e == nil
}
func phoneName(name string) bool {
	return strings.TrimSpace(name) != "" && name != "." && name != ".." && len(name) <= 255 &&
		!strings.ContainsAny(name, "/\\") && strings.IndexFunc(name, unicode.IsControl) == -1
}
func phoneCollision(code int) bool  { return code == 414 || code == 1805 }
func phoneOverwrite(q request) bool { return q.Overwrite != nil && *q.Overwrite }

func phoneSnapshot(j phoneJob) obj {
	return obj{"offset": j.Offset, "total": j.Total, "name": j.Name, "state": j.State,
		"error": j.Message, "dsm_code": j.DSMCode, "uncertain": j.Uncertain}
}
func phoneFail(code int, message string) phoneReply { return phoneReply{code, nil, message} }
func phoneInternal() phoneReply                     { return phoneFail(503, "NAS 上传暂存区不可用") }
func phoneOK(j phoneJob) phoneReply                 { return phoneReply{200, phoneSnapshot(j), ""} }
func phoneDSMError(e error) phoneReply {
	var code destinationError
	if errors.As(e, &code) {
		if phoneCollision(int(code)) {
			return phoneReply{409, obj{"dsm_code": int(code)}, e.Error()}
		}
		return phoneReply{400, obj{"dsm_code": int(code)}, e.Error()}
	}
	return phoneFail(503, "File Station 暂不可用")
}

func readPhoneJob(dir string) (phoneJob, error) {
	var j phoneJob
	b, e := os.ReadFile(filepath.Join(dir, "record.json"))
	if e == nil {
		e = json.Unmarshal(b, &j)
	}
	return j, e
}
func savePhoneJob(dir string, j phoneJob) error {
	final := filepath.Join(dir, "record.json")
	buf, e := json.Marshal(j)
	if e != nil {
		return e
	}
	f, e := os.OpenFile(final+".new", os.O_WRONLY|os.O_CREATE|os.O_TRUNC, 0600)
	if e != nil {
		return e
	}
	_, e = f.Write(buf)
	if e == nil {
		e = f.Sync()
	}
	if c := f.Close(); e == nil {
		e = c
	}
	if e != nil {
		return e
	}
	return os.Rename(final+".new", final)
}
func (s *control) phoneTarget(ctx context.Context, sid, folder, filename string, overwrite bool) error {
	for {
		params := url.Values{"version": {"3"}, "path": {folder}, "filename": {filename}, "create_only": {"true"}}
		if overwrite {
			params.Set("overwrite", "true")
			params.Set("create_only", "false")
		}
		e := s.destAPI(ctx, sid, "CheckPermission", "write", params, nil)
		if !errors.Is(e, destinationError(408)) || path.Dir(folder) == "/" {
			return e
		}
		// PhotoLibrary and year/month folders may not yet exist. Check permission
		// to create the first missing component under the nearest existing folder.
		filename, folder, overwrite = path.Base(folder), path.Dir(folder), false
	}
}

func (s *control) phoneUpload(ctx context.Context, uid int, q request, chunk []byte) phoneReply {
	if q.Action == "upload_capabilities" {
		return phoneReply{200, obj{"version": 1, "chunk_bytes": phoneChunkBytes, "flexible_chunk": true}, ""}
	}
	if !phoneTaskID.MatchString(q.Task) {
		return phoneFail(400, "上传任务编号无效")
	}
	dir := filepath.Join(s.root, "phone-uploads", strconv.Itoa(uid), q.Task)
	s.phoneMu.Lock()
	defer s.phoneMu.Unlock()
	j, e := readPhoneJob(dir)
	if errors.Is(e, os.ErrNotExist) {
		switch q.Action {
		case "upload_discard":
			if e = os.RemoveAll(dir); e != nil {
				return phoneInternal()
			}
			return phoneReply{200, obj{}, ""}
		case "upload_begin":
			if !validDSMDir(q.Dir) || !phoneName(q.Name) || !phoneSHA(q.SHA256) || q.Size < 0 || q.Size > (1<<63)-1-(1<<16) {
				return phoneFail(400, "上传文件或目录信息无效")
			}
			permissionCtx, cancel := context.WithTimeout(ctx, 10*time.Second)
			defer cancel()
			if e = s.phoneTarget(permissionCtx, q.Sid, q.Dir, q.Name, phoneOverwrite(q)); e != nil {
				return phoneDSMError(e)
			}
			if e = os.MkdirAll(dir, 0700); e != nil {
				return phoneInternal()
			}
			file, e := os.OpenFile(filepath.Join(dir, "data.part"), os.O_RDWR|os.O_CREATE|os.O_TRUNC, 0600)
			if e != nil {
				return phoneInternal()
			}
			if file.Close() != nil {
				return phoneInternal()
			}
			j = phoneJob{Dir: q.Dir, Name: q.Name, SHA256: q.SHA256, Total: q.Size, Overwrite: phoneOverwrite(q), State: phoneReceiving}
			if e = savePhoneJob(dir, j); e != nil {
				return phoneInternal()
			}
			return phoneOK(j)
		default:
			return phoneFail(404, "上传任务不存在")
		}
	}
	if e != nil {
		return phoneInternal()
	}
	if _, running := s.phoneRunning[dir]; j.State == phoneCommitting && !running {
		// A worker restart could have lost the local File Station acknowledgement.
		j.State, j.Uncertain, j.Message = phoneFailed, true, "NAS 已重启，请核对上一次写入后继续"
		if e = savePhoneJob(dir, j); e != nil {
			return phoneInternal()
		}
	}
	switch q.Action {
	case "upload_begin":
		sameName := j.Name == q.Name && j.Overwrite == phoneOverwrite(q)
		if j.Total != q.Size || j.Dir != q.Dir || j.SHA256 != q.SHA256 ||
			(!sameName && !(j.State == phoneFailed && phoneCollision(j.DSMCode))) {
			return phoneFail(409, "续传文件或目标与已有任务不一致")
		}
		return phoneOK(j)
	case "upload_status":
		return phoneOK(j)
	case "upload_discard":
		if j.State == phoneCommitting {
			return phoneReply{409, phoneSnapshot(j), "NAS 正在写入，请等待群晖确认"}
		}
		if e = os.RemoveAll(dir); e != nil {
			return phoneInternal()
		}
		return phoneReply{200, obj{}, ""}
	case "upload_chunk":
		if j.State != phoneReceiving {
			return phoneReply{409, phoneSnapshot(j), "当前任务不再接收分片"}
		}
		return savePhoneChunk(dir, j, q, chunk)
	case "upload_commit":
		if j.State == phoneCompleted || j.State == phoneCommitting {
			return phoneOK(j)
		}
		if j.Offset != j.Total {
			return phoneReply{409, phoneSnapshot(j), "尚未接收完整文件"}
		}
		if q.Dir != "" && q.Dir != j.Dir {
			return phoneFail(400, "续传目标不可切换到其他目录")
		}
		if q.Name != "" && q.Name != j.Name || q.Overwrite != nil && phoneOverwrite(q) != j.Overwrite {
			if j.State != phoneFailed || !phoneCollision(j.DSMCode) || q.Name != "" && !phoneName(q.Name) {
				return phoneFail(409, "只有明确的同名冲突可以重命名或覆盖")
			}
			if q.Name != "" && q.Name != j.Name {
				j.Name, j.Overwrite = q.Name, false
			}
			if q.Overwrite != nil {
				j.Overwrite = phoneOverwrite(q)
			}
		}
		if len(s.phoneRunning) >= 4 {
			return phoneFail(503, "NAS 正在保存其他上传，请稍后继续")
		}
		j.State, j.Message, j.DSMCode = phoneCommitting, "", 0
		if e = savePhoneJob(dir, j); e != nil {
			return phoneInternal()
		}
		if s.phoneRunning == nil {
			s.phoneRunning = map[string]struct{}{}
		}
		s.phoneRunning[dir] = struct{}{}
		go s.finishPhoneUpload(dir, q.Sid, j)
		return phoneOK(j)
	}
	return phoneFail(400, "请求无效")
}

func savePhoneChunk(dir string, j phoneJob, q request, chunk []byte) phoneReply {
	sum := sha256.Sum256(chunk)
	maxAllowed := min(int64(phoneChunkBytes), j.Total-q.Offset)
	if q.Offset < 0 || q.Offset >= j.Total || len(chunk) == 0 || len(chunk) > phoneChunkBytes ||
		(!q.Flexible && int64(len(chunk)) != maxAllowed) ||
		(q.Flexible && int64(len(chunk)) > maxAllowed) ||
		hex.EncodeToString(sum[:]) != q.ChunkSHA256 {
		return phoneFail(400, "分片长度或 SHA-256 不匹配")
	}
	if q.Offset > j.Offset || (q.Offset < j.Offset && j.Offset-q.Offset < int64(len(chunk))) {
		return phoneReply{409, phoneSnapshot(j), "分片偏移与已确认字节不一致"}
	}
	f, e := os.OpenFile(filepath.Join(dir, "data.part"), os.O_RDWR, 0600)
	if e != nil {
		return phoneInternal()
	}
	defer f.Close()
	info, e := f.Stat()
	if e != nil || info.Size() < j.Offset {
		return phoneInternal()
	}
	if q.Offset < j.Offset {
		b := make([]byte, len(chunk))
		if _, e = f.ReadAt(b, q.Offset); e != nil {
			return phoneInternal()
		}
		if !bytes.Equal(b, chunk) {
			return phoneReply{409, phoneSnapshot(j), "重复分片与暂存数据不一致"}
		}
		return phoneOK(j)
	}
	var space syscall.Statfs_t
	if e = syscall.Statfs(dir, &space); e != nil {
		return phoneInternal()
	}
	// Staging uses the package's volume, which may differ from the final DSM volume.
	if uint64(space.Bavail) < (uint64((64<<20)+len(chunk))+uint64(space.Bsize)-1)/uint64(space.Bsize) {
		return phoneFail(507, "NAS 上传套件所在卷可用空间不足")
	}
	// If power was lost between writing a chunk and recording its offset, its
	// bytes were not acknowledged. Remove that tail before retrying the chunk.
	if info.Size() != j.Offset {
		if e = f.Truncate(j.Offset); e != nil {
			return phoneInternal()
		}
	}
	if _, e = f.WriteAt(chunk, j.Offset); e != nil {
		return phoneInternal()
	}
	if e = f.Sync(); e != nil {
		return phoneInternal()
	}
	j.Offset += int64(len(chunk))
	if e = savePhoneJob(dir, j); e != nil {
		return phoneInternal()
	}
	return phoneOK(j)
}

func (s *control) finishPhoneUpload(dir, sid string, j phoneJob) {
	ctx, cancel := context.WithTimeout(context.Background(), 6*time.Hour)
	defer cancel()
	committed := false
	var e error
	if j.Uncertain {
		var absent bool
		committed, absent, e = s.phoneOutputStatus(ctx, sid, j)
		if !committed && !absent && e == nil {
			e = fail("目标已有不同内容，未覆盖；请检查 NAS 文件")
		}
	}
	if !committed && e == nil {
		e = s.writePhoneOutput(ctx, dir, sid, j)
		if e == nil {
			committed = true
		} else {
			var dsm destinationError
			if errors.Is(e, errPhoneStaging) {
				j.Uncertain = false
			} else if !errors.As(e, &dsm) || dsm == 1800 || dsm == 1801 || dsm == 1803 {
				committed, _, _ = s.phoneOutputStatus(ctx, sid, j)
				j.Uncertain = !committed
			} else {
				j.DSMCode, j.Uncertain = int(dsm), false
			}
		}
	}
	s.phoneMu.Lock()
	defer s.phoneMu.Unlock()
	defer delete(s.phoneRunning, dir)
	if committed {
		j.State, j.Message, j.Uncertain = phoneCompleted, "", false
		if savePhoneJob(dir, j) == nil {
			_ = os.Remove(filepath.Join(dir, "data.part"))
		}
	} else {
		j.State, j.Message = phoneFailed, e.Error()
		_ = savePhoneJob(dir, j)
	}
}

func (s *control) reapAbandonedPhoneUploads() {
	ticker := time.NewTicker(12 * time.Hour)
	defer ticker.Stop()
	for {
		s.phoneMu.Lock()
		s.expirePhoneUploads(time.Now().Add(-30 * 24 * time.Hour))
		s.phoneMu.Unlock()
		<-ticker.C
	}
}

// Caller holds phoneMu. This directory contains only service-owned task data, never a NAS destination.
func (s *control) expirePhoneUploads(cutoff time.Time) {
	root := filepath.Join(s.root, "phone-uploads")
	accounts, _ := os.ReadDir(root)
	for _, account := range accounts {
		uid, e := strconv.Atoi(account.Name())
		if e != nil || uid <= 0 || !account.IsDir() {
			continue
		}
		owner := filepath.Join(root, account.Name())
		tasks, _ := os.ReadDir(owner)
		for _, task := range tasks {
			if !task.IsDir() || !phoneTaskID.MatchString(task.Name()) {
				continue
			}
			dir := filepath.Join(owner, task.Name())
			if _, running := s.phoneRunning[dir]; running {
				continue
			}
			info, e := os.Stat(filepath.Join(dir, "record.json"))
			if errors.Is(e, os.ErrNotExist) {
				info, e = task.Info()
			}
			if e == nil && info.ModTime().Before(cutoff) {
				_ = os.RemoveAll(dir)
			}
		}
	}
}

var errPhoneStaging = errors.New("上传暂存文件不可用或 SHA-256 与原文件不同")

func (s *control) writePhoneOutput(ctx context.Context, dir, sid string, j phoneJob) error {
	f, e := os.Open(filepath.Join(dir, "data.part"))
	if e != nil {
		return errPhoneStaging
	}
	defer f.Close()
	hash := sha256.New()
	n, e := io.Copy(hash, f)
	if e != nil || n != j.Total || hex.EncodeToString(hash.Sum(nil)) != j.SHA256 {
		return errPhoneStaging
	}
	if _, e = f.Seek(0, io.SeekStart); e != nil {
		return errPhoneStaging
	}
	return s.fileStationUpload(ctx, sid, j.Dir, j.Name, j.Total, f, true, j.Overwrite)
}

func (s *control) phoneOutputStatus(ctx context.Context, sid string, j phoneJob) (matches, absent bool, err error) {
	p := path.Join(j.Dir, j.Name)
	info, e := s.destStat(ctx, sid, p)
	if errors.Is(e, destinationError(408)) {
		return false, true, nil
	}
	if e != nil {
		return false, false, e
	}
	if info.Dir || info.Additional.Size == nil || *info.Additional.Size != j.Total {
		return false, false, nil
	}
	r, e := s.sourceRequest(ctx, sid, "Download", "download", url.Values{"path": {p}, "mode": {"download"}})
	if e != nil {
		return false, false, e
	}
	defer r.Body.Close()
	disposition, _, _ := mime.ParseMediaType(r.Header.Get("Content-Disposition"))
	if disposition != "attachment" {
		return false, false, fail("File Station 未确认目标文件内容")
	}
	hash := sha256.New()
	n, e := io.Copy(hash, io.LimitReader(r.Body, j.Total+1))
	if e != nil {
		return false, false, fail("群晖确认文件内容时连接中断")
	}
	return n == j.Total && hex.EncodeToString(hash.Sum(nil)) == j.SHA256, false, nil
}
