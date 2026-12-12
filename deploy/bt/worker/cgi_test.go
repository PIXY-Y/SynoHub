//go:build linux

package main

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
)

type fakeDSMAuth struct {
	users   map[string]dsmIdentity
	folders map[string]map[string]dsmFolder
}

func (f *fakeDSMAuth) who(sid string) (dsmIdentity, error) {
	id, ok := f.users[sid]
	if !ok {
		return dsmIdentity{}, errUnauthorized
	}
	return id, nil
}

func (f *fakeDSMAuth) folderInfo(sid, virtualPath string) (dsmFolder, error) {
	if _, ok := f.users[sid]; !ok {
		return dsmFolder{}, errUnauthorized
	}
	bySid := f.folders[sid]
	info, ok := bySid[virtualPath]
	if !ok {
		return dsmFolder{}, errors.New("所选目录不存在或已失效")
	}
	return info, nil
}

func startCGILoop(t *testing.T, auth dsmAuth, share *os.Root) (*queue, string, func()) {
	t.Helper()
	privDir := t.TempDir()
	volDir := t.TempDir()
	priv, err := os.OpenRoot(privDir)
	if err != nil {
		t.Fatal(err)
	}
	vols, err := os.OpenRoot(volDir)
	if err != nil {
		priv.Close()
		t.Fatal(err)
	}
	if err := vols.Mkdir("volume1", 0755); err != nil {
		t.Fatal(err)
	}
	for _, rel := range []string{"volume1/DownloadsA", "volume1/DownloadsB", "volume1/ReadOnlyShare"} {
		if err := os.MkdirAll(filepath.Join(volDir, rel), 0755); err != nil {
			t.Fatal(err)
		}
	}
	enginePath := filepath.Join(t.TempDir(), "fake-engine")
	if err := os.WriteFile(enginePath, []byte("#!/bin/sh\ntrap 'exit 0' TERM INT\nwhile :; do sleep 1; done\n"), 0755); err != nil {
		t.Fatal(err)
	}
	t.Setenv("SYNOHUB_RUN_ID", "test-run-id")
	q := &queue{
		share:       share,
		private:     priv,
		volumes:     vols,
		controlRoot: centralControl,
		engine:      enginePath,
		cgiCh:       make(chan cgiOp, 16),
	}
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan error, 1)
	go func() {
		done <- q.loop(ctx, nil)
	}()
	srv := &cgiServer{dsm: auth, ch: q.cgiCh}
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		r2 := r.Clone(r.Context())
		r2.URL.Path = "/control"
		srv.serve(w, r2)
	}))
	cleanup := func() {
		ts.Close()
		cancel()
		if err := <-done; err != nil {
			t.Fatalf("loop error: %v", err)
		}
		vols.Close()
		priv.Close()
	}
	return q, ts.URL, cleanup
}

func postCGI(t *testing.T, url string, payload map[string]any) (int, map[string]any, string) {
	t.Helper()
	raw, err := json.Marshal(payload)
	if err != nil {
		t.Fatal(err)
	}
	resp, err := http.Post(url+"/control", "application/json", bytes.NewReader(raw))
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	var body struct {
		Code    int            `json:"code"`
		Message string         `json:"message"`
		Data    map[string]any `json:"data"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&body); err != nil {
		t.Fatal(err)
	}
	return body.Code, body.Data, body.Message
}

func TestCGIPerAccountIsolationAndNonAdminWithoutSharedQueue(t *testing.T) {
	auth := &fakeDSMAuth{
		users: map[string]dsmIdentity{
			"sid-userA": {UID: 1026, IsManager: false},
			"sid-userB": {UID: 1027, IsManager: false},
			"sid-admin": {UID: 1024, IsManager: true},
		},
		folders: map[string]map[string]dsmFolder{
			"sid-userA": {
				"/DownloadsA":     {Path: "/DownloadsA", RealPath: "/volume1/DownloadsA", IsDir: true, Writable: true},
				"/ReadOnlyShare":  {Path: "/ReadOnlyShare", RealPath: "/volume1/ReadOnlyShare", IsDir: true, Writable: false},
			},
			"sid-userB": {
				"/DownloadsB": {Path: "/DownloadsB", RealPath: "/volume1/DownloadsB", IsDir: true, Writable: true},
			},
		},
	}

	// Simulate /SynoHub ACL denying legacy shared queue (q.share == nil).
	q, url, cleanup := startCGILoop(t, auth, nil)
	defer cleanup()

	// Seed a legacy admin task (OwnerUID == 0) before starting CGI requests.
	legacyTask := &task{ID: testOtherID, Name: "legacy-admin", State: "paused", OwnerUID: 0, Flat: true, Path: "/DownloadsA", Real: "/volume1/DownloadsA"}
	if err := q.private.WriteFile("tasks.json", mustJSON([]*task{legacyTask}), 0600); err != nil {
		t.Fatal(err)
	}

	// Wait until worker.ready is written by restarting cleanly on seeded tasks is covered below;
	// verify unauthorized SID -> 401 first.
	code, _, _ := postCGI(t, url, map[string]any{"action": "status", "sid": "expired"})
	if code != 401 {
		t.Fatalf("expected 401 for expired sid, got %d", code)
	}

	// Read-only destination must be rejected for non-admin user A.
	code, _, msg := postCGI(t, url, map[string]any{
		"action": "add", "sid": "sid-userA", "id": testID, "magnet": testMagnet, "destination": "/ReadOnlyShare",
	})
	if code == 200 || msg == "" {
		t.Fatalf("expected read-only destination rejection, got code=%d msg=%q", code, msg)
	}

	// Non-admin user A adds a magnet and a .torrent into writable /DownloadsA.
	code, _, msg = postCGI(t, url, map[string]any{
		"action": "add", "sid": "sid-userA", "id": testID, "magnet": testMagnet, "destination": "/DownloadsA",
	})
	if code != 200 {
		t.Fatalf("userA add magnet failed: code=%d msg=%s", code, msg)
	}
	torrentID := "8d5f72e4-1234-4abc-9def-001122334455"
	torrentBytes := []byte("d4:infod4:name4:demoee")
	code, _, msg = postCGI(t, url, map[string]any{
		"action":        "add",
		"sid":           "sid-userA",
		"id":            torrentID,
		"torrentBase64": base64.StdEncoding.EncodeToString(torrentBytes),
		"destination":   "/DownloadsA",
	})
	if code != 200 {
		t.Fatalf("userA add torrent failed: code=%d msg=%s", code, msg)
	}

	// User A pauses and resumes their torrent task.
	code, _, msg = postCGI(t, url, map[string]any{"action": "pause", "sid": "sid-userA", "taskId": torrentID})
	if code != 200 {
		t.Fatalf("userA pause failed: %d %s", code, msg)
	}
	code, _, msg = postCGI(t, url, map[string]any{"action": "resume", "sid": "sid-userA", "taskId": torrentID})
	if code != 200 {
		t.Fatalf("userA resume failed: %d %s", code, msg)
	}

	// User B sees 0 tasks and cannot control or delete user A's tasks.
	code, dataB, _ := postCGI(t, url, map[string]any{"action": "status", "sid": "sid-userB"})
	if code != 200 || len(dataB["tasks"].([]any)) != 0 {
		t.Fatalf("userB saw tasks they do not own: %v", dataB)
	}
	for _, action := range []string{"pause", "resume", "remove"} {
		code, _, _ := postCGI(t, url, map[string]any{"action": action, "sid": "sid-userB", "taskId": torrentID, "deleteFiles": true})
		if code == 200 {
			t.Fatalf("userB unexpectedly succeeded with %s on userA task", action)
		}
	}

	// Admin does not see user A's private tasks in their status list.
	code, dataAdmin, _ := postCGI(t, url, map[string]any{"action": "status", "sid": "sid-admin"})
	if code != 200 || len(dataAdmin["tasks"].([]any)) != 0 {
		t.Fatalf("admin should not see userA task in status list: %v", dataAdmin)
	}

	// User A sees both of their tasks and can remove one with deleteFiles=true.
	code, dataA, _ := postCGI(t, url, map[string]any{"action": "status", "sid": "sid-userA"})
	if code != 200 || len(dataA["tasks"].([]any)) != 2 {
		t.Fatalf("expected 2 tasks for userA, got %v", dataA)
	}
	code, _, msg = postCGI(t, url, map[string]any{"action": "remove", "sid": "sid-userA", "taskId": torrentID, "deleteFiles": true})
	if code != 200 {
		t.Fatalf("userA remove failed: %d %s", code, msg)
	}
	code, dataA2, _ := postCGI(t, url, map[string]any{"action": "status", "sid": "sid-userA"})
	if code != 200 || len(dataA2["tasks"].([]any)) != 1 {
		t.Fatalf("expected 1 task left for userA, got %v", dataA2)
	}
}

func TestLegacyOwnerTasksVisibleOnlyToAdminAndHiddenFromUsers(t *testing.T) {
	legacy := &task{ID: testID, OwnerUID: 0}
	if !taskVisible(legacy, dsmIdentity{UID: 1024, IsManager: true}) {
		t.Fatal("admin should see legacy OwnerUID==0 tasks")
	}
	if taskVisible(legacy, dsmIdentity{UID: 1026, IsManager: false}) {
		t.Fatal("non-admin must never see legacy OwnerUID==0 tasks")
	}
}

func mustJSON(v any) []byte {
	b, _ := json.Marshal(v)
	return b
}
