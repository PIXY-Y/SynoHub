package main

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strconv"
	"testing"
)

func receiptForm(t *testing.T, r *http.Request) url.Values {
	t.Helper()
	if err := r.ParseForm(); err != nil {
		t.Error(err)
	}
	if r.Method != http.MethodPost || r.URL.RawQuery != "" || r.PostForm.Get("_sid") != "fixture-session" || r.PostForm.Get("version") != "2" {
		t.Errorf("expected DSM v2 and SID only in POST body; got %s %s", r.Method, r.URL.Path)
	}
	return r.PostForm
}

func TestReceiptChildrenListsAllPagesAndRequestsMetadata(t *testing.T) {
	const dir = "/fixture/回收站"
	pages := 0
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		f := receiptForm(t, r)
		if f.Get("api") != "SYNO.FileStation.List" || f.Get("method") != "list" || f.Get("limit") != "200" ||
			(f.Get("folder_path") != dir && f.Get("folder_path") != strconv.Quote(dir)) {
			t.Errorf("unexpected list parameters: %v", f)
		}
		var columns []string
		if err := json.Unmarshal([]byte(f.Get("additional")), &columns); err != nil {
			t.Error(err)
		}
		want := map[string]bool{"size": true, "time": true, "owner": true, "real_path": true, "mount_point_type": true}
		for _, col := range columns {
			delete(want, col)
		}
		if len(want) != 0 {
			t.Errorf("missing receipt metadata: %v", want)
		}
		offset, err := strconv.Atoi(f.Get("offset"))
		if err != nil || pages > 1 || offset != pages*200 {
			t.Errorf("unexpected offset %q for page %d", f.Get("offset"), pages)
			fmt.Fprint(w, `{"success":false,"error":{"code":101}}`)
			return
		}
		pages++
		var files []map[string]any
		for i := offset; i < offset+200 && i < 201; i++ {
			name := fmt.Sprintf("file-%03d", i)
			p := dir + "/" + name
			files = append(files, map[string]any{"name": name, "path": p, "isdir": false,
				"additional": map[string]any{"size": i + 1, "real_path": "/volume1" + p, "time": map[string]int{"mtime": 1700000000 + i}, "owner": map[string]int{"uid": 1027}, "mount_point_type": ""}})
		}
		if err := json.NewEncoder(w).Encode(map[string]any{"success": true, "data": map[string]any{"total": 201, "offset": offset, "files": files}}); err != nil {
			t.Error(err)
		}
	}))
	defer server.Close()
	got, err := (dsm{server.URL, server.Client()}).children("fixture-session", dir)
	if err != nil || len(got) != 201 || pages != 2 {
		t.Fatalf("children: %d files, %d pages, err=%v", len(got), pages, err)
	}
	for i, file := range got {
		p := fmt.Sprintf("%s/file-%03d", dir, i)
		if file.Path != p || file.Additional.RealPath != "/volume1"+p || file.Additional.Size != int64(i+1) {
			t.Fatalf("row %d from paginated list has incorrect path or metadata: %+v", i, file)
		}
	}
}

func TestReceiptRenameAndDeleteOneWithoutRecursing(t *testing.T) {
	const from = "/fixture/before"
	const to = "/fixture/after"
	calls := 0
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		f := receiptForm(t, r)
		calls++
		switch calls {
		case 1:
			if f.Get("api") != "SYNO.FileStation.Rename" || f.Get("method") != "rename" || f.Get("path") != `["/fixture/before"]` || f.Get("name") != `["after"]` {
				t.Errorf("unexpected rename parameters: %v", f)
			}
			fmt.Fprint(w, `{"success":true,"data":{"files":[{"path":"/fixture/after","name":"after"}]}}`)
		case 2:
			if f.Get("api") != "SYNO.FileStation.Delete" || f.Get("method") != "delete" || f.Get("path") != `["/fixture/after"]` || f.Get("recursive") != "false" {
				t.Errorf("unexpected single-item delete parameters: %v", f)
			}
			fmt.Fprint(w, `{"success":true,"data":{}}`)
		default:
			t.Error("unexpected repeat request")
			fmt.Fprint(w, `{"success":false,"error":{"code":101}}`)
		}
	}))
	defer server.Close()
	fs := dsm{server.URL, server.Client()}
	if err := fs.rename("fixture-session", from, "after"); err != nil {
		t.Fatal(err)
	}
	if err := fs.removeOne("fixture-session", to); err != nil {
		t.Fatal(err)
	}
	if calls != 2 {
		t.Fatalf("expected one rename and one non-recursive delete, got %d requests", calls)
	}
}
