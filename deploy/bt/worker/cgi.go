package main

import (
	"encoding/base64"
	"encoding/json"
	"errors"
	"net/http"
	"os"
	"strings"
	"syscall"
)

type cgiRequest struct {
	Action        string `json:"action"`
	Sid           string `json:"sid"`
	ID            string `json:"id"`
	TaskID        string `json:"taskId"`
	Destination   string `json:"destination"`
	Magnet        string `json:"magnet"`
	TorrentBase64 string `json:"torrentBase64"`
	DeleteFiles   bool   `json:"deleteFiles"`
}

type cgiResult struct {
	data any
	err  error
}

type cgiOp struct {
	req          cgiRequest
	caller       dsmIdentity
	realPath     string
	torrentBytes []byte
	reply        chan cgiResult
}

func taskVisible(t *task, caller dsmIdentity) bool {
	if caller.UID <= 0 {
		return false
	}
	return t.OwnerUID == caller.UID || (caller.IsManager && t.OwnerUID == 0)
}

func cloneTask(t *task) task {
	return *t
}

func (q *queue) handleCGI(op cgiOp, a *active) (cgiResult, bool) {
	req := op.req
	switch req.Action {
	case "status":
		visible := make([]task, 0, len(q.tasks))
		for _, t := range q.tasks {
			if taskVisible(t, op.caller) {
				visible = append(visible, cloneTask(t))
			}
		}
		return cgiResult{data: map[string]any{
			"version":           1,
			"state":             "ready",
			"engine":            "libtorrent 2.0.11",
			"removeTask":        true,
			"shareDestinations": true,
			"cgiControl":        true,
			"isAdmin":           op.caller.IsManager,
			"uid":               op.caller.UID,
			"controlRoot":       q.control(),
			"tasks":             visible,
		}}, false

	case "add":
		if !uuid.MatchString(req.ID) {
			return cgiResult{err: errors.New("无效的任务 ID")}, false
		}
		if q.find(req.ID) != nil {
			return cgiResult{data: map[string]any{"version": 1, "id": req.ID, "state": "accepted"}}, false
		}
		if (req.Magnet == "") == (len(op.torrentBytes) == 0) {
			return cgiResult{err: errors.New("请提供磁力链接或种子文件")}, false
		}
		if inControl(req.Destination, legacyControl) || inControl(req.Destination, centralControl) {
			dlRoot := q.control() + "/downloads"
			if !op.caller.IsManager || q.share == nil || (req.Destination != dlRoot && !strings.HasPrefix(req.Destination, dlRoot+"/")) {
				return cgiResult{err: errors.New("请选择用户可写的下载目录，而不是 BT 控制目录")}, false
			}
		}
		var suffix string
		var src []byte
		if req.Magnet != "" {
			if !validMagnet(req.Magnet) {
				return cgiResult{err: errors.New("无效的磁力链接信息哈希")}, false
			}
			suffix = ".magnet"
			src = []byte(req.Magnet)
		} else {
			if len(op.torrentBytes) < 2 || len(op.torrentBytes) > 4<<20 || op.torrentBytes[0] != 'd' || op.torrentBytes[len(op.torrentBytes)-1] != 'e' {
				return cgiResult{err: errors.New("无效的种子元数据")}, false
			}
			suffix = ".torrent"
			src = op.torrentBytes
		}
		t := &task{
			ID:       req.ID,
			Name:     req.ID,
			State:    "queued",
			Flat:     true,
			Path:     req.Destination,
			Real:     op.realPath,
			OwnerUID: op.caller.UID,
		}
		if _, err := externalPath(t.Path, t.Real); err != nil && !inControl(t.Path, q.control()) {
			return cgiResult{err: err}, false
		}
		if err := q.addPreparedTask(req.ID, suffix, src, t, nil); err != nil {
			return cgiResult{err: err}, false
		}
		if err := q.save(); err != nil {
			return cgiResult{err: err}, false
		}
		_ = q.publishLegacy("ready")
		return cgiResult{data: map[string]any{"version": 1, "id": req.ID, "state": "accepted"}}, false

	case "pause", "resume":
		if !uuid.MatchString(req.TaskID) {
			return cgiResult{err: errors.New("无效的任务 ID")}, false
		}
		t := q.find(req.TaskID)
		if t == nil || !taskVisible(t, op.caller) {
			return cgiResult{err: errors.New("task not found")}, false
		}
		if a != nil && a.id == t.ID && a.removing {
			return cgiResult{err: errors.New("task removal in progress")}, false
		}
		if req.Action == "pause" {
			if t.State == "completed" || t.State == "failed" {
				return cgiResult{err: errors.New("task already finished")}, false
			}
			if a != nil && a.id == t.ID {
				if err := a.cmd.Process.Signal(syscall.SIGTERM); err != nil && !errors.Is(err, os.ErrProcessDone) {
					return cgiResult{err: err}, false
				}
			}
			t.State = "paused"
			t.Up = 0
			t.Down = 0
		} else {
			if t.State != "paused" {
				return cgiResult{err: errors.New("only paused tasks can resume")}, false
			}
			t.State = "queued"
		}
		if err := q.save(); err != nil {
			return cgiResult{err: err}, false
		}
		_ = q.publishLegacy("ready")
		return cgiResult{data: map[string]any{"version": 1, "id": req.TaskID, "state": "accepted"}}, false

	case "remove":
		if !uuid.MatchString(req.TaskID) {
			return cgiResult{err: errors.New("无效的任务 ID")}, false
		}
		t := q.find(req.TaskID)
		if t == nil {
			return cgiResult{data: map[string]any{"version": 1, "id": req.TaskID, "state": "accepted"}}, false
		}
		if !taskVisible(t, op.caller) {
			return cgiResult{err: errors.New("task not found")}, false
		}
		if a != nil && a.id == t.ID {
			if a.removing {
				return cgiResult{err: errors.New("task removal in progress")}, false
			}
			if err := a.cmd.Process.Signal(syscall.SIGTERM); err != nil && !errors.Is(err, os.ErrProcessDone) {
				return cgiResult{err: err}, false
			}
			a.removing = true
			a.removeDeleteFiles = req.DeleteFiles
			a.removeReply = op.reply
			t.State = "paused"
			t.Down = 0
			t.Up = 0
			_ = q.save()
			return cgiResult{}, true
		}
		err := q.remove(t, req.DeleteFiles)
		retained := ""
		var keep keepNotice
		if errors.As(err, &keep) {
			retained = string(keep)
			err = nil
		}
		if err != nil {
			return cgiResult{err: err}, false
		}
		if err = q.save(); err != nil {
			return cgiResult{err: err}, false
		}
		_ = q.publishLegacy("ready")
		res := map[string]any{"version": 1, "id": req.TaskID, "state": "accepted"}
		if retained != "" {
			res["retainedPath"] = retained
		}
		return cgiResult{data: res}, false

	default:
		return cgiResult{err: errors.New("不支持的操作")}, false
	}
}

type cgiServer struct {
	dsm dsmAuth
	ch  chan<- cgiOp
}

func (s *cgiServer) serve(w http.ResponseWriter, req *http.Request) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	send := func(code int, data any, msg string) {
		_ = json.NewEncoder(w).Encode(map[string]any{"code": code, "message": msg, "data": data})
	}
	var q cgiRequest
	if req.URL.Path != "/control" || req.Method != "POST" ||
		json.NewDecoder(http.MaxBytesReader(w, req.Body, 6<<20)).Decode(&q) != nil ||
		q.Sid == "" || len(q.Sid) > 1024 {
		send(400, nil, "请求无效")
		return
	}
	caller, e := s.dsm.who(q.Sid)
	if e != nil || caller.UID <= 0 {
		send(401, nil, errUnauthorized.Error())
		return
	}
	op := cgiOp{
		req:    q,
		caller: caller,
		reply:  make(chan cgiResult, 1),
	}
	if q.Action == "add" {
		if !uuid.MatchString(q.ID) {
			send(400, nil, "无效的任务 ID")
			return
		}
		if q.Destination == "" || !strings.HasPrefix(q.Destination, "/") {
			send(400, nil, "请选择 NAS 下载目录")
			return
		}
		if (q.Magnet == "") == (q.TorrentBase64 == "") {
			send(400, nil, "请提供磁力链接或种子文件")
			return
		}
		if q.TorrentBase64 != "" {
			if len(q.TorrentBase64) > 6<<20 {
				send(400, nil, "种子文件超过 4 MiB 限制")
				return
			}
			raw, err := base64.StdEncoding.DecodeString(q.TorrentBase64)
			if err != nil || len(raw) < 2 || len(raw) > 4<<20 || raw[0] != 'd' || raw[len(raw)-1] != 'e' {
				send(400, nil, "不是有效的种子元数据")
				return
			}
			op.torrentBytes = raw
		}
		info, err := s.dsm.folderInfo(q.Sid, q.Destination)
		if err != nil {
			if errors.Is(err, errUnauthorized) {
				send(401, nil, errUnauthorized.Error())
				return
			}
			send(400, nil, err.Error())
			return
		}
		if !info.Writable {
			send(400, nil, "当前账号对所选目录没有写入权限，请选择可写目录")
			return
		}
		op.realPath = info.RealPath
	}
	if q.Action == "pause" || q.Action == "resume" || q.Action == "remove" {
		if !uuid.MatchString(q.TaskID) {
			send(400, nil, "无效的任务 ID")
			return
		}
	}
	select {
	case s.ch <- op:
	case <-req.Context().Done():
		send(400, nil, "请求已取消")
		return
	}
	select {
	case res := <-op.reply:
		if res.err != nil {
			send(400, nil, res.err.Error())
			return
		}
		send(200, res.data, "")
	case <-req.Context().Done():
		send(400, nil, "等待 BT 引擎响应超时")
	}
}
