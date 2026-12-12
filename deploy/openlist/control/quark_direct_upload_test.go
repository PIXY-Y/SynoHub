package main

import (
	"bytes"
	"context"
	"crypto/md5"
	"crypto/sha1"
	"encoding/base64"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"
)

func rangeSourceServer(t *testing.T, folder, name string, payload []byte, allowRange bool) *httptest.Server {
	t.Helper()
	filePath := folder + "/" + name
	fileRow := obj{"name": name, "path": filePath, "isdir": false, "additional": obj{"size": len(payload)}}
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var apiMethod string
		var sid string
		var selJSON string
		var mode string
		if r.Method == http.MethodPost {
			_ = r.ParseForm()
			apiMethod = r.FormValue("api") + ":" + r.FormValue("method")
			sid = r.FormValue("_sid")
			selJSON = r.FormValue("path")
			mode = r.FormValue("mode")
		} else {
			q := r.URL.Query()
			apiMethod = q.Get("api") + ":" + q.Get("method")
			sid = q.Get("_sid")
			if sid == "" {
				if ck, err := r.Cookie("id"); err == nil {
					sid = ck.Value
				}
			}
			selJSON = q.Get("path")
			mode = q.Get("mode")
		}
		if sid != "fixture-auth" {
			w.WriteHeader(http.StatusForbidden)
			return
		}
		switch apiMethod {
		case "SYNO.FileStation.List:getinfo":
			var sel []string
			_ = json.Unmarshal([]byte(selJSON), &sel)
			if len(sel) == 1 && sel[0] == filePath {
				_ = json.NewEncoder(w).Encode(obj{"success": true, "data": obj{"files": []obj{fileRow}}})
				return
			}
			_ = json.NewEncoder(w).Encode(obj{"success": false, "error": obj{"code": 407}})
		case "SYNO.FileStation.Download:download":
			if mode != "download" {
				w.WriteHeader(http.StatusBadRequest)
				return
			}
			w.Header().Set("Content-Disposition", fmt.Sprintf(`attachment; filename="%s"`, name))
			w.Header().Set("Content-Type", "application/octet-stream")
			if allowRange {
				if rng := r.Header.Get("Range"); strings.HasPrefix(rng, "bytes=") {
					parts := strings.Split(strings.TrimPrefix(rng, "bytes="), "-")
					start, _ := strconv.Atoi(parts[0])
					end, _ := strconv.Atoi(parts[1])
					if end >= len(payload) {
						end = len(payload) - 1
					}
					slice := payload[start : end+1]
					w.Header().Set("Content-Range", fmt.Sprintf("bytes %d-%d/%d", start, end, len(payload)))
					w.Header().Set("Content-Length", strconv.Itoa(len(slice)))
					w.WriteHeader(http.StatusPartialContent)
					_, _ = w.Write(slice)
					return
				}
			}
			w.Header().Set("Content-Length", strconv.Itoa(len(payload)))
			_, _ = w.Write(payload)
		default:
			w.WriteHeader(http.StatusNotFound)
		}
	}))
	t.Cleanup(srv.Close)
	return srv
}

type mockQuarkState struct {
	mu                 sync.Mutex
	folderItems        []obj
	rapidFinish        bool
	failOncePart       int
	conflictOncePart   int
	partThread         int
	ossPartDelay       time.Duration
	rotatePuus         string
	sawCookies         []string
	sawParallelUpload  bool
	sawMD5             string
	sawSHA1            string
	partAuthMetas      map[int]string
	partHashCtxHeaders map[int]string
	inFlight           int
	maxInFlight        int
	parts              map[int][]byte
	committedXML       string
	callbackHdr        string
	finished           bool
}

var mockPartNumRe = regexp.MustCompile(`partNumber=(\d+)`)

func startMockQuarkAndOSS(t *testing.T, st *mockQuarkState) (apiSrv, ossSrv *httptest.Server) {
	t.Helper()
	if st.parts == nil {
		st.parts = map[int][]byte{}
	}
	if st.partAuthMetas == nil {
		st.partAuthMetas = map[int]string{}
	}
	if st.partHashCtxHeaders == nil {
		st.partHashCtxHeaders = map[int]string{}
	}
	partThread := st.partThread
	if partThread <= 0 {
		partThread = 4
	}
	ossSrv = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.Method {
		case http.MethodPut:
			pn, _ := strconv.Atoi(r.URL.Query().Get("partNumber"))
			if r.ContentLength <= 0 {
				t.Errorf("missing explicit Content-Length on OSS PUT part %d: %d", pn, r.ContentLength)
			}
			st.mu.Lock()
			st.inFlight++
			if st.inFlight > st.maxInFlight {
				st.maxInFlight = st.inFlight
			}
			delay := st.ossPartDelay
			parallel := st.sawParallelUpload
			st.mu.Unlock()

			if delay > 0 {
				time.Sleep(delay)
			}
			data, _ := io.ReadAll(r.Body)

			st.mu.Lock()
			st.inFlight--
			if !parallel {
				expectedPart := len(st.parts) + 1
				if pn != expectedPart {
					st.mu.Unlock()
					w.WriteHeader(http.StatusBadRequest)
					_, _ = w.Write([]byte(fmt.Sprintf(`<?xml version="1.0" encoding="UTF-8"?><Error><Code>PartNotSequential</Code><PartNumber>%d</PartNumber></Error>`, pn)))
					return
				}
			}
			if st.failOncePart == pn {
				st.failOncePart = 0
				st.mu.Unlock()
				w.WriteHeader(http.StatusInternalServerError)
				_, _ = w.Write([]byte("transient oss error"))
				return
			}
			if st.conflictOncePart == pn {
				st.conflictOncePart = 0
				st.parts[pn] = data
				st.partHashCtxHeaders[pn] = r.Header.Get("X-Oss-Hash-Ctx")
				st.mu.Unlock()
				w.WriteHeader(http.StatusConflict)
				_, _ = w.Write([]byte(fmt.Sprintf(`<?xml version="1.0" encoding="UTF-8"?><Error><Code>PartAlreadyExist</Code><PartNumber>%d</PartNumber><PartEtag>"etag-%d"</PartEtag></Error>`, pn, pn)))
				return
			}
			st.parts[pn] = data
			st.partHashCtxHeaders[pn] = r.Header.Get("X-Oss-Hash-Ctx")
			st.mu.Unlock()
			w.Header().Set("Etag", fmt.Sprintf(`"etag-%d"`, pn))
			w.WriteHeader(http.StatusOK)
		case http.MethodPost:
			xmlBytes, _ := io.ReadAll(r.Body)
			st.mu.Lock()
			st.committedXML = string(xmlBytes)
			st.callbackHdr = r.Header.Get("x-oss-callback")
			st.mu.Unlock()
			w.WriteHeader(http.StatusOK)
		default:
			w.WriteHeader(http.StatusMethodNotAllowed)
		}
	}))
	t.Cleanup(ossSrv.Close)

	apiSrv = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		st.mu.Lock()
		st.sawCookies = append(st.sawCookies, r.Header.Get("Cookie"))
		if st.rotatePuus != "" && r.URL.Path == "/file/sort" {
			http.SetCookie(w, &http.Cookie{Name: "__puus", Value: st.rotatePuus})
			st.rotatePuus = ""
		}
		st.mu.Unlock()

		switch r.URL.Path {
		case "/file/sort":
			_ = json.NewEncoder(w).Encode(obj{
				"status":   200,
				"code":     0,
				"data":     obj{"list": st.folderItems},
				"metadata": obj{"_total": len(st.folderItems)},
			})
		case "/file/upload/pre":
			var req obj
			_ = json.NewDecoder(r.Body).Decode(&req)
			par, _ := req["parallel_upload"].(bool)
			st.mu.Lock()
			st.sawParallelUpload = par
			st.mu.Unlock()
			_ = json.NewEncoder(w).Encode(obj{
				"status": 200,
				"code":   0,
				"data": obj{
					"task_id":    "q-task-1",
					"finish":     false,
					"upload_id":  "up-id-1",
					"obj_key":    "obj/key.bin",
					"upload_url": "http://mock-oss.example.com",
					"bucket":     "mock-bucket",
					"callback":   obj{"callbackUrl": "https://cb.example.com", "callbackBody": "x=1"},
					"auth_info":  "auth-info-1",
				},
				"metadata": obj{
					"part_thread": partThread,
					"part_size":   256 * 1024,
				},
			})
		case "/file/update/hash":
			var req obj
			_ = json.NewDecoder(r.Body).Decode(&req)
			st.mu.Lock()
			st.sawMD5, _ = req["md5"].(string)
			st.sawSHA1, _ = req["sha1"].(string)
			fin := st.rapidFinish
			st.mu.Unlock()
			_ = json.NewEncoder(w).Encode(obj{
				"status": 200,
				"code":   0,
				"data":   obj{"finish": fin},
			})
		case "/file/upload/auth":
			var req obj
			_ = json.NewDecoder(r.Body).Decode(&req)
			meta, _ := req["auth_meta"].(string)
			if !strings.Contains(meta, "/mock-bucket/obj/key.bin") {
				t.Errorf("unexpected auth_meta: %s", meta)
			}
			if m := mockPartNumRe.FindStringSubmatch(meta); len(m) == 2 {
				pn, _ := strconv.Atoi(m[1])
				st.mu.Lock()
				st.partAuthMetas[pn] = meta
				st.mu.Unlock()
			}
			_ = json.NewEncoder(w).Encode(obj{
				"status": 200,
				"code":   0,
				"data":   obj{"auth_key": "OSS key:sig"},
			})
		case "/file/upload/finish":
			st.mu.Lock()
			st.finished = true
			st.mu.Unlock()
			_ = json.NewEncoder(w).Encode(obj{"status": 200, "code": 0})
		default:
			w.WriteHeader(http.StatusNotFound)
		}
	}))
	t.Cleanup(apiSrv.Close)
	return apiSrv, ossSrv
}

func setupQuarkFixture(t *testing.T, payload []byte, allowRange bool, st *mockQuarkState) (*testWorker, *httptest.Server, *httptest.Server) {
	t.Helper()
	f := fixture(t)
	f.stor = []storage{
		f.stor[0],
		{Mount: "/SynoHub/66/Quark", Driver: "Quark", Status: "work", Addition: `{"cookie":"__puus=initial; b=2","root_folder_id":"0"}`},
	}
	f.authURL = rangeSourceServer(t, "/home", "movie.bin", payload, allowRange).URL
	apiSrv, ossSrv := startMockQuarkAndOSS(t, st)
	f.quarkAPIBase = apiSrv.URL
	f.quarkOSSBase = ossSrv.URL
	f.identityTransport = nil
	return f, apiSrv, ossSrv
}

func TestQuarkHashCtxMatchesSHA1StateAndSplits64BitNlNh(t *testing.T) {
	prefix := bytes.Repeat([]byte("HashCtxPrefix64B"), 1024) // 16 KiB (multiple of 64B)
	h := sha1.New()
	h.Write(prefix)
	ctx, err := snapshotSHA1HashCtx(h)
	if err != nil {
		t.Fatal(err)
	}
	if ctx.HashType != "sha1" || ctx.Data != "" || ctx.Num != "0" {
		t.Fatalf("unexpected static fields: %+v", ctx)
	}
	wantBits := uint64(len(prefix)) * 8
	if ctx.Nl != strconv.FormatUint(wantBits, 10) || ctx.Nh != "0" {
		t.Fatalf("unexpected bit counts: Nl=%s Nh=%s wantNl=%d", ctx.Nl, ctx.Nh, wantBits)
	}
	if ctx.H0 == "0" && ctx.H1 == "0" {
		t.Fatalf("expected non-zero SHA-1 h0..h4 state, got %+v", ctx)
	}

	// Simulate > 536 MB processed bytes (600 MiB) to verify 64-bit bit split into Nl + Nh.
	simState := make([]byte, 96)
	binary.BigEndian.PutUint32(simState[4:8], 0x11223344)
	binary.BigEndian.PutUint32(simState[8:12], 0x55667788)
	binary.BigEndian.PutUint32(simState[12:16], 0x99AABBCC)
	binary.BigEndian.PutUint32(simState[16:20], 0xDDEEFF00)
	binary.BigEndian.PutUint32(simState[20:24], 0xCAFEBABE)
	const sixHundredMiB = uint64(600) << 20
	binary.BigEndian.PutUint64(simState[88:96], sixHundredMiB)

	largeCtx, err := hashCtxFromSHA1Binary(simState)
	if err != nil {
		t.Fatal(err)
	}
	totalBits := sixHundredMiB * 8
	wantNl := uint32(totalBits & 0xFFFFFFFF)
	wantNh := uint32(totalBits >> 32)
	if wantNh == 0 {
		t.Fatal("test fixture expected non-zero Nh")
	}
	if largeCtx.Nl != strconv.FormatUint(uint64(wantNl), 10) || largeCtx.Nh != strconv.FormatUint(uint64(wantNh), 10) {
		t.Fatalf("64-bit split mismatch: got Nl=%s Nh=%s want Nl=%d Nh=%d", largeCtx.Nl, largeCtx.Nh, wantNl, wantNh)
	}
	if largeCtx.H0 != strconv.FormatUint(0x11223344, 10) || largeCtx.H4 != strconv.FormatUint(0xCAFEBABE, 10) {
		t.Fatalf("unexpected extracted H0/H4: %+v", largeCtx)
	}
}

func TestQuarkDirectUploadParallelWithHashCtxAndRetry(t *testing.T) {
	payload := bytes.Repeat([]byte("QuarkChunkData-0123456789ABCDEF!"), 25_000) // 800,000 bytes -> 4 parts @ 256 KiB
	st := &mockQuarkState{
		folderItems: []obj{
			{"fid": "dir-sub", "file_name": "SubFolder", "file": false},
		},
		failOncePart:     2,
		conflictOncePart: 3,
		partThread:       4,
		ossPartDelay:     40 * time.Millisecond,
		rotatePuus:       "rotated-puus",
	}
	f, _, _ := setupQuarkFixture(t, payload, true, st)

	var phases []string
	var stages [][2]int64
	var progressUpdates [][2]int64
	q := request{Sid: "fixture-auth", Dir: "/home", Name: "movie.bin", Destination: "/SynoHub/66/Quark/SubFolder"}
	hooks := uploadHooks{
		phase: func(p string) { phases = append(phases, p) },
		stage: func(d, tot int64) { stages = append(stages, [2]int64{d, tot}) },
	}
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	if err := f.runDSMUploadWithHooks(ctx, 66, q, func(d, tot int64) {
		progressUpdates = append(progressUpdates, [2]int64{d, tot})
	}, hooks); err != nil {
		t.Fatal(err)
	}

	if !st.sawParallelUpload {
		t.Fatal("expected /file/upload/pre to include parallel_upload=true")
	}
	if st.maxInFlight < 2 {
		t.Fatalf("expected concurrent OSS part uploads (maxInFlight >= 2), got %d", st.maxInFlight)
	}
	if len(phases) != 2 || phases[0] != "hashing_upload" || phases[1] != "uploading_cloud" {
		t.Fatalf("unexpected phases: %v", phases)
	}
	if len(stages) == 0 || stages[len(stages)-1] != [2]int64{int64(len(payload)), int64(len(payload))} {
		t.Fatalf("expected final stage total, got %v", stages)
	}
	last := progressUpdates[len(progressUpdates)-1]
	if last != [2]int64{int64(len(payload)), int64(len(payload))} {
		t.Fatalf("expected final progress, got %v", last)
	}

	// Verify X-Oss-Hash-Ctx omitted on part 1 and exact incremental SHA-1 state on parts 2..4.
	if st.partHashCtxHeaders[1] != "" || strings.Contains(st.partAuthMetas[1], "X-Oss-Hash-Ctx:") {
		t.Fatalf("part 1 must not send X-Oss-Hash-Ctx, got hdr=%q meta=%q", st.partHashCtxHeaders[1], st.partAuthMetas[1])
	}
	const partSize = 256 * 1024
	for p := 2; p <= 4; p++ {
		prefixEnd := (p - 1) * partSize
		h := sha1.New()
		h.Write(payload[:prefixEnd])
		wantCtx, err := snapshotSHA1HashCtx(h)
		if err != nil {
			t.Fatal(err)
		}
		wantEncoded, err := encodeQuarkHashCtx(wantCtx)
		if err != nil {
			t.Fatal(err)
		}
		if st.partHashCtxHeaders[p] != wantEncoded {
			t.Fatalf("part %d X-Oss-Hash-Ctx mismatch: got %q want %q", p, st.partHashCtxHeaders[p], wantEncoded)
		}
		if !strings.Contains(st.partAuthMetas[p], "X-Oss-Hash-Ctx:"+wantEncoded+"\n") {
			t.Fatalf("part %d auth_meta missing X-Oss-Hash-Ctx line: %q", p, st.partAuthMetas[p])
		}
	}

	mSum := md5.Sum(payload)
	sSum := sha1.Sum(payload)
	if st.sawMD5 != hex.EncodeToString(mSum[:]) || st.sawSHA1 != hex.EncodeToString(sSum[:]) {
		t.Fatalf("hash mismatch: md5=%s sha1=%s", st.sawMD5, st.sawSHA1)
	}

	var rebuilt bytes.Buffer
	for p := 1; p <= 4; p++ {
		part, ok := st.parts[p]
		if !ok {
			t.Fatalf("missing uploaded part %d", p)
		}
		rebuilt.Write(part)
	}
	if !bytes.Equal(rebuilt.Bytes(), payload) {
		t.Fatal("reassembled uploaded parts do not match original payload")
	}
	for p := 1; p <= 4; p++ {
		if !strings.Contains(st.committedXML, fmt.Sprintf("<PartNumber>%d</PartNumber>\n<ETag>\"etag-%d\"</ETag>", p, p)) {
			t.Fatalf("missing part %d in commit XML: %s", p, st.committedXML)
		}
	}
	cbRaw, err := base64.StdEncoding.DecodeString(st.callbackHdr)
	if err != nil || !strings.Contains(string(cbRaw), "callbackUrl") {
		t.Fatalf("invalid x-oss-callback: %v %q", err, string(cbRaw))
	}
	if !st.finished {
		t.Fatal("upFinish was not called")
	}
	sawRotated := false
	for _, ck := range st.sawCookies {
		if strings.Contains(ck, "__puus=rotated-puus") {
			sawRotated = true
			break
		}
	}
	if !sawRotated {
		t.Fatalf("expected rotated __puus cookie in subsequent calls, saw %v", st.sawCookies)
	}
	refreshed := false
	for _, ev := range f.events {
		if ev.path == "fs/list" && ev.body["path"] == "/SynoHub/66/Quark/SubFolder" && ev.body["refresh"] == true {
			refreshed = true
			break
		}
	}
	if !refreshed {
		t.Fatal("expected OpenList directory refresh after Quark direct upload")
	}
}

func TestQuarkDirectUploadSequentialWhenPartThreadIsOne(t *testing.T) {
	payload := bytes.Repeat([]byte("seq-part-thread-1-"), 38_000) // ~684 KB -> 3 parts
	st := &mockQuarkState{
		partThread:   1,
		ossPartDelay: 25 * time.Millisecond,
	}
	f, _, _ := setupQuarkFixture(t, payload, false, st)

	q := request{Sid: "fixture-auth", Dir: "/home", Name: "movie.bin", Destination: "/SynoHub/66/Quark"}
	if err := f.runDSMUpload(context.Background(), 66, q, func(int64, int64) {}); err != nil {
		t.Fatal(err)
	}
	if st.maxInFlight != 1 {
		t.Fatalf("expected single in-flight upload when part_thread=1, got %d", st.maxInFlight)
	}
	var rebuilt bytes.Buffer
	for p := 1; p <= 3; p++ {
		rebuilt.Write(st.parts[p])
	}
	if !bytes.Equal(rebuilt.Bytes(), payload) {
		t.Fatal("sequential parts did not reconstruct original payload")
	}
}

func TestQuarkDirectUploadRapidMatchSkipsOSS(t *testing.T) {
	payload := bytes.Repeat([]byte("rapid"), 20_000)
	st := &mockQuarkState{rapidFinish: true}
	f, _, _ := setupQuarkFixture(t, payload, true, st)

	q := request{Sid: "fixture-auth", Dir: "/home", Name: "movie.bin", Destination: "/SynoHub/66/Quark"}
	if err := f.runDSMUpload(context.Background(), 66, q, func(int64, int64) {}); err != nil {
		t.Fatal(err)
	}
	if len(st.parts) != 0 || st.finished {
		t.Fatalf("expected rapid-upload skip OSS and finish, got %d parts", len(st.parts))
	}
}

func TestQuarkDirectUploadDuplicateFileRejectedBeforeHashing(t *testing.T) {
	payload := bytes.Repeat([]byte("dup"), 1024)
	st := &mockQuarkState{
		folderItems: []obj{
			{"fid": "existing-1", "file_name": "movie.bin", "file": true},
		},
	}
	f, _, _ := setupQuarkFixture(t, payload, true, st)

	var phases []string
	q := request{Sid: "fixture-auth", Dir: "/home", Name: "movie.bin", Destination: "/SynoHub/66/Quark"}
	err := f.runDSMUploadWithHooks(context.Background(), 66, q, func(int64, int64) {}, uploadHooks{
		phase: func(p string) { phases = append(phases, p) },
	})
	if err == nil || !strings.Contains(err.Error(), "同名") {
		t.Fatalf("expected duplicate error, got %v", err)
	}
	if len(phases) != 0 {
		t.Fatalf("duplicate check should happen before hashing_upload, got phases %v", phases)
	}
}

func TestSlidingWindowRateSmoothing(t *testing.T) {
	t0 := time.Date(2026, 12, 12, 20, 0, 0, 0, time.UTC)
	var samples []rateSample
	tick := t0
	var tickBytes int64
	var rate *int64

	// Simulate steady 6 MB/s over 3s, then a single 250ms 20 MB/s TCP buffer burst spike.
	done := int64(0)
	cur := t0
	for i := 0; i < 12; i++ {
		cur = cur.Add(250 * time.Millisecond)
		done += 1_500_000
		updateSlidingRate(&samples, &tick, &tickBytes, &rate, done, cur, 4*time.Second)
	}
	if rate == nil || *rate != 6_000_000 {
		t.Fatalf("expected steady 6 MB/s, got %v", rate)
	}

	// Single 250ms burst of 5 MB (= 20 MB/s instantaneous): sliding window should smooth it well below 10 MB/s.
	cur = cur.Add(250 * time.Millisecond)
	done += 5_000_000
	updateSlidingRate(&samples, &tick, &tickBytes, &rate, done, cur, 4*time.Second)
	if rate == nil || *rate >= 10_000_000 || *rate <= 6_000_000 {
		t.Fatalf("expected smoothed rate in (6MB/s, 10MB/s), got %d", *rate)
	}

	// Simulate retry rollback: rate clears and window resets cleanly.
	updateSlidingRate(&samples, &tick, &tickBytes, &rate, done-2_000_000, cur.Add(100*time.Millisecond), 4*time.Second)
	if rate != nil || len(samples) != 1 || tickBytes != done-2_000_000 {
		t.Fatalf("expected window reset on rollback, got rate=%v samples=%v", rate, samples)
	}
}

func TestDirectRowsRetainsRateForLargeCloudPartsAndEmitsStageFields(t *testing.T) {
	s := &control{root: t.TempDir()}
	r := int64(8_500_000)
	sr := int64(42_000_000)
	s.direct = map[string]*dsmTransfer{
		"dsmx-up": {
			ID:     "dsmx-up",
			UID:    66,
			Action: "copy_from_dsm",
			Driver: "Quark",
			Name:   "big.mkv",
			State:  1,
			Done:   512 << 20,
			Total:  18 << 30,
			phase:  "uploading_cloud",
			tick:   time.Now().Add(-20 * time.Second),
			rate:   &r,
		},
		"dsmx-hash": {
			ID:         "dsmx-hash",
			UID:        66,
			Action:     "copy_from_dsm",
			Driver:     "Quark",
			Name:       "hashing.mkv",
			State:      1,
			Done:       0,
			Total:      18 << 30,
			phase:      "hashing_upload",
			stageDone:  4 << 30,
			stageTotal: 18 << 30,
			stageTick:  time.Now().Add(-2 * time.Second),
			stageRate:  &sr,
		},
		"dsmx-stale": {
			ID:     "dsmx-stale",
			UID:    66,
			Action: "copy_from_dsm",
			Driver: "Quark",
			Name:   "stale.mkv",
			State:  1,
			phase:  "uploading_cloud",
			tick:   time.Now().Add(-65 * time.Second),
			rate:   &r,
		},
	}
	rows, err := s.directRows(66)
	if err != nil {
		t.Fatal(err)
	}
	byID := map[string]obj{}
	for _, row := range rows {
		byID[row["id"].(string)] = row
	}
	if byID["dsmx-up"]["rate_bytes_per_sec"] != r {
		t.Fatalf("expected uploading_cloud rate retained at 20s, got %#v", byID["dsmx-up"])
	}
	if byID["dsmx-hash"]["stage_done_bytes"] != int64(4<<30) || byID["dsmx-hash"]["stage_total_bytes"] != int64(18<<30) || byID["dsmx-hash"]["rate_bytes_per_sec"] != sr {
		t.Fatalf("expected stage fields and rate on hashing_upload, got %#v", byID["dsmx-hash"])
	}
	if _, hasRate := byID["dsmx-stale"]["rate_bytes_per_sec"]; hasRate {
		t.Fatalf("expected stale rate > 60s omitted, got %#v", byID["dsmx-stale"])
	}
}
