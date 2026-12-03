package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strings"
	"syscall"
	"unicode"
)

const pkg = "SynoHubBT"
const base = "/var/packages/" + pkg

var vol = regexp.MustCompile(`^/volume[0-9]+$`)
var uuid = regexp.MustCompile(`^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$`)

func segment(s string) bool {
	return len(s) > 0 && len(s) <= 255 && s != "." && s != ".." && strings.TrimSpace(s) == s && !strings.ContainsAny(s, "/:\\") && strings.IndexFunc(s, unicode.IsControl) < 0 && !strings.HasPrefix(s, "@") && !strings.HasPrefix(s, "#")
}
func aclGet(s string) ([]byte, error) {
	return exec.Command("/usr/syno/bin/synoacltool", "-get", s).Output()
}
func readSmall(r *os.Root, p string) ([]byte, error) {
	i, e := r.Lstat(p)
	if e != nil {
		return nil, e
	}
	if !i.Mode().IsRegular() || i.Size() > 65536 {
		return nil, errors.New("not small regular file")
	}
	f, e := r.Open(p)
	if e != nil {
		return nil, e
	}
	defer f.Close()
	if e = regular(f); e != nil {
		return nil, e
	}
	b, e := io.ReadAll(io.LimitReader(f, 65537))
	if len(b) > 65536 {
		return nil, errors.New("too large")
	}
	return b, e
}
func regular(f *os.File) error {
	i, e := f.Stat()
	if e != nil {
		return e
	}
	if !i.Mode().IsRegular() || i.Sys().(*syscall.Stat_t).Nlink != 1 {
		return errors.New("not standalone regular file")
	}
	return nil
}
func atomic(r *os.Root, path string, b []byte) error {
	// One daemon holds the package lock. Control JSON is renamed only after writing the complete content.
	t := path + ".working"
	r.Remove(t)
	f, e := r.OpenFile(t, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0600)
	if e != nil {
		return e
	}
	defer r.Remove(t)
	if _, e = f.Write(b); e == nil {
		e = f.Sync()
	}
	ce := f.Close()
	if e == nil {
		e = ce
	}
	if e != nil {
		return e
	}
	return r.Rename(t, path)
}
func writeJSON(r *os.Root, path string, x any) error {
	b, e := json.Marshal(x)
	if e != nil {
		return e
	}
	return atomic(r, path, b)
}
func openDir(root *os.Root, parts []string, create bool) (*os.Root, error) {
	r, e := root.OpenRoot(".")
	if e != nil {
		return nil, e
	}
	for _, p := range parts {
		if !segment(p) {
			r.Close()
			return nil, errors.New("invalid segment")
		}
		i, err := r.Lstat(p)
		if os.IsNotExist(err) && create {
			err = r.Mkdir(p, 0770)
			if err == nil {
				i, err = r.Lstat(p)
			}
		}
		if err != nil || !i.IsDir() {
			r.Close()
			return nil, errors.New("invalid or inaccessible directory")
		}
		n, err := r.OpenRoot(p)
		r.Close()
		if err != nil {
			return nil, err
		}
		r = n
	}
	return r, nil
}

func allowedACL(output string) bool {
	// Synology ACL tool uses [n] type:name:allow|deny:permissions:inheritance. Refuse unknown/default Unix ACLs.
	admins, service := false, false
	for _, line := range strings.Split(output, "\n") {
		line = strings.TrimSpace(line)
		if !strings.HasPrefix(line, "[") {
			continue
		}
		i := strings.Index(line, "]")
		if i < 0 {
			return false
		}
		p := strings.Split(strings.TrimSpace(line[i+1:]), ":")
		if len(p) < 5 {
			return false
		}
		if p[2] == "deny" {
			continue
		}
		if p[2] != "allow" {
			return false
		}
		if strings.Trim(p[3], "-") == "" {
			continue
		}
		switch p[0] + ":" + p[1] {
		case "group:administrators":
			admins = admins || strings.Contains(p[3], "r") && strings.Contains(p[3], "w")
		case "user:" + pkg:
			service = service || strings.Contains(p[3], "r") && strings.Contains(p[3], "w")
		case "user:root", "user:SYSTEM":
		default:
			return false
		}
	}
	return admins && service
}
func guardDir(root string) error {
	real, e := filepath.EvalSymlinks(root)
	if e != nil || real != root || !validControlRoot(real) {
		return errors.New("Invalid DSM data-share path")
	}
	if filepath.Base(real) == "BT" {
		if err := guardParent(filepath.Dir(real)); err != nil {
			return err
		}
	}
	for _, s := range []string{"", "inbox", "status", "metadata", "downloads"} {
		p := filepath.Join(real, s)
		i, e := os.Lstat(p)
		if os.IsNotExist(e) && s != "" {
			continue
		}
		if e != nil || !i.IsDir() {
			return errors.New("Invalid DSM control folder")
		}
		// group/admin and pkg need inherited rights. Allow no group/users/everyone exception.
		out, e := aclGet(p)
		if e != nil || !allowedACL(string(out)) {
			return fmt.Errorf("Control share must grant read/write only to administrators and %s: %s", pkg, s)
		}
	}
	return nil
}
