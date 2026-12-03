//go:build linux

package main

import (
	"bytes"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

const testID = "445a65f1-d7f0-4d49-99bc-432260814e7d"
const testOtherID = "b4ed0ed7-f7b2-498e-a7d6-f92300b341c2"
const testMagnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"

func fixtureQueue(t *testing.T) *queue {
	t.Helper()
	root := func() *os.Root {
		r, e := os.OpenRoot(t.TempDir())
		if e != nil {
			t.Fatal(e)
		}
		t.Cleanup(func() { r.Close() })
		return r
	}
	q := &queue{share: root(), private: root()}
	for _, d := range []string{"inbox", "status", "downloads", "metadata"} {
		if e := q.share.Mkdir(d, 0700); e != nil {
			t.Fatal(e)
		}
	}
	if e := q.load(); e != nil {
		t.Fatal(e)
	}
	return q
}
func putTestFile(t *testing.T, r *os.Root, p string, b []byte) {
	t.Helper()
	if e := r.WriteFile(p, b, 0600); e != nil {
		t.Fatal(e)
	}
}
func expectFile(t *testing.T, r *os.Root, p string, b []byte) {
	t.Helper()
	got, e := r.ReadFile(p)
	if e != nil || !bytes.Equal(got, b) {
		t.Fatalf("%s modified or inaccessible: %q (%v)", p, got, e)
	}
}
func submitTestCommand(t *testing.T, q *queue, r request, state string) {
	t.Helper()
	b, e := json.Marshal(r)
	if e != nil {
		t.Fatal(e)
	}
	p := r.ID + ".json"
	putTestFile(t, q.share, "inbox/"+p, b)
	if e = q.inbox(nil); e != nil {
		t.Fatal(e)
	}
	raw, e := q.share.ReadFile("status/" + p)
	if e != nil {
		t.Fatal(e)
	}
	var result struct {
		ID, State, Error string
		Version          int
	}
	if e = json.Unmarshal(raw, &result); e != nil || result.ID != r.ID || result.Version != 1 || result.State != state || (state == "failed" && result.Error == "") {
		t.Fatalf("bad receipt: %s / %v", raw, e)
	}
	if _, e = q.share.Lstat("inbox/" + p); !os.IsNotExist(e) {
		t.Fatalf("command not consumed: %v", e)
	}
}
func TestMagnetHashes(t *testing.T) {
	for _, s := range []string{testMagnet, "magnet:?xt=urn:btih:" + strings.Repeat("A", 32), "magnet:?xt=urn:btmh:1220" + strings.Repeat("ab", 32)} {
		if !validMagnet(s) {
			t.Errorf("rejected valid magnet %q", s)
		}
	}
	for _, s := range []string{"", "https://example.invalid/?xt=urn:btih:" + strings.Repeat("a", 40), "magnet:?xt=urn:btih:nope", "magnet:?dn=hello", "magnet:?xt=urn:btih:" + strings.Repeat("0", 32), testMagnet + strings.Repeat("x", 8192)} {
		if validMagnet(s) {
			t.Errorf("accepted invalid magnet %.90q", s)
		}
	}
}
func TestInvalidInputsRejectWithoutCreatingTask(t *testing.T) {
	for _, tc := range []struct {
		name, dir, src, magnet string
		data                   []byte
	}{
		{"bad magnet", "", "", "magnet:?xt=urn:btih:123", nil},
		{"download traversal", "sub/../../outside", "", testMagnet, nil},
		{"absolute download", "/tmp", "", testMagnet, nil},
		{"foreign metadata", "", "../outside.torrent", "", nil},
		{"other task metadata", "", testOtherID + ".torrent", "", nil},
		{"oversized metadata", "", testID + ".torrent", "", bytes.Repeat([]byte{'d'}, 4<<20+1)},
		{"truncated metadata", "", testID + ".torrent", "", []byte("d3:foo")},
		{"two inputs", "", testID + ".torrent", testMagnet, []byte("de")},
	} {
		t.Run(tc.name, func(t *testing.T) {
			q := fixtureQueue(t)
			if tc.data != nil {
				putTestFile(t, q.share, "metadata/"+testID+".torrent", tc.data)
			}
			putTestFile(t, q.share, "outside.torrent", []byte("keep"))
			r := request{Version: 1, ID: testID, Action: "add", Directory: tc.dir, TorrentFile: tc.src, Magnet: tc.magnet}
			submitTestCommand(t, q, r, "failed")
			if len(q.tasks) != 0 {
				t.Fatal("invalid task queued")
			}
			entries, e := os.ReadDir(filepath.Join(q.share.Name(), "downloads"))
			if e != nil || len(entries) != 0 {
				t.Fatalf("download dir was modified: %v %v", entries, e)
			}
			expectFile(t, q.share, "outside.torrent", []byte("keep"))
		})
	}
}
func TestMetadataLinksRejected(t *testing.T) {
	for _, hard := range []bool{true, false} {
		t.Run(fmt.Sprint("hard=", hard), func(t *testing.T) {
			q := fixtureQueue(t)
			f := filepath.Join(t.TempDir(), "outside")
			if e := os.WriteFile(f, []byte("de"), 0600); e != nil {
				t.Fatal(e)
			}
			p := filepath.Join(q.share.Name(), "metadata", testID+".torrent")
			var e error
			if hard {
				e = os.Link(f, p)
			} else {
				e = os.Symlink(f, p)
			}
			if e != nil {
				t.Fatal(e)
			}
			submitTestCommand(t, q, request{Version: 1, ID: testID, Action: "add", TorrentFile: testID + ".torrent"}, "failed")
			if data, e := os.ReadFile(f); e != nil || string(data) != "de" {
				t.Fatalf("outside metadata changed: %v", e)
			}
		})
	}
}
func TestCommandReceiptAndExclusiveDirectories(t *testing.T) {
	q := fixtureQueue(t)
	r := request{Version: 1, ID: testID, Action: "add", Directory: "custom/videos", Magnet: testMagnet}
	submitTestCommand(t, q, r, "accepted")
	dest := "downloads/custom/videos/.synohub-bt-" + testID
	if len(q.tasks) != 1 || q.tasks[0].Path != "/SynoHubBT/downloads/custom/videos" || q.tasks[0].State != "queued" {
		t.Fatalf("wrong task: %+v", q.tasks)
	}
	expectFile(t, q.private, testID+".magnet", []byte(testMagnet))
	putTestFile(t, q.share, dest+"/existing.bin", []byte("original"))
	submitTestCommand(t, q, r, "accepted") // replay a delivered request
	if len(q.tasks) != 1 {
		t.Fatal("replay duplicated a job")
	}
	expectFile(t, q.share, dest+"/existing.bin", []byte("original"))
	r.ID = testOtherID
	submitTestCommand(t, q, r, "accepted")
	if len(q.tasks) != 2 || staging(q.tasks[0]) == staging(q.tasks[1]) {
		t.Fatal("jobs share a destination")
	}
	second := "downloads/custom/videos/.synohub-bt-" + testOtherID
	if i, e := q.share.Lstat(second); e != nil || !i.IsDir() {
		t.Fatalf("second directory missing: %v", e)
	}
	expectFile(t, q.share, dest+"/existing.bin", []byte("original"))
}
func TestExistingDestinationAndPrivateMetadataPreserved(t *testing.T) {
	q := fixtureQueue(t)
	existing := "downloads/.synohub-bt-" + testID
	if e := q.share.Mkdir(existing, 0700); e != nil {
		t.Fatal(e)
	}
	putTestFile(t, q.share, existing+"/untouched", []byte("original"))
	putTestFile(t, q.private, testID+".magnet", []byte("previous-private"))
	submitTestCommand(t, q, request{Version: 1, Action: "add", ID: testID, Magnet: testMagnet}, "failed")
	if len(q.tasks) != 0 {
		t.Fatal("occupied destination accepted")
	}
	expectFile(t, q.share, existing+"/untouched", []byte("original"))
	expectFile(t, q.private, testID+".magnet", []byte("previous-private"))
}
func TestOrphanMetadataCannotSubstituteInput(t *testing.T) {
	for _, ext := range []string{".torrent", ".magnet", ".resume"} {
		t.Run(ext, func(t *testing.T) {
			q := fixtureQueue(t)
			putTestFile(t, q.private, testID+ext, []byte("old-metadata"))
			submitTestCommand(t, q, request{Version: 1, Action: "add", ID: testID, Magnet: testMagnet}, "failed")
			expectFile(t, q.private, testID+ext, []byte("old-metadata"))
			if len(q.tasks) != 0 {
				t.Fatal("orphan metadata unexpectedly became a task")
			}
			if _, e := q.share.Lstat("downloads/.synohub-bt-" + testID); !os.IsNotExist(e) {
				t.Fatalf("failed add left its new directory: %v", e)
			}
		})
	}
}
func TestDownloadViaSymlinkRejected(t *testing.T) {
	q := fixtureQueue(t)
	dir := t.TempDir()
	if e := os.Symlink(dir, filepath.Join(q.share.Name(), "downloads", "shortcut")); e != nil {
		t.Fatal(e)
	}
	submitTestCommand(t, q, request{Version: 1, Action: "add", ID: testID, Directory: "shortcut", Magnet: testMagnet}, "failed")
	entries, e := os.ReadDir(dir)
	if e != nil || len(entries) != 0 {
		t.Fatalf("job escaped the shared download root: %v %v", e, entries)
	}
}
func TestStatePersistsAndActiveWorkRequeues(t *testing.T) {
	q := fixtureQueue(t)
	states := []string{"queued", "checking", "metadata", "downloading", "paused", "completed", "failed"}
	for i, s := range states {
		q.tasks = append(q.tasks, &task{ID: fmt.Sprintf("2662b5dc-4a0c-4426-a2bc-%012d", i), Name: "test", Path: "/fixture", State: s, Bytes: 10, Total: 200, Down: 92, Up: 4})
	}
	if e := q.save(); e != nil {
		t.Fatal(e)
	}
	next := &queue{share: q.share, private: q.private}
	if e := next.load(); e != nil {
		t.Fatal(e)
	}
	if len(next.tasks) != len(states) {
		t.Fatal("missing tasks")
	}
	for i, want := range []string{"queued", "queued", "queued", "queued", "paused", "completed", "failed"} {
		v := next.tasks[i]
		if v.State != want || v.Name != "test" || v.Path != "/fixture" || v.Down != 0 || v.Up != 0 || v.Bytes != 10 || v.Total != 200 {
			t.Errorf("bad restart state: %+v", v)
		}
	}
}
