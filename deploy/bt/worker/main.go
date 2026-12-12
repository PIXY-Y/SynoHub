package main

import (
	"bufio"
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
	"os/signal"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"syscall"
	"time"
)

type task struct {
	ID    string `json:"id"`
	Name  string `json:"name"`
	State string `json:"state"`
	Bytes int64  `json:"bytes"`
	Total int64  `json:"total"`
	Down  int64  `json:"downloadRate"`
	Up    int64  `json:"uploadRate"`
	Path  string `json:"path"`
	Error string `json:"error,omitempty"`
	Flat     bool   `json:"flat,omitempty"`
	Real     string `json:"real,omitempty"`
	OwnerUID int    `json:"ownerUid,omitempty"`
}
type request struct {
	Version                                                                          int
	ID, Action, TaskID, Directory, Magnet, TorrentFile, Destination, DestinationReal string
	DeleteFiles                                                                      bool
}
type queue struct {
	share, private, volumes *os.Root
	controlRoot             string
	engine                  string
	tasks                   []*task
	cgiCh                   chan cgiOp
}

var hashURN = regexp.MustCompile("(?i)^urn:(btih:([a-f0-9]{40}|[a-z2-7]{32})|btmh:1220[a-f0-9]{64})$")

func validMagnet(s string) bool {
	if len(s) > 8192 || !strings.HasPrefix(strings.ToLower(s), "magnet:?") {
		return false
	}
	u, e := url.Parse(s)
	if e != nil {
		return false
	}
	return slices.ContainsFunc(u.Query()["xt"], hashURN.MatchString)
}
func parts(s string) ([]string, error) {
	if s == "" {
		return nil, nil
	}
	a := strings.Split(s, "/")
	for _, p := range a {
		if !segment(p) {
			return nil, errors.New("invalid download subdirectory")
		}
	}
	return a, nil
}
func (q *queue) find(id string) *task {
	for _, s := range q.tasks {
		if s.ID == id {
			return s
		}
	}
	return nil
}
func (q *queue) save() error { return writeJSON(q.private, "tasks.json", q.tasks) }
func (q *queue) load() error {
	b, e := q.private.ReadFile("tasks.json")
	if os.IsNotExist(e) {
		q.tasks = []*task{}
		return nil
	}
	if e != nil {
		return e
	}
	if e = json.Unmarshal(b, &q.tasks); e != nil {
		return e
	}
	for _, s := range q.tasks {
		if !uuid.MatchString(s.ID) {
			return errors.New("invalid saved id")
		}
		switch s.State {
		case "checking", "metadata", "downloading":
			s.State = "queued"
		}
		s.Down = 0
		s.Up = 0
	}
	return nil
}
func (q *queue) publish(state string) error {
	if e := writeJSON(q.share, "status/tasks.json", map[string]any{"version": 1, "tasks": q.tasks}); e != nil {
		return e
	}
	return writeJSON(q.share, "status/worker.json", map[string]any{"version": 1, "state": state, "updatedAt": time.Now().Unix(), "engine": "libtorrent 2.0.11", "removeTask": true, "shareDestinations": true, "controlRoot": q.control()})
}
func (q *queue) publishLegacy(state string) error {
	if q.share == nil {
		return nil
	}
	return q.publish(state)
}
func (q *queue) checkInbox(a *active) error {
	if q.share == nil {
		return nil
	}
	return q.inbox(a)
}
func (q *queue) addPreparedTask(id, suffix string, src []byte, t *task, parent *os.Root) error {
	destName := staging(t)
	if parent == nil {
		var e error
		parent, e = q.folder(t)
		if e != nil {
			return fmt.Errorf("目标目录不可访问，请检查目录和 SynoHubBT 的 DSM 权限：%w", e)
		}
		defer parent.Close()
	}
	if e := parent.Mkdir(destName, 0700); e != nil {
		return fmt.Errorf("目标目录不可写，请为 DSM 内部系统用户 SynoHubBT 授予所选文件夹读写权限：%w", e)
	}
	for _, ext := range []string{".torrent", ".magnet", ".resume"} {
		if _, err := q.private.Lstat(id + ext); !os.IsNotExist(err) {
			parent.Remove(destName)
			return errors.New("task metadata already exists or is inaccessible")
		}
	}
	f, e := q.private.OpenFile(id+suffix, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0600)
	if e != nil {
		parent.Remove(destName)
		return e
	}
	if _, e = f.Write(src); e == nil {
		e = f.Sync()
	}
	if ce := f.Close(); e == nil {
		e = ce
	}
	if e != nil {
		q.private.Remove(id + suffix)
		parent.Remove(destName)
		return e
	}
	q.tasks = append(q.tasks, t)
	return nil
}
func (q *queue) add(r request) error {
	if q.find(r.ID) != nil {
		return nil
	} // accepted before restart
	d, e := parts(r.Directory)
	if e != nil {
		return e
	}
	if (r.Magnet == "") == (r.TorrentFile == "") {
		return errors.New("choose one metadata source")
	}
	var src []byte
	var suffix string
	if r.Magnet != "" {
		if !validMagnet(r.Magnet) {
			return errors.New("invalid magnet info hash")
		}
		src = []byte(r.Magnet)
		suffix = ".magnet"
	} else {
		if r.TorrentFile != r.ID+".torrent" {
			return errors.New("invalid metadata name")
		}
		md, e := openDir(q.share, []string{"metadata"}, false)
		if e != nil {
			return e
		}
		defer md.Close()
		i, e := md.Lstat(r.TorrentFile)
		if e != nil || !i.Mode().IsRegular() || i.Size() > 4<<20 {
			return errors.New("invalid torrent metadata file")
		}
		f, e := md.Open(r.TorrentFile)
		if e != nil {
			return e
		}
		defer f.Close()
		if e = regular(f); e != nil {
			return e
		}
		src, e = io.ReadAll(io.LimitReader(f, (4<<20)+1))
		if e != nil || len(src) < 2 || len(src) > 4<<20 || src[0] != 'd' || src[len(src)-1] != 'e' {
			return errors.New("invalid torrent metadata")
		}
		suffix = ".torrent"
	}
	var parent *os.Root
	t := &task{ID: r.ID, Name: r.ID, State: "queued", Flat: true, Path: filepath.Join(q.control(), "downloads", r.Directory)}
	if r.Destination != "" {
		if r.Directory != "" {
			return errors.New("choose one destination")
		}
		t.Path, t.Real = r.Destination, r.DestinationReal
		parent, e = q.folder(t)
	} else {
		parent, e = openDir(q.share, append([]string{"downloads"}, d...), true)
	}
	if e != nil {
		return fmt.Errorf("目标目录不可访问，请检查目录和 SynoHubBT 的 DSM 权限：%w", e)
	}
	defer parent.Close()
	return q.addPreparedTask(r.ID, suffix, src, t, parent)
}

type active struct {
	id                string
	cmd               *exec.Cmd
	removing          bool
	removeDeleteFiles bool
	removeReply       chan cgiResult
}

var waitForExit = errors.New("waiting for BT engine to stop")

func (q *queue) handle(r request, a *active) error {
	if r.Version != 1 || !uuid.MatchString(r.ID) {
		return errors.New("invalid command")
	}
	if r.Action == "add" {
		return q.add(r)
	}
	t := q.find(r.TaskID)
	if t == nil {
		if r.Action == "remove" && uuid.MatchString(r.TaskID) {
			return nil
		}
		return errors.New("task not found")
	}
	if a != nil && a.id == t.ID && a.removing && r.Action != "remove" {
		return errors.New("task removal in progress")
	}
	switch r.Action {
	case "remove":
		if a != nil && a.id == t.ID {
			if !a.removing {
				if e := a.cmd.Process.Signal(syscall.SIGTERM); e != nil && !errors.Is(e, os.ErrProcessDone) {
					return e
				}
				a.removing = true
			}
			t.State = "paused"
			t.Down = 0
			t.Up = 0
			return waitForExit
		}
		return q.remove(t, r.DeleteFiles)
	case "pause":
		if t.State == "completed" || t.State == "failed" {
			return errors.New("task already finished")
		}
		if a != nil && a.id == t.ID {
			if err := a.cmd.Process.Signal(syscall.SIGTERM); err != nil && !errors.Is(err, os.ErrProcessDone) {
				return err
			}
		}
		t.State = "paused"
		t.Up = 0
		t.Down = 0
	case "resume":
		if t.State != "paused" {
			return errors.New("only paused tasks can resume")
		}
		t.State = "queued"
	default:
		return errors.New("unknown command")
	}
	return nil
}
func (q *queue) inbox(a *active) error {
	dir, e := q.share.Open("inbox")
	if e != nil {
		return e
	}
	names, e := dir.Readdirnames(-1)
	dir.Close()
	if e != nil {
		return e
	}
	slices.Sort(names)
	for _, n := range names {
		id, ok := strings.CutSuffix(n, ".json")
		if !ok || !uuid.MatchString(id) {
			continue
		}
		f := "inbox/" + n
		if _, e = q.share.Stat("status/" + n); os.IsNotExist(e) {
			b, x := readSmall(q.share, f)
			var r request
			if x == nil {
				x = json.Unmarshal(b, &r)
			}
			if x == nil && r.ID != id {
				x = errors.New("command id mismatch")
			}
			if x == nil {
				x = q.handle(r, a)
			}
			if errors.Is(x, waitForExit) {
				if e = q.save(); e != nil {
					return e
				}
				continue
			}
			receipt := map[string]any{"version": 1, "id": id, "state": "accepted"}
			var keep keepNotice
			if errors.As(x, &keep) {
				receipt["retainedPath"] = string(keep)
				x = nil
			}
			if x != nil {
				receipt["state"] = "failed"
				receipt["error"] = x.Error()
			} else {
				if e = q.save(); e != nil {
					return e
				}
				if e = q.publish("ready"); e != nil {
					return e
				}
			}
			if e = writeJSON(q.share, "status/"+n, receipt); e != nil {
				return e
			}
		} else if e != nil {
			return e
		}
		if e = q.share.Remove(f); e != nil {
			return e
		}
		e = q.share.Remove("metadata/" + id + ".torrent")
		if e != nil && !os.IsNotExist(e) {
			return e
		}
	}
	return nil
}

type progress struct {
	State, Name, Error              string
	Done, Total, Speed, UploadSpeed int64
}
type event struct {
	p    progress
	exit bool
	code int
}

func (q *queue) launch(t *task, ch chan<- event) (*active, error) {
	dest, e := q.engineDir(t)
	if e != nil {
		return nil, e
	}
	defer dest.Close()
	flag, suffix := "--torrent", ".torrent"
	if _, e = q.private.Lstat(t.ID + suffix); os.IsNotExist(e) {
		flag, suffix = "--magnet-file", ".magnet"
	}
	path := q.absoluteFolder(t)
	if t.Flat {
		path = filepath.Join(path, staging(t))
	}
	cmd := exec.Command(q.engine, flag, filepath.Join(q.private.Name(), t.ID+suffix), "--dest", path, "--resume", filepath.Join(q.private.Name(), t.ID+".resume"))
	cmd.SysProcAttr = &syscall.SysProcAttr{Pdeathsig: syscall.SIGTERM}
	out, e := cmd.StdoutPipe()
	if e != nil {
		return nil, e
	}
	if e = cmd.Start(); e != nil {
		return nil, e
	}
	go func() {
		sc := bufio.NewScanner(out)
		sc.Buffer(make([]byte, 4096), 1<<20)
		for sc.Scan() {
			var p progress
			if json.Unmarshal(sc.Bytes(), &p) == nil && p.State != "" {
				ch <- event{p: p}
			}
		}
		e := cmd.Wait()
		code := 0
		if e != nil {
			code = 1
			var ex *exec.ExitError
			if errors.As(e, &ex) {
				code = ex.ExitCode()
			}
		}
		ch <- event{exit: true, code: code}
	}()
	return &active{id: t.ID, cmd: cmd}, nil
}
func (q *queue) finish(t *task) {
	if e := q.publishFiles(t); e != nil {
		t.State = "failed"
		t.Error = e.Error()
	} else {
		t.State = "completed"
	}
}
func (q *queue) loop(ctx context.Context, guard func() error) error {
	if e := q.load(); e != nil {
		return e
	}
	for _, t := range q.tasks {
		if t.State == "publishing" {
			q.finish(t)
		}
	}
	if e := q.save(); e != nil {
		return e
	}
	if e := q.checkInbox(nil); e != nil {
		return e
	}
	if e := q.publishLegacy("ready"); e != nil {
		return e
	}
	// start-stop-status gives every launch a unique ID; a leftover heartbeat is not a ready acknowledgement.
	if e := atomic(q.private, "worker.ready", []byte(fmt.Sprintf("%d:%s\n", os.Getpid(), os.Getenv("SYNOHUB_RUN_ID")))); e != nil {
		return e
	}
	defer q.private.Remove("worker.ready")
	ticks := time.NewTicker(2 * time.Second)
	defer ticks.Stop()
	ch := make(chan event, 16)
	var a *active
	defer func() {
		if a != nil {
			if a.removeReply != nil {
				a.removeReply <- cgiResult{err: errors.New("BT 服务正在停止")}
				a.removeReply = nil
			}
			a.cmd.Process.Signal(syscall.SIGTERM)
			timer := time.NewTimer(25 * time.Second)
			defer timer.Stop()
			for {
				select {
				case ev := <-ch:
					if ev.exit {
						goto done
					}
				case <-timer.C:
					a.cmd.Process.Kill()
					goto done
				}
			}
		}
	done:
		q.save()
		_ = q.publishLegacy("stopped")
	}()
	checked := time.Now()
	for {
		if a == nil {
			for _, t := range q.tasks {
				if t.State == "queued" {
					var e error
					a, e = q.launch(t, ch)
					if e != nil {
						t.State = "failed"
						t.Error = "Engine or task destination unavailable"
					} else {
						t.State = "checking"
					}
					if e = q.save(); e != nil {
						return e
					}
					break
				}
			}
		}
		select {
		case <-ctx.Done():
			return nil
		case op := <-q.cgiCh:
			res, deferred := q.handleCGI(op, a)
			if !deferred {
				op.reply <- res
			}
		case <-ticks.C:
			if guard != nil && time.Since(checked) >= time.Minute {
				if e := guard(); e != nil {
					return e
				}
				checked = time.Now()
			}
			if e := q.checkInbox(a); e != nil {
				return e
			}
			if e := q.publishLegacy("ready"); e != nil {
				return e
			}
		case ev := <-ch:
			t := q.find(a.id)
			if ev.exit {
				switch {
				case a.removing && a.removeReply != nil:
					retained := ""
					err := q.remove(t, a.removeDeleteFiles)
					var keep keepNotice
					if errors.As(err, &keep) {
						retained = string(keep)
						err = nil
					}
					var saveErr error
					if err == nil {
						saveErr = q.save()
						_ = q.publishLegacy("ready")
					}
					if err != nil {
						a.removeReply <- cgiResult{err: err}
					} else if saveErr != nil {
						a.removeReply <- cgiResult{err: saveErr}
					} else {
						res := map[string]any{"version": 1, "id": t.ID, "state": "accepted"}
						if retained != "" {
							res["retainedPath"] = retained
						}
						a.removeReply <- cgiResult{data: res}
					}
					t = nil
				case a.removing:
					t.State = "paused"
				case ev.code == 0 && t.State == "publishing":
					q.finish(t)
				case ev.code == 0 && t.State == "completed":
				case ev.code == 75 && (t.State == "queued" || t.State == "paused"):
				default:
					t.State = "failed"
					if t.Error == "" {
						t.Error = "BT engine stopped before completion"
					}
				}
				if t != nil {
					t.Down = 0
					t.Up = 0
				}
				a = nil
				if e := q.save(); e != nil {
					return e
				}
			} else {
				p := ev.p
				if segment(p.Name) {
					t.Name = p.Name
				}
				if t.State != "paused" && t.State != "queued" {
					switch p.State {
					case "checking", "metadata", "downloading", "completed", "failed":
						t.State = p.State
						if p.State == "completed" && t.Flat {
							t.State = "publishing"
							if e := q.save(); e != nil {
								return e
							}
						}
					}
				}
				if p.State != "failed" {
					t.Bytes = p.Done
					t.Total = p.Total
					t.Down = p.Speed
					t.Up = p.UploadSpeed
				}
				if p.State == "failed" {
					t.Error = "BT engine rejected the metadata or storage operation"
				}
			}
		}
	}
}
func run() error {
	if len(os.Args) != 2 {
		return errors.New("use check or run")
	}
	mode := os.Args[1]
	if mode != "run" && mode != "check" && mode != "prepare-central" && mode != "audit-legacy" && mode != "audit-central" {
		return errors.New("use check or run")
	}
	if os.Geteuid() == 0 {
		return errors.New("use the DSM package service account")
	}
	if mode == "audit-legacy" {
		p, e := legacyPath()
		if e != nil {
			return e
		}
		return guardDir(p)
	}
	if mode == "audit-central" {
		share, e := filepath.EvalSymlinks(base + "/shares/SynoHub")
		if e != nil {
			return e
		}
		return guardDir(filepath.Join(share, "BT"))
	}
	if mode == "prepare-central" {
		_, _, e := centralLayout()
		return e
	}
	v := base + "/var/private"
	if e := os.Mkdir(v, 0700); e != nil && !os.IsExist(e) {
		return e
	}
	private, e := os.OpenRoot(v)
	if e != nil {
		return e
	}
	defer private.Close()
	if e = private.Chmod(".", 0700); e != nil {
		return e
	}
	control, p, e := layout(private)
	var shared *os.Root
	var guard func() error
	if e == nil {
		e = guardDir(p)
	}
	if e == nil {
		shared, e = os.OpenRoot(p)
	}
	if e == nil {
		defer shared.Close()
		for _, s := range []string{"inbox", "status", "metadata", "downloads"} {
			d, err := openDir(shared, []string{s}, true)
			if err != nil {
				e = err
				break
			}
			d.Close()
		}
	}
	if e == nil {
		e = guardDir(p)
	}
	if e == nil {
		guard = func() error { return guardDir(p) }
		if e = atomic(private, "bt-layout", []byte(control+"\n")); e != nil {
			return e
		}
		if e = atomic(private, "bt-heartbeat-path", []byte(filepath.Join(p, "status", "worker.json")+"\n")); e != nil {
			return e
		}
	} else {
		fmt.Fprintln(os.Stderr, "legacy shared queue disabled; serving authenticated DSM CGI only:", e)
		if control == "" {
			control = centralControl
		}
		if shared != nil {
			shared.Close()
			shared = nil
		}
	}
	if os.Args[1] == "check" {
		return nil
	}
	lock, e := private.OpenFile("worker.lock", os.O_CREATE|os.O_RDWR, 0600)
	if e != nil {
		return e
	}
	defer lock.Close()
	if e = syscall.Flock(int(lock.Fd()), syscall.LOCK_EX|syscall.LOCK_NB); e != nil {
		return e
	}
	sock := filepath.Join(base, "var", "control.sock")
	if st, err := os.Lstat(sock); err == nil {
		if st.Mode()&os.ModeSocket == 0 {
			return errors.New("unexpected file at package socket path")
		}
		if err = os.Remove(sock); err != nil {
			return err
		}
	} else if !os.IsNotExist(err) {
		return err
	}
	ln, e := net.Listen("unix", sock)
	if e != nil {
		return e
	}
	defer ln.Close()
	if e = os.Chmod(sock, 0666); e != nil {
		return e
	}
	cgiCh := make(chan cgiOp, 16)
	srv := &http.Server{
		Handler:           http.HandlerFunc((&cgiServer{dsm: newDSMClient(), ch: cgiCh}).serve),
		ReadHeaderTimeout: 5 * time.Second,
	}
	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGTERM, syscall.SIGINT)
	defer stop()
	go func() {
		<-ctx.Done()
		c, cancel := context.WithTimeout(context.Background(), 20*time.Second)
		defer cancel()
		_ = srv.Shutdown(c)
	}()
	go func() {
		if err := srv.Serve(ln); err != nil && !errors.Is(err, http.ErrServerClosed) {
			fmt.Fprintln(os.Stderr, "cgi server error:", err)
			stop()
		}
	}()
	return (&queue{share: shared, private: private, controlRoot: control, engine: base + "/target/bin/bt-engine", cgiCh: cgiCh}).loop(ctx, guard)
}
func main() {
	if e := run(); e != nil {
		fmt.Fprintln(os.Stderr, e)
		os.Exit(1)
	}
}
