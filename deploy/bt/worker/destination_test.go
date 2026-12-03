package main

import (
	"os"
	"strings"
	"testing"
)

func flatRequest(id, path, real string) request {
	return request{Version: 1, ID: id, Action: "add", Destination: path, DestinationReal: real, Magnet: testMagnet}
}
func fixtureVolume(t *testing.T, q *queue) {
	q.volumes = q.private
	for _, s := range []string{"volume2", "volume2/视频", "volume2/视频/片单", "volume2/homes", "volume2/homes/test-user"} {
		if e := q.volumes.Mkdir(s, 0700); e != nil {
			t.Fatal(e)
		}
	}
}
func TestFlatPublishAndRemoveBothChoices(t *testing.T) {
	for _, del := range []bool{false, true} {
		q := fixtureQueue(t)
		fixtureVolume(t, q)
		submitTestCommand(t, q, flatRequest(testID, "/视频/片单", "/volume2/视频/片单"), "accepted")
		task := q.find(testID)
		stage, e := q.engineDir(task)
		if e != nil {
			t.Fatal(e)
		}
		putTestFile(t, stage, "clip.mkv", []byte("test movie"))
		stage.Close()
		q.finish(task)
		if task.State != "completed" {
			t.Fatal(task.Error)
		}
		p := "volume2/视频/片单/"
		expectFile(t, q.volumes, p+"clip.mkv", []byte("test movie"))
		if _, e = q.volumes.Lstat(p + staging(task)); !os.IsNotExist(e) {
			t.Fatal("extra task folder")
		}
		putTestFile(t, q.volumes, p+"my-other.mkv", []byte("keep"))
		submitTestCommand(t, q, request{Version: 1, ID: testOtherID, Action: "remove", TaskID: testID, DeleteFiles: del}, "accepted")
		expectFile(t, q.volumes, p+"my-other.mkv", []byte("keep"))
		if del {
			if _, e = q.volumes.Lstat(p + "clip.mkv"); !os.IsNotExist(e) {
				t.Fatal("not removed")
			}
		} else {
			expectFile(t, q.volumes, p+"clip.mkv", []byte("test movie"))
		}
		if e = q.load(); e != nil || q.find(testID) != nil {
			t.Fatal("task reappeared")
		}
	}
}
func TestMultiFileTorrentRetainsStructureAndNonOwnedChildren(t *testing.T) {
	q := fixtureQueue(t)
	r := flatRequest(testID, "/SynoHubBT/downloads", "")
	submitTestCommand(t, q, r, "accepted")
	task := q.find(testID)
	stage, e := q.engineDir(task)
	if e != nil {
		t.Fatal(e)
	}
	stage.Mkdir("Set", 0700)
	putTestFile(t, stage, "Set/1.mov", []byte("one"))
	putTestFile(t, stage, "Set/2.mov", []byte("two"))
	stage.Close()
	q.finish(task)
	if task.State != "completed" {
		t.Fatal(task.Error)
	}
	putTestFile(t, q.share, "downloads/Set/my.txt", []byte("user"))
	q.share.Rename("downloads/Set/2.mov", "downloads/Set/moved")
	putTestFile(t, q.share, "downloads/Set/2.mov", []byte("replacement"))
	if e = q.remove(task, true); e != nil {
		t.Fatal(e)
	}
	expectFile(t, q.share, "downloads/Set/my.txt", []byte("user"))
	expectFile(t, q.share, "downloads/Set/2.mov", []byte("replacement"))
	if _, e = q.share.Stat("downloads/Set/1.mov"); !os.IsNotExist(e) {
		t.Fatal("owned file remained")
	}
}
func TestDestinationResolution(t *testing.T) {
	for _, tc := range []struct {
		path, real string
		ok         bool
	}{{"/home", "/volume2/homes/test-user", true}, {"/home/相册", "/volume2/homes/test-user/相册", true}, {"/photo", "/volume2/photo", true}, {"/homes/admin", "/volume2/homes/test-user", false}, {"/home", "/etc", false}, {"/videos", "/volume1/@appconf", false}, {"/share/../a", "/volume1/share/../a", false}} {
		if _, e := externalPath(tc.path, tc.real); (e == nil) != tc.ok {
			t.Errorf("%s: %v", tc.path, e)
		}
	}
	q := fixtureQueue(t)
	fixtureVolume(t, q)
	submitTestCommand(t, q, flatRequest(testID, "/home", "/volume2/homes/test-user"), "accepted")
	submitTestCommand(t, q, flatRequest(testOtherID, "/SynoHubBT/status", ""), "failed")
}
func TestNoOverwriteAndNoCollateral(t *testing.T) {
	q := fixtureQueue(t)
	submitTestCommand(t, q, flatRequest(testID, "/SynoHubBT/downloads", ""), "accepted")
	v := q.find(testID)
	s, e := q.engineDir(v)
	if e != nil {
		t.Fatal(e)
	}
	putTestFile(t, s, "a.zip", []byte("torrent"))
	s.Close()
	putTestFile(t, q.share, "downloads/a.zip", []byte("original"))
	q.finish(v)
	if v.State != "failed" || !strings.Contains(v.Error, "同名") {
		t.Fatal(v)
	}
	if e = q.remove(v, true); e != nil {
		t.Fatal(e)
	}
	expectFile(t, q.share, "downloads/a.zip", []byte("original"))
}
func TestKeepPartialFilesOnRemove(t *testing.T) {
	q := fixtureQueue(t)
	submitTestCommand(t, q, flatRequest(testID, "/SynoHubBT/downloads", ""), "accepted")
	v := q.find(testID)
	s, e := q.engineDir(v)
	if e != nil {
		t.Fatal(e)
	}
	putTestFile(t, s, "partial", []byte("prefix"))
	s.Close()
	v.State = "paused"
	if e = q.remove(v, false); e != nil {
		t.Fatal(e)
	}
	expectFile(t, q.share, "downloads/partial", []byte("prefix"))
}
func TestLegacyRemoveSkipsUnrelatedFile(t *testing.T) {
	q := fixtureQueue(t)
	v := &task{ID: testID, Path: "/SynoHubBT/downloads/" + testID, State: "completed"}
	q.tasks = append(q.tasks, v)
	if e := q.share.Mkdir("downloads/"+testID, 0700); e != nil {
		t.Fatal(e)
	}
	v.Name = "a.bin"
	s, e := q.engineDir(v)
	if e != nil {
		t.Fatal(e)
	}
	putTestFile(t, s, "a.bin", []byte("torrent"))
	putTestFile(t, s, "notes", []byte("keep"))
	s.Close()
	if e = q.remove(v, true); e != nil {
		t.Fatal(e)
	}
	expectFile(t, q.share, "downloads/"+testID+"/notes", []byte("keep"))
	if _, e = q.share.Stat("downloads/" + testID + "/a.bin"); !os.IsNotExist(e) {
		t.Fatal("legacy file remained")
	}
}

func TestKeepOnNameCollisionStillRemovesTask(t *testing.T) {
	q := fixtureQueue(t)
	submitTestCommand(t, q, flatRequest(testID, "/SynoHubBT/downloads", ""), "accepted")
	v := q.find(testID)
	s, e := q.engineDir(v)
	if e != nil {
		t.Fatal(e)
	}
	putTestFile(t, s, "a.zip", []byte("incoming"))
	s.Close()
	putTestFile(t, q.share, "downloads/a.zip", []byte("prior"))
	q.finish(v)
	submitTestCommand(t, q, request{Version: 1, ID: testOtherID, Action: "remove", TaskID: testID}, "accepted")
	if q.find(testID) != nil {
		t.Fatal("task remained")
	}
	expectFile(t, q.share, "downloads/a.zip", []byte("prior"))
	expectFile(t, q.share, "downloads/BT-保留-"+testID+"/a.zip", []byte("incoming"))
}
