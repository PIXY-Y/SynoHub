package main

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strings"
	"time"
)

// These records live in the package's private var directory. A live DSM SID is
// passed to the running goroutine, never to the persisted job or its receipt.
type dsmOutput struct {
	Path, SHA256 string
	Size, Mtime  int64
}
type rateSample struct {
	at   time.Time
	done int64
}
type dsmTransfer struct {
	ID, Action, Dir, Destination, Name, Driver string
	UID, State                                 int
	Done, Total, Started                       int64
	Problem                                    string
	ConfirmedUpload                            bool
	Outputs                                    []dsmOutput
	cancel                                     context.CancelFunc
	deleting                                   bool
	tick                                       time.Time
	tickBytes                                  int64
	rate                                       *int64
	rateSamples                                []rateSample
	phase                                      string
	stageDone                                  int64
	stageTotal                                 int64
	stageTick                                  time.Time
	stageTickBytes                             int64
	stageRate                                  *int64
	stageRateSamples                           []rateSample
}

func updateSlidingRate(samples *[]rateSample, tick *time.Time, tickBytes *int64, rate **int64, done int64, now time.Time, window time.Duration) {
	if done < *tickBytes {
		*tickBytes = done
		*tick = now
		*rate = nil
		*samples = []rateSample{{at: now, done: done}}
		return
	}
	if len(*samples) == 0 {
		anchorAt := *tick
		if anchorAt.IsZero() {
			anchorAt = now
		}
		*samples = []rateSample{{at: anchorAt, done: *tickBytes}}
	}
	if now.Sub(*tick) >= 250*time.Millisecond && done > *tickBytes {
		*samples = append(*samples, rateSample{at: now, done: done})
		for len(*samples) > 2 && now.Sub((*samples)[1].at) >= window {
			*samples = (*samples)[1:]
		}
		winDt := now.Sub((*samples)[0].at)
		winBytes := done - (*samples)[0].done
		if winDt >= 250*time.Millisecond && winBytes > 0 {
			r := int64(float64(winBytes) / winDt.Seconds())
			*rate = &r
		}
		*tick = now
		*tickBytes = done
	}
}

func (s *control) directFolder() string { return filepath.Join(s.root, "dsm-transfers") }
func (s *control) checkpointDir(j *dsmTransfer) string {
	return filepath.Join(s.directFolder(), j.ID+".partial")
}
func (s *control) saveDirect(j *dsmTransfer) error {
	b, e := json.Marshal(j)
	if e != nil {
		return e
	}
	final := filepath.Join(s.directFolder(), j.ID+".json")
	if e = os.WriteFile(final+".new", b, 0600); e != nil {
		return e
	}
	return os.Rename(final+".new", final)
}

// Caller holds directMu.
func (s *control) loadDirect() error {
	if s.direct != nil {
		return nil
	}
	if e := os.MkdirAll(s.directFolder(), 0700); e != nil {
		return e
	}
	files, e := os.ReadDir(s.directFolder())
	if e != nil {
		return e
	}
	rows := map[string]*dsmTransfer{}
	for _, f := range files {
		if !strings.HasPrefix(f.Name(), "dsmx-") || filepath.Ext(f.Name()) != ".json" {
			continue
		}
		b, e := os.ReadFile(filepath.Join(s.directFolder(), f.Name()))
		if e != nil {
			return e
		}
		var j dsmTransfer
		if json.Unmarshal(b, &j) != nil || j.ID+".json" != f.Name() {
			return fail("NAS 传输记录损坏")
		}
		if j.State == 0 || j.State == 1 {
			j.State = 7
			j.Problem = "NAS 服务已重启，请重试"
			if e = s.saveDirect(&j); e != nil {
				return e
			}
		}
		rows[j.ID] = &j
	}
	s.direct = rows
	s.directSlots = make(chan struct{}, 2)
	return nil
}
func validDSMDir(p string) bool { return strings.HasPrefix(p, "/") && p != "/" && clean(p) }
func (s *control) submitDirect(uid int, q request) (any, error) {
	names, e := copyNames(q)
	if e != nil {
		return nil, e
	}
	cloud, dsm := q.Dir, q.Destination
	if q.Action == "copy_from_dsm" {
		cloud, dsm = q.Destination, q.Dir
	}
	if !validDSMDir(dsm) || !clean(cloud) {
		return nil, fail("请选择真实共享目录和网盘目录")
	}
	v, e := s.view(uid)
	if e != nil {
		return nil, e
	}
	m, ok := v.mount(cloud)
	if !ok || nasPath(cloud) || m.Status != "work" {
		return nil, fail("网盘未连接或不属于当前账户")
	}
	// Read only from the selected user's mount; never cross another nested mount.
	for _, n := range names {
		sel := path.Join(cloud, n)
		dstMount, ok := v.mount(sel)
		if !ok || dstMount.Mount != m.Mount {
			return nil, fail("目标不属于所选网盘")
		}
		if e = v.check(sel, q.Action == "copy_to_dsm", q.Action == "copy_from_dsm"); e != nil {
			return nil, e
		}
	}
	s.directMu.Lock()
	defer s.directMu.Unlock()
	if e = s.loadDirect(); e != nil {
		return nil, e
	}
	js := make([]*dsmTransfer, 0, len(names))
	for _, n := range names {
		var id [16]byte
		if _, e = rand.Read(id[:]); e != nil {
			return nil, e
		}
		j := &dsmTransfer{ID: "dsmx-" + hex.EncodeToString(id[:]), UID: uid, Action: q.Action, Dir: q.Dir, Destination: q.Destination, Name: n, Driver: m.Driver, Total: -1, Started: time.Now().UnixNano()}
		if e = s.saveDirect(j); e != nil {
			for _, staged := range js {
				_ = os.Remove(filepath.Join(s.directFolder(), staged.ID+".json"))
			}
			return nil, e
		}
		js = append(js, j)
	}
	for _, j := range js {
		s.direct[j.ID] = j
		s.runDirect(j, q.Sid)
	}
	return len(js), nil
}

// Caller holds directMu; the phone only submits this request, never a data stream.
func (s *control) runDirect(j *dsmTransfer, sid string) {
	ctx, cancel := context.WithCancel(context.Background())
	j.cancel = cancel
	q := request{Action: j.Action, Dir: j.Dir, Destination: j.Destination, Name: j.Name, Driver: j.Driver, Sid: sid}
	prior := append([]dsmOutput(nil), j.Outputs...)
	go func() {
		defer cancel()
		select {
		case s.directSlots <- struct{}{}:
			defer func() { <-s.directSlots }()
		case <-ctx.Done():
		}
		s.directMu.Lock()
		if ctx.Err() == nil {
			j.State = 1
			j.tick = time.Now()
			j.tickBytes = 0
			j.ConfirmedUpload = j.Action == "copy_from_dsm"
		}
		s.directMu.Unlock()
		phase := func(p string) {
			s.directMu.Lock()
			defer s.directMu.Unlock()
			j.phase = p
			now := time.Now()
			j.tick = now
			j.tickBytes = j.Done
			j.rate = nil
			j.rateSamples = []rateSample{{at: now, done: j.Done}}
			j.stageDone = 0
			j.stageTotal = 0
			j.stageTick = now
			j.stageTickBytes = 0
			j.stageRate = nil
			j.stageRateSamples = []rateSample{{at: now, done: 0}}
		}
		stageReport := func(done, total int64) {
			s.directMu.Lock()
			defer s.directMu.Unlock()
			j.stageDone = done
			j.stageTotal = total
			if j.phase != "staging_upload" && j.phase != "hashing_upload" {
				return
			}
			updateSlidingRate(&j.stageRateSamples, &j.stageTick, &j.stageTickBytes, &j.stageRate, done, time.Now(), 3*time.Second)
		}
		report := func(done, total int64) {
			s.directMu.Lock()
			defer s.directMu.Unlock()
			j.Done = done
			j.Total = total
			if j.phase != "receiving_cloud" && j.phase != "uploading_cloud" {
				return
			}
			updateSlidingRate(&j.rateSamples, &j.tick, &j.tickBytes, &j.rate, done, time.Now(), 4*time.Second)
		}
		created := func(f dsmOutput) error {
			if !validDSMDir(f.Path) || f.Path == j.Destination || !under(f.Path, j.Destination) {
				return fail("下载回执路径不匹配")
			}
			s.directMu.Lock()
			defer s.directMu.Unlock()
			for i, old := range j.Outputs {
				if old.Path == f.Path {
					j.Outputs[i] = f
					return s.saveDirect(j)
				}
			}
			j.Outputs = append(j.Outputs, f)
			return s.saveDirect(j)
		}
		e := ctx.Err()
		if e == nil {
			if j.Action == "copy_to_dsm" {
				e = s.runDSMDownload(ctx, j.UID, q, report, created, downloadJournal{dir: s.checkpointDir(j), prior: prior, phase: phase})
			} else {
				e = s.runDSMUploadWithHooks(ctx, j.UID, q, report, uploadHooks{phase: phase, stage: stageReport})
			}
		}
		s.directMu.Lock()
		defer s.directMu.Unlock()
		switch {
		case e == nil:
			j.State = 2
			_ = os.RemoveAll(s.checkpointDir(j))
		case ctx.Err() != nil:
			j.State = 4
		default:
			j.State = 7
			j.Problem = e.Error()
		}
		j.cancel = nil
		j.rate = nil
		j.phase = ""
		j.stageDone = 0
		j.stageTotal = 0
		j.stageRate = nil
		if err := s.saveDirect(j); err != nil {
			j.Problem = "任务结束，但传输记录写入失败"
		}
	}()
}
func (s *control) directRows(uid int) ([]obj, error) {
	s.directMu.Lock()
	defer s.directMu.Unlock()
	if e := s.loadDirect(); e != nil {
		return nil, e
	}
	var js []*dsmTransfer
	for _, j := range s.direct {
		if j.UID == uid {
			js = append(js, j)
		}
	}
	sort.Slice(js, func(i, k int) bool { return js[i].Started < js[k].Started })
	rows := make([]obj, 0, len(js))
	for _, j := range js {
		dir := "upload"
		if j.Action == "copy_to_dsm" {
			dir = "download"
		}
		r := obj{"id": j.ID, "name": j.Name, "driver": j.Driver, "state": j.State, "direction": dir, "done_bytes": j.Done, "error": j.Problem, "can_delete_output": len(j.Outputs) > 0, "can_discard": true, "confirmed_upload": j.ConfirmedUpload, "phase": j.phase}
		if j.Action == "copy_to_dsm" && j.State != 2 {
			r["can_resume"] = j.State == 0 || j.State == 1 || len(j.Outputs) > 0 || hasCloudCheckpoint(s.checkpointDir(j))
		}
		if j.Total >= 0 {
			r["total_bytes"] = j.Total
			if j.Total > 0 {
				r["progress"] = 100 * float64(j.Done) / float64(j.Total)
			}
		}
		if j.State == 1 && (j.phase == "staging_upload" || j.phase == "hashing_upload") {
			if j.stageTotal > 0 {
				r["stage_done_bytes"] = j.stageDone
				r["stage_total_bytes"] = j.stageTotal
			}
			if j.stageRate != nil && time.Since(j.stageTick) <= 10*time.Second {
				r["stage_rate_bytes_per_sec"] = *j.stageRate
				r["rate_bytes_per_sec"] = *j.stageRate
			}
		}
		rateTTL := 5 * time.Second
		if j.phase == "uploading_cloud" {
			rateTTL = 60 * time.Second
		}
		if j.State == 1 && j.rate != nil && time.Since(j.tick) <= rateTTL {
			r["rate_bytes_per_sec"] = *j.rate
		}
		rows = append(rows, r)
	}
	return rows, nil
}
func (s *control) directAction(uid int, q request) (any, error) {
	s.directMu.Lock()
	if e := s.loadDirect(); e != nil {
		s.directMu.Unlock()
		return nil, e
	}
	j := s.direct[q.Task]
	if j == nil || j.UID != uid {
		s.directMu.Unlock()
		return nil, fail("任务不存在")
	}
	if j.deleting {
		s.directMu.Unlock()
		return nil, fail("正在删除下载文件")
	}
	switch q.Action {
	case "cancel":
		if j.cancel != nil {
			j.cancel()
		}
		s.directMu.Unlock()
		return true, nil
	case "retry":
		defer s.directMu.Unlock()
		if j.State != 4 && j.State != 7 {
			return nil, fail("仅可重试未成功的任务")
		}
		j.State = 0
		j.Problem = ""
		j.Done = 0
		j.Total = -1
		j.rate = nil
		if e := s.saveDirect(j); e != nil {
			return nil, e
		}
		s.runDirect(j, q.Sid)
		return true, nil
	case "discard":
		defer s.directMu.Unlock()
		if j.cancel != nil {
			return nil, fail("请先暂停任务再删除")
		}
		if e := os.RemoveAll(s.checkpointDir(j)); e != nil {
			return nil, e
		}
		if e := os.Remove(filepath.Join(s.directFolder(), j.ID+".json")); e != nil && !errors.Is(e, os.ErrNotExist) {
			return nil, e
		}
		delete(s.direct, j.ID)
		return true, nil
	case "delete_output":
		if j.Action != "copy_to_dsm" || j.cancel != nil {
			s.directMu.Unlock()
			return nil, fail("请先等待或取消下载")
		}
		files := append([]dsmOutput(nil), j.Outputs...)
		j.deleting = true
		s.directMu.Unlock()
		defer func() { s.directMu.Lock(); j.deleting = false; s.directMu.Unlock() }()
		for _, file := range files {
			if e := s.deleteDSMOutput(context.Background(), q.Sid, file); e != nil && !errors.Is(e, os.ErrNotExist) {
				return nil, e
			}
			s.directMu.Lock()
			j.Outputs = j.Outputs[1:]
			e := s.saveDirect(j)
			s.directMu.Unlock()
			if e != nil {
				return nil, e
			}
		}
		return true, nil
	default:
		s.directMu.Unlock()
		return nil, fail("不支持此操作")
	}
}
