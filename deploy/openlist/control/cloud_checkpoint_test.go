package main

import (
	"bytes"
	"context"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
)

func TestCloudCheckpointResumesOnlyTheVerifiedRange(t *testing.T) {
	for _, tc := range []struct {
		name   string
		change bool
	}{
		{"matching representation", false},
		{"server returns mismatched range", true},
	} {
		t.Run(tc.name, func(t *testing.T) {
			old := bytes.Repeat([]byte("ABC"), 200)
			fresh := bytes.Repeat([]byte("123"), 200)
			calls := 0
			s := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				calls++
				if calls == 1 {
					w.Header().Set("ETag", "\"original\"")
					w.Header().Set("Content-Length", fmt.Sprint(len(old)))
					w.Write(old[:137])
					return
				}
				if calls == 2 {
					if r.Header.Get("Range") != "bytes=137-" || r.Header.Get("If-Range") != "\"original\"" {
						t.Error("resume did not request the saved, conditional byte range")
					}
					w.Header().Set("ETag", "\"original\"")
					w.Header().Set("Content-Range", "bytes 137-599/600")
					if tc.change {
						w.Header().Set("ETag", "\"new\"")
					}
					w.WriteHeader(http.StatusPartialContent)
					w.Write(old[137:])
					return
				}
				if !tc.change || r.Header.Get("Range") != "" {
					t.Error("unexpected restart")
				}
				w.Header().Set("ETag", "\"new\"")
				w.Write(fresh)
			}))
			defer s.Close()
			dir := t.TempDir()
			file := cloudCheckpoint(dir, "/cloud/fixture")
			phase := func(string) {}
			makeCounter := func() *sourceCounter { return &sourceCounter{total: 600, report: func(int64, int64) {}} }
			if f, e := stageCloudDownload(context.Background(), s.Client(), s.URL, file, 600, makeCounter(), phase); e == nil {
				f.Close()
				t.Fatal("interruption went unnoticed")
			}
			fi, e := os.Stat(file)
			if e != nil || fi.Size() != 137 || !hasCloudCheckpoint(dir) {
				t.Fatal("valid checkpoint lost", e)
			}
			counter := makeCounter()
			f, e := stageCloudDownload(context.Background(), s.Client(), s.URL, file, 600, counter, phase)
			if e != nil {
				t.Fatal(e)
			}
			defer f.Close()
			got, e := io.ReadAll(f)
			want := old
			wantCalls := 2
			if tc.change {
				want = fresh
				wantCalls++
			}
			if e != nil || !bytes.Equal(got, want) || counter.done.Load() != 600 || calls != wantCalls {
				t.Fatalf("incorrect transfer: error=%v bytes=%d progress=%d calls=%d", e, len(got), counter.done.Load(), calls)
			}
		})
	}
}

func TestDiscardCloudCheckpointPreservesCommittedOutput(t *testing.T) {
	root := t.TempDir()
	old := filepath.Join(root, "existing-photo.jpg")
	if e := os.WriteFile(old, []byte("already done"), 0600); e != nil {
		t.Fatal(e)
	}
	s := &control{root: root}
	if e := s.loadDirect(); e != nil {
		t.Fatal(e)
	}
	j := &dsmTransfer{ID: "dsmx-fixture", UID: 66, State: 4, Action: "copy_to_dsm", Outputs: []dsmOutput{{Path: "/home/existing-photo.jpg"}}}
	s.direct[j.ID] = j
	if e := s.saveDirect(j); e != nil {
		t.Fatal(e)
	}
	p := cloudCheckpoint(s.checkpointDir(j), "/cloud/fixture")
	if e := os.Mkdir(s.checkpointDir(j), 0700); e != nil {
		t.Fatal(e)
	}
	if e := os.WriteFile(p, []byte("incomplete"), 0600); e != nil {
		t.Fatal(e)
	}
	if e := os.WriteFile(p+".json", []byte("{\"Size\":50,\"Validator\":\"fixture\"}"), 0600); e != nil {
		t.Fatal(e)
	}
	s.direct = nil // service restart discovers the persisted job and checkpoint
	rows, e := s.directRows(66)
	if e != nil || len(rows) != 1 || rows[0]["can_resume"] != true || rows[0]["can_discard"] != true {
		t.Fatalf("lost checkpoint after restart: %v %v", rows, e)
	}
	if _, e := s.directAction(77, request{Action: "discard", Task: j.ID}); e == nil {
		t.Fatal("another DSM account deleted the task")
	}
	if _, e := s.directAction(66, request{Action: "discard", Task: j.ID}); e != nil {
		t.Fatal(e)
	}
	if _, e := os.Stat(p); !os.IsNotExist(e) {
		t.Fatal("partial file not deleted", e)
	}
	if _, e := os.Stat(old); e != nil {
		t.Fatal("unrelated file deleted", e)
	}
	s.direct = nil
	rows, e = s.directRows(66)
	if e != nil || len(rows) != 0 {
		t.Fatal("discarded task came back", rows, e)
	}
}
