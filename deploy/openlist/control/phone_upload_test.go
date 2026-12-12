package main

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path"
	"path/filepath"
	"sync"
	"testing"
	"time"
)

type phoneFixture struct {
	mu            sync.Mutex
	files         map[string][]byte
	writes        int
	lostAck       bool
	rejectUploads bool
}

const testPhoneID = "2b3cae15-b77d-4d20-8bf8-50094da2c062"

func newPhoneFixture(t *testing.T) (*phoneFixture, *control) {
	t.Helper()
	f := &phoneFixture{files: map[string][]byte{}}
	dsm := httptest.NewServer(http.HandlerFunc(f.serve))
	t.Cleanup(dsm.Close)
	return f, &control{root: t.TempDir(), authURL: dsm.URL}
}
func (f *phoneFixture) serve(w http.ResponseWriter, r *http.Request) {
	if r.URL.Query().Get("api") == "SYNO.FileStation.Upload" {
		if e := r.ParseMultipartForm(8 << 20); e != nil {
			http.Error(w, "multipart", http.StatusBadRequest)
			return
		}
		defer r.MultipartForm.RemoveAll()
	}
	m := func(k string) string { return r.FormValue(k) }
	respond := func(data any) { _ = json.NewEncoder(w).Encode(obj{"success": true, "data": data}) }
	reject := func(code int) { _ = json.NewEncoder(w).Encode(obj{"success": false, "error": obj{"code": code}}) }
	uid := map[string]int{"owner-sid": 17, "other-sid": 24}[m("_sid")]
	if uid == 0 {
		reject(119)
		return
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	switch m("api") {
	case "SYNO.FileStation.Info":
		respond(obj{"uid": uid, "is_manager": false})
	case "SYNO.FileStation.CheckPermission":
		if m("path") == "/locked" {
			reject(407)
			return
		}
		if m("version") != "3" ||
			m("overwrite") == "true" && m("create_only") != "false" ||
			m("overwrite") != "true" && m("create_only") != "true" {
			reject(101)
			return
		}
		if _, exists := f.files[path.Join(m("path"), m("filename"))]; exists && m("overwrite") != "true" {
			reject(414)
			return
		}
		respond(obj{})
	case "SYNO.FileStation.Upload":
		file, header, err := r.FormFile("file")
		if err != nil {
			reject(1800)
			return
		}
		defer file.Close()
		if f.rejectUploads || m("path") == "/locked" {
			reject(407)
			return
		}
		if m("create_parents") != "true" {
			reject(101)
			return
		}
		out := path.Join(m("path"), header.Filename)
		if _, exists := f.files[out]; exists && m("overwrite") != "true" {
			reject(1805)
			return
		}
		b, err := io.ReadAll(file)
		if err != nil {
			reject(1803)
			return
		}
		f.files[out] = b
		f.writes++
		if f.lostAck {
			f.lostAck = false
			http.Error(w, "connection", http.StatusBadGateway)
			return
		}
		respond(obj{})
	case "SYNO.FileStation.List":
		var paths []string
		if json.Unmarshal([]byte(m("path")), &paths) != nil || len(paths) != 1 {
			reject(101)
			return
		}
		if b, ok := f.files[paths[0]]; ok {
			respond(obj{"files": []obj{{"path": paths[0], "isdir": false, "additional": obj{"size": len(b)}}}})
		} else {
			reject(408)
		}
	case "SYNO.FileStation.Download":
		b, ok := f.files[m("path")]
		if !ok {
			reject(408)
			return
		}
		w.Header().Set("Content-Disposition", "attachment; filename=fixture")
		_, _ = w.Write(b)
	default:
		reject(103)
	}
}
func phoneDigest(b []byte) string { sum := sha256.Sum256(b); return hex.EncodeToString(sum[:]) }
func phoneCall(t *testing.T, s *control, q request, chunk []byte) phoneReply {
	t.Helper()
	var body []byte
	kind := "application/json"
	if chunk != nil {
		kind = "application/octet-stream"
		q.ChunkSHA256 = phoneDigest(chunk)
	}
	body, e := json.Marshal(q)
	if e != nil {
		t.Fatal(e)
	}
	if chunk != nil {
		body = append(append(body, '\n'), chunk...)
	}
	r := httptest.NewRequest("POST", "/control", bytes.NewReader(body))
	r.Header.Set("Content-Type", kind)
	w := httptest.NewRecorder()
	s.serveControl(w, r)
	var result phoneReply
	if e = json.Unmarshal(w.Body.Bytes(), &result); e != nil {
		t.Fatal(e, w.Body.String())
	}
	return result
}
func phoneExpect(t *testing.T, res phoneReply, code int, state string, offset int64) obj {
	t.Helper()
	if res.Code != code {
		t.Fatalf("wire code %d, want %d: %v", res.Code, code, res)
	}
	data, _ := res.Data.(map[string]any)
	if state != "" && (data["state"] != state || data["offset"] != float64(offset)) {
		t.Fatalf("state/offset %v, want %s %d", data, state, offset)
	}
	return data
}
func phoneWait(t *testing.T, s *control, task string, state string, total int64) obj {
	t.Helper()
	for deadline := time.Now().Add(5 * time.Second); time.Now().Before(deadline); {
		res := phoneCall(t, s, request{Action: "upload_status", Task: task, Sid: "owner-sid"}, nil)
		data := phoneExpect(t, res, 200, "", 0)
		if data["state"] == state {
			return phoneExpect(t, res, 200, state, total)
		}
		if data["state"] != phoneCommitting {
			t.Fatalf("unexpected state: %v (expected %s)", data, state)
		}
		time.Sleep(15 * time.Millisecond)
	}
	t.Fatal("timed out waiting for commit")
	return nil
}

func TestPhoneControlResumesDurablyAndDiscardsOnlyPrivateStaging(t *testing.T) {
	f, s := newPhoneFixture(t)
	content := append(bytes.Repeat([]byte{0, 1, 9, 255}, phoneChunkBytes/4), []byte("completed tail")...)
	owner := request{Task: testPhoneID, Sid: "owner-sid"}
	beg := owner
	beg.Action, beg.Dir, beg.Name, beg.Size, beg.SHA256 = "upload_begin", "/photo/PhotoLibrary/2025/02", "河畔.jpg", int64(len(content)), phoneDigest(content)
	phoneExpect(t, phoneCall(t, s, request{Sid: "owner-sid", Action: "upload_capabilities"}, nil), 200, "", 0)
	phoneExpect(t, phoneCall(t, s, request{Sid: "owner-sid", Action: "home"}, nil), 403, "", 0)
	phoneExpect(t, phoneCall(t, s, request{Sid: "expired", Action: "upload_capabilities"}, nil), 401, "", 0)
	phoneExpect(t, phoneCall(t, s, beg, nil), 200, phoneReceiving, 0)
	chunk := owner
	chunk.Action = "upload_chunk"
	phoneExpect(t, phoneCall(t, s, chunk, content[:phoneChunkBytes-11]), 400, "", 0)
	phoneExpect(t, phoneCall(t, s, chunk, content[:phoneChunkBytes]), 200, phoneReceiving, phoneChunkBytes)
	status := owner
	status.Action = "upload_status"
	status.Sid = "other-sid"
	phoneExpect(t, phoneCall(t, s, status, nil), 404, "", 0)
	remove := status
	remove.Action = "upload_discard"
	phoneExpect(t, phoneCall(t, s, remove, nil), 200, "", 0)
	taskDir := filepath.Join(s.root, "phone-uploads", "17", testPhoneID)
	record, e := os.ReadFile(filepath.Join(taskDir, "record.json"))
	if e != nil || bytes.Contains(record, []byte(owner.Sid)) {
		t.Fatal("journal missing or persisted DSM SID")
	}
	part := filepath.Join(taskDir, "data.part")
	extra, e := os.OpenFile(part, os.O_WRONLY|os.O_APPEND, 0600)
	if e != nil {
		t.Fatal(e)
	}
	_, e = extra.Write([]byte("not acknowledged"))
	_ = extra.Close()
	if e != nil {
		t.Fatal(e)
	}
	s = &control{root: s.root, authURL: s.authURL} // new process; no transient cache, journal survives
	bad := beg
	bad.SHA256 = phoneDigest([]byte("unrelated"))
	phoneExpect(t, phoneCall(t, s, bad, nil), 409, "", 0)
	phoneExpect(t, phoneCall(t, s, beg, nil), 200, phoneReceiving, phoneChunkBytes)
	phoneExpect(t, phoneCall(t, s, chunk, content[:phoneChunkBytes]), 200, phoneReceiving, phoneChunkBytes) // lost ACK replay
	chunk.Offset = phoneChunkBytes
	phoneExpect(t, phoneCall(t, s, chunk, content[phoneChunkBytes:]), 200, phoneReceiving, int64(len(content)))
	commit := owner
	commit.Action = "upload_commit"
	phoneExpect(t, phoneCall(t, s, commit, nil), 200, phoneCommitting, int64(len(content)))
	phoneWait(t, s, testPhoneID, phoneCompleted, int64(len(content)))
	phoneExpect(t, phoneCall(t, s, commit, nil), 200, phoneCompleted, int64(len(content))) // idempotent
	remove.Sid = "owner-sid"
	phoneExpect(t, phoneCall(t, s, remove, nil), 200, "", 0)
	phoneExpect(t, phoneCall(t, s, remove, nil), 200, "", 0)
	if _, e = os.Stat(taskDir); !os.IsNotExist(e) {
		t.Fatalf("spool was not cleared: %v", e)
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.writes != 1 || !bytes.Equal(f.files["/photo/PhotoLibrary/2025/02/河畔.jpg"], content) {
		t.Fatalf("File Station output/writes incorrect: %d", f.writes)
	}
}

func TestPhoneCommitConflictCanRenameWithoutReuploadAndMissingAckChecksOutput(t *testing.T) {
	f, s := newPhoneFixture(t)
	b := []byte("final bytes")
	q := request{Sid: "owner-sid", Task: testPhoneID, Action: "upload_begin", Dir: "/home/Photos", Name: "original.bin", Size: int64(len(b)), SHA256: phoneDigest(b)}
	bad := q
	bad.Dir = "/locked"
	if d := phoneExpect(t, phoneCall(t, s, bad, nil), 400, "", 0); d["dsm_code"] != float64(407) {
		t.Fatal(d)
	}
	phoneExpect(t, phoneCall(t, s, q, nil), 200, phoneReceiving, 0)
	part := q
	part.Action = "upload_chunk"
	phoneExpect(t, phoneCall(t, s, part, b), 200, phoneReceiving, int64(len(b)))
	commit := q
	commit.Action = "upload_commit"
	commit.Name = "unauthorized-rename.bin"
	phoneExpect(t, phoneCall(t, s, commit, nil), 409, "", 0)
	f.mu.Lock()
	f.files["/home/Photos/original.bin"] = []byte("someone else's file")
	f.mu.Unlock()
	commit.Name = ""
	phoneExpect(t, phoneCall(t, s, commit, nil), 200, phoneCommitting, int64(len(b)))
	if data := phoneWait(t, s, testPhoneID, phoneFailed, int64(len(b))); data["dsm_code"] != float64(1805) {
		t.Fatal(data)
	}
	q.Name = "renamed.bin"
	phoneExpect(t, phoneCall(t, s, q, nil), 200, phoneFailed, int64(len(b)))
	f.mu.Lock()
	f.lostAck = true
	f.mu.Unlock()
	commit.Name = q.Name
	phoneExpect(t, phoneCall(t, s, commit, nil), 200, phoneCommitting, int64(len(b)))
	phoneWait(t, s, testPhoneID, phoneCompleted, int64(len(b)))
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.writes != 1 || !bytes.Equal(f.files["/home/Photos/renamed.bin"], b) ||
		string(f.files["/home/Photos/original.bin"]) != "someone else's file" {
		t.Fatal("real destination clobbered or duplicated")
	}
}

func TestPhoneCommitAfterRestartPreservesDifferentAlreadyPresentTarget(t *testing.T) {
	f, s := newPhoneFixture(t)
	b := []byte("my source")
	other := []byte("different")
	q := request{Sid: "owner-sid", Task: testPhoneID, Action: "upload_begin", Dir: "/home/Photos", Name: "occupied.bin", Size: int64(len(b)), SHA256: phoneDigest(b)}
	yes := true
	q.Overwrite = &yes
	phoneExpect(t, phoneCall(t, s, q, nil), 200, phoneReceiving, 0)
	part := q
	part.Action = "upload_chunk"
	phoneExpect(t, phoneCall(t, s, part, b), 200, phoneReceiving, int64(len(b)))
	dir := filepath.Join(s.root, "phone-uploads", "17", testPhoneID)
	job, e := readPhoneJob(dir)
	if e != nil {
		t.Fatal(e)
	}
	job.State = phoneCommitting
	if e = savePhoneJob(dir, job); e != nil {
		t.Fatal(e)
	}
	f.mu.Lock()
	f.files["/home/Photos/occupied.bin"] = other
	f.mu.Unlock()
	status := q
	status.Action = "upload_status"
	if d := phoneExpect(t, phoneCall(t, s, status, nil), 200, phoneFailed, int64(len(b))); d["uncertain"] != true {
		t.Fatal(d)
	}
	commit := q
	commit.Action = "upload_commit"
	phoneExpect(t, phoneCall(t, s, commit, nil), 200, phoneCommitting, int64(len(b)))
	if d := phoneWait(t, s, testPhoneID, phoneFailed, int64(len(b))); d["uncertain"] != true {
		t.Fatal(d)
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.writes != 0 || !bytes.Equal(f.files["/home/Photos/occupied.bin"], other) {
		t.Fatal("ambiguous previously existing file was modified")
	}
}

func TestPhoneExplicitOverwriteAndRemovingAnIncompleteTask(t *testing.T) {
	f, s := newPhoneFixture(t)
	previous := []byte("initial")
	next := []byte("replacement")
	f.files["/data/file.bin"] = previous
	q := request{Sid: "owner-sid", Task: testPhoneID, Action: "upload_begin", Dir: "/data", Name: "file.bin", Size: int64(len(next)), SHA256: phoneDigest(next)}
	if d := phoneExpect(t, phoneCall(t, s, q, nil), 409, "", 0); d["dsm_code"] != float64(414) {
		t.Fatal(d)
	}
	yes := true
	q.Overwrite = &yes
	phoneExpect(t, phoneCall(t, s, q, nil), 200, phoneReceiving, 0)
	chunk := q
	chunk.Action = "upload_chunk"
	phoneExpect(t, phoneCall(t, s, chunk, next), 200, phoneReceiving, int64(len(next)))
	checkStaged := filepath.Join(s.root, "phone-uploads", "17", testPhoneID, "data.part")
	if _, e := os.Stat(checkStaged); e != nil {
		t.Fatal(e)
	}
	remove := q
	remove.Action = "upload_discard"
	phoneExpect(t, phoneCall(t, s, remove, nil), 200, "", 0)
	if _, e := os.Stat(checkStaged); !os.IsNotExist(e) {
		t.Fatal("discard did not remove staged file", e)
	}
	f.mu.Lock()
	unchanged := bytes.Equal(f.files["/data/file.bin"], previous)
	f.mu.Unlock()
	if !unchanged {
		t.Fatal("discard touched the original File Station file")
	}
	phoneExpect(t, phoneCall(t, s, q, nil), 200, phoneReceiving, 0)
	phoneExpect(t, phoneCall(t, s, chunk, next), 200, phoneReceiving, int64(len(next)))
	commit := q
	commit.Action = "upload_commit"
	phoneExpect(t, phoneCall(t, s, commit, nil), 200, phoneCommitting, int64(len(next)))
	phoneWait(t, s, testPhoneID, phoneCompleted, int64(len(next)))
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.writes != 1 || !bytes.Equal(f.files["/data/file.bin"], next) {
		t.Fatal("explicit overwrite was not finalized")
	}
}

func TestPhoneCommitRejectsSourceHashMismatchAndPermissionRevoked(t *testing.T) {
	f, s := newPhoneFixture(t)
	testCases := []struct {
		num     int
		revoked bool
	}{{1, false}, {2, true}}
	for _, tc := range testCases {
		b := []byte("actual bytes")
		task := fmt.Sprintf("2b3cae15-b77d-4d20-8bf8-50094da2c06%d", tc.num)
		sha := phoneDigest(b)
		if !tc.revoked {
			sha = phoneDigest([]byte("wrong"))
		}
		q := request{Sid: "owner-sid", Task: task, Action: "upload_begin", Dir: "/home/Photos", Name: "file.bin", Size: int64(len(b)), SHA256: sha}
		phoneExpect(t, phoneCall(t, s, q, nil), 200, phoneReceiving, 0)
		part := q
		part.Action = "upload_chunk"
		phoneExpect(t, phoneCall(t, s, part, b), 200, phoneReceiving, int64(len(b)))
		f.mu.Lock()
		f.rejectUploads = tc.revoked
		f.mu.Unlock()
		commit := q
		commit.Action = "upload_commit"
		phoneExpect(t, phoneCall(t, s, commit, nil), 200, phoneCommitting, int64(len(b)))
		data := phoneWait(t, s, task, phoneFailed, int64(len(b)))
		if tc.revoked && data["dsm_code"] != float64(407) {
			t.Fatal(data)
		}
		f.mu.Lock()
		if f.writes != 0 || len(f.files) != 0 {
			t.Fatal("unauthorized or mismatched upload landed")
		}
		f.mu.Unlock()
	}
}

func TestPhoneFlexibleChunkUploadAndCapabilities(t *testing.T) {
	f, s := newPhoneFixture(t)
	caps := phoneExpect(t, phoneCall(t, s, request{Sid: "owner-sid", Action: "upload_capabilities"}, nil), 200, "", 0)
	if caps["flexible_chunk"] != true {
		t.Fatalf("expected flexible_chunk=true, got %v", caps)
	}
	payload := make([]byte, (512<<10)+(1<<20)+137)
	for i := range payload {
		payload[i] = byte((i*17 + i/97) & 0xff)
	}
	task := "2b3cae15-b77d-4d20-8bf8-50094da2c099"
	begin := request{Sid: "owner-sid", Task: task, Action: "upload_begin", Dir: "/home/Videos", Name: "flex.bin", Size: int64(len(payload)), SHA256: phoneDigest(payload)}
	phoneExpect(t, phoneCall(t, s, begin, nil), 200, phoneReceiving, 0)

	off1 := 512 << 10
	c1 := request{Sid: "owner-sid", Task: task, Action: "upload_chunk", Offset: 0, ChunkSHA256: phoneDigest(payload[:off1]), Flexible: true}
	phoneExpect(t, phoneCall(t, s, c1, payload[:off1]), 200, phoneReceiving, int64(off1))

	off2 := off1 + (1 << 20)
	c2 := request{Sid: "owner-sid", Task: task, Action: "upload_chunk", Offset: int64(off1), ChunkSHA256: phoneDigest(payload[off1:off2]), Flexible: true}
	phoneExpect(t, phoneCall(t, s, c2, payload[off1:off2]), 200, phoneReceiving, int64(off2))

	c3 := request{Sid: "owner-sid", Task: task, Action: "upload_chunk", Offset: int64(off2), ChunkSHA256: phoneDigest(payload[off2:]), Flexible: true}
	phoneExpect(t, phoneCall(t, s, c3, payload[off2:]), 200, phoneReceiving, int64(len(payload)))

	phoneExpect(t, phoneCall(t, s, request{Sid: "owner-sid", Task: task, Action: "upload_commit", Name: "flex.bin"}, nil), 200, phoneCommitting, int64(len(payload)))
	phoneWait(t, s, task, phoneCompleted, int64(len(payload)))
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.writes != 1 || !bytes.Equal(f.files["/home/Videos/flex.bin"], payload) {
		t.Fatal("flexible mixed-chunk upload did not match original payload")
	}
}
