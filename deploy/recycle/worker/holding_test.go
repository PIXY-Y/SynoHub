package main

import (
	"errors"
	"os"
	"os/exec"
	"path/filepath"
	"syscall"
	"testing"
)

func TestRetryEmptyOwnedInheritedDirectoryWithoutTouchingExistingData(t *testing.T) {
	p := filepath.Join(t.TempDir(), "bin")
	private := t.TempDir()
	if e := os.Mkdir(p, 0700); e != nil {
		t.Fatal(e)
	}
	old, _ := os.Lstat(p)
	// This simulated DSM share retains its inherited ACL even after fchmod,
	// whereas an inode created in the package's private directory is plain Unix.
	classify := func(s string) (bool, error) {
		i, e := os.Lstat(s)
		if e != nil {
			return false, e
		}
		return !os.SameFile(i, old), nil
	}
	if e := ensureHoldingDir(p, 0711, private, classify); e != nil {
		t.Fatal(e)
	}
	fixed, e := os.Lstat(p)
	if e != nil || os.SameFile(old, fixed) || fixed.Mode().Perm() != 0711 {
		t.Fatal("did not cleanly replace the empty directory", e)
	}
	if e = os.WriteFile(filepath.Join(p, "keep"), []byte("unchanged"), 0600); e != nil {
		t.Fatal(e)
	}
	if e = ensureHoldingDir(p, 0711, private, classify); e != nil {
		t.Fatal(e)
	}
	if same, _ := os.Lstat(p); !os.SameFile(same, fixed) {
		t.Fatal("healthy directory replaced")
	}
	if e = os.Chmod(p, 0750); e != nil {
		t.Fatal(e)
	}
	if e = ensureHoldingDir(p, 0711, private, classify); e == nil {
		t.Fatal("adopted nonempty unexpected folder")
	}
	if left, _ := os.Lstat(p); !os.SameFile(left, fixed) || left.Mode().Perm() != 0750 {
		t.Fatal("modified existing directory")
	}
	if b, _ := os.ReadFile(filepath.Join(p, "keep")); string(b) != "unchanged" {
		t.Fatal("modified user content")
	}
	if es, _ := os.ReadDir(private); len(es) != 0 {
		t.Fatal("leaked staging directory")
	}
}

func TestDirectoryAclProbeReportsPermissionErrorAndRejectsSymlink(t *testing.T) {
	denied := errors.New("permission denied")
	if ok, e := reportedLinuxACL("(synoacltool.c, 376) It's Linux mode", errors.New("exit 1")); !ok || e != nil {
		t.Fatal(ok, e)
	}
	if ok, e := reportedLinuxACL("Permission denied", denied); ok || !errors.Is(e, denied) {
		t.Fatal(ok, e)
	}
	if ok, e := reportedLinuxACL("ACL version: 1\nArchive: has_ACL,is_inherit", nil); ok || e != nil {
		t.Fatal(ok, e)
	}
	const dsm74 = "ACL version: No ACL\nArchive: is_support_ACL\nOwner: [SynoHubRecycle(user)]"
	if ok, e := reportedLinuxACL(dsm74, nil); !ok || e != nil {
		t.Fatal("DSM 7.4 no-ACL reply rejected", ok, e)
	}
	if ok, e := reportedLinuxACL(dsm74, denied); ok || e == nil {
		t.Fatal("failed command accepted")
	}
	if ok, e := reportedLinuxACL("ACL version: No ACL\nArchive: is_support_ACL,is_inherit", nil); ok || e != nil {
		t.Fatal("unverified inherited ACL accepted")
	}
	if ok, e := reportedLinuxACL("", nil); ok || e == nil {
		t.Fatal("unknown reply accepted")
	}
	root := t.TempDir()
	link := filepath.Join(t.TempDir(), "bin")
	if e := os.Symlink(root, link); e != nil {
		t.Fatal(e)
	}
	before, _ := os.Lstat(root)
	if e := ensureHoldingDir(link, 0711, t.TempDir(), func(string) (bool, error) { return true, nil }); e == nil {
		t.Fatal("followed link")
	}
	after, _ := os.Lstat(root)
	if after.Mode() != before.Mode() {
		t.Fatal("changed linked directory")
	}
}

// Exercise Linux DAC and actual EXDEV with the non-root package identity. In
// particular, reading an existing 000 directory to decide if it is empty fails;
// only the kernel's rename emptiness check is used on that path.
func TestNonrootRetryOfUnreadableDirAcrossFilesystems(t *testing.T) {
	if share := os.Getenv("RECYCLE_FIXTURE_SHARE"); share != "" {
		staging := os.Getenv("RECYCLE_FIXTURE_PRIVATE")
		posix := func(string) (bool, error) { return true, nil }
		if e := ensureHoldingDir(filepath.Join(share, "empty"), 0711, staging, posix); e != nil {
			t.Fatal(e)
		}
		if e := ensureHoldingDir(filepath.Join(share, "contains-user-file"), 0711, staging, posix); e == nil {
			t.Fatal("replaced nonempty unreadable directory")
		}
		return
	}
	if os.Geteuid() != 0 {
		t.Skip("isolated Linux root required to run a package UID")
	}
	tmp, e := os.MkdirTemp("/tmp", "recycle-dac-")
	if e != nil {
		t.Fatal(e)
	}
	defer os.RemoveAll(tmp)
	stage, e := os.MkdirTemp("/dev/shm", "recycle-dac-")
	if e != nil {
		t.Skip("no /dev/shm fixture")
	}
	defer os.RemoveAll(stage)
	a, _ := os.Stat(tmp)
	b, _ := os.Stat(stage)
	if a.Sys().(*syscall.Stat_t).Dev == b.Sys().(*syscall.Stat_t).Dev {
		t.Skip("separate mounts required")
	}
	const uid = 65534
	for _, d := range []string{tmp, stage} {
		if e = os.Chown(d, uid, uid); e != nil {
			t.Fatal(e)
		}
	}
	for _, name := range []string{"empty", "contains-user-file"} {
		p := filepath.Join(tmp, name)
		if e = os.Mkdir(p, 0700); e != nil {
			t.Fatal(e)
		}
		if name == "contains-user-file" {
			if e = os.WriteFile(filepath.Join(p, "keep"), []byte("keep"), 0600); e != nil {
				t.Fatal(e)
			}
		}
		if e = os.Chown(p, uid, uid); e != nil {
			t.Fatal(e)
		}
		if e = os.Chmod(p, 0000); e != nil {
			t.Fatal(e)
		}
	}
	c := exec.Command(os.Args[0], "-test.run=^TestNonrootRetryOfUnreadableDirAcrossFilesystems$")
	c.Env = append(os.Environ(), "RECYCLE_FIXTURE_SHARE="+tmp, "RECYCLE_FIXTURE_PRIVATE="+stage)
	c.SysProcAttr = &syscall.SysProcAttr{Credential: &syscall.Credential{Uid: uid, Gid: uid}}
	if out, e := c.CombinedOutput(); e != nil {
		t.Fatalf("non-root retry: %v %s", e, out)
	}
	good, _ := os.Lstat(filepath.Join(tmp, "empty"))
	untouched, _ := os.Lstat(filepath.Join(tmp, "contains-user-file"))
	if good.Mode().Perm() != 0711 || untouched.Mode().Perm() != 0 {
		t.Fatal("wrong directory mode after repair")
	}
	if b, e := os.ReadFile(filepath.Join(tmp, "contains-user-file", "keep")); e != nil || string(b) != "keep" {
		t.Fatal("lost content", e)
	}
}
