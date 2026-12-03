package main

import (
	"fmt"
	"net/http"
	"net/http/httptest"

	"testing"
)

func TestFileStationMoveUsesOfficialV3WithoutOverwrite(t *testing.T) {
	calls := []string{}
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if e := r.ParseForm(); e != nil {
			t.Error(e)
		}
		q := r.PostForm
		if r.Method != "POST" || q.Get("_sid") != "session" || r.URL.RawQuery != "" {
			t.Error("session transport")
		}
		api := q.Get("api") + "." + q.Get("method")
		calls = append(calls, api)
		switch api {
		case "SYNO.FileStation.Info.get":
			fmt.Fprint(w, `{"success":true,"data":{"uid":1031}}`)
		case "SYNO.FileStation.List.getinfo":
			if q.Get("version") != "2" || q.Get("path") != `["/SynoHub/drop/a"]` {
				t.Error(q)
			}
			fmt.Fprint(w, `{"success":true,"data":{"files":[{"code":408}]}}`)
		case "SYNO.FileStation.CopyMove.start":
			if q.Get("version") != "3" || q.Get("remove_src") != "true" || q.Has("overwrite") || q.Get("dest_folder_path") != "/SynoHub/drop" || q.Get("path") != `["/home/a"]` {
				t.Error(q)
			}
			fmt.Fprint(w, `{"success":true,"data":{"taskid":"task"}}`)
		case "SYNO.FileStation.CopyMove.status":
			if q.Get("taskid") != "task" || q.Get("version") != "3" {
				t.Error(q)
			}
			fmt.Fprint(w, `{"success":true,"data":{"finished":true}}`)
		default:
			t.Error("unexpected API")
		}
	}))
	defer server.Close()
	fs := dsm{server.URL, server.Client()}
	if id, e := fs.who("session"); id != 1031 || e != nil {
		t.Fatal(id, e)
	}
	if e := fs.move("session", "/home/a", "/SynoHub/drop"); e != nil {
		t.Fatal(e)
	}
	if len(calls) != 4 {
		t.Fatal(calls)
	}
}
