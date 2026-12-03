package main

import (
	"context"
	"encoding/json"
	"fmt"
	"net"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"syscall"
	"time"
)

func (r *recycle) serve(w http.ResponseWriter, req *http.Request) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	send := func(code int, data any, msg string) {
		_ = json.NewEncoder(w).Encode(map[string]any{"code": code, "message": msg, "data": data})
	}
	var q input
	if req.URL.Path != "/control" || req.Method != "POST" || json.NewDecoder(http.MaxBytesReader(w, req.Body, 65536)).Decode(&q) != nil || q.Sid == "" || len(q.Sid) > 1024 {
		send(400, nil, "请求无效")
		return
	}
	uid, e := r.fs.who(q.Sid)
	if e != nil || uid <= 0 {
		send(401, nil, "DSM 登录无效或已过期")
		return
	}
	data, e := r.handle(q.Sid, uid, q)
	if e != nil {
		send(400, nil, e.Error())
		return
	}
	send(200, data, "")
}
func main() {
	if err := run(); err != nil {
		fmt.Fprintln(os.Stderr, "SynoHubRecycle: "+err.Error())
		os.Exit(1)
	}
}

func run() error {
	private := os.Getenv("SYNOPKG_PKGVAR")
	if !filepath.IsAbs(private) {
		return fmt.Errorf("invalid package data directory")
	}
	share, e := filepath.EvalSymlinks("/var/packages/SynoHubRecycle/shares/SynoHub")
	if e != nil || !localVolume.MatchString(share) || filepath.Base(share) != "SynoHub" {
		return fmt.Errorf("SynoHub package data share missing")
	}
	r, e := openRecycle(share, private, dsmClient())
	if e != nil {
		return e
	}
	if e = r.recover(); e != nil {
		return fmt.Errorf("recycle journal recovery failed")
	}
	sock := filepath.Join(private, "control.sock")
	if st, e := os.Lstat(sock); e == nil {
		if st.Mode()&os.ModeSocket == 0 {
			return fmt.Errorf("unexpected file at package socket path")
		}
		if e = os.Remove(sock); e != nil {
			return e
		}
	}
	ln, e := net.Listen("unix", sock)
	if e != nil {
		return e
	}
	defer ln.Close()
	if e = os.Chmod(sock, 0666); e != nil {
		return e
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	srv := http.Server{Handler: http.HandlerFunc(r.serve), ReadHeaderTimeout: 5 * time.Second}
	go func() {
		<-ctx.Done()
		c, cancel := context.WithTimeout(context.Background(), 20*time.Second)
		defer cancel()
		_ = srv.Shutdown(c)
	}()
	go func() {
		ticker := time.NewTicker(time.Hour)
		defer ticker.Stop()
		for {
			if e := r.sweep(); e != nil {
				fmt.Fprintln(os.Stderr, "could not complete scheduled recycle cleanup")
			}
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
			}
		}
	}()
	if e = srv.Serve(ln); e != nil && e != http.ErrServerClosed {
		return e
	}
	return nil
}
