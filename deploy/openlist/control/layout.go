package main

import (
	"os"
	"path/filepath"
	"regexp"
	"strings"
)

// Only the old dedicated share and the new dedicated SUBFOLDER are valid.
// Never treat the common SynoHub share (including provisioning and recycle) as /NAS.
var driveLocation = regexp.MustCompile(`^/volume[1-9][0-9]*/(SynoHubDrive|SynoHub/网盘)$`)

func trustedDriveLocation(p string) bool {
	if !driveLocation.MatchString(p) {
		return false
	}
	real, e := filepath.EvalSymlinks(p)
	return e == nil && real == p
}
func newDriveLocation(links string) (string, error) {
	share, e := filepath.EvalSymlinks(filepath.Join(links, "SynoHub"))
	// A stale legacy resource link is not a registered /NAS. First registration
	// always waits for DSM's common share; initLocal preserves existing mappings.
	if e != nil || !driveLocation.MatchString(filepath.Join(share, "网盘")) {
		return "", fail("未找到 DSM 分配的 SynoHub 共享文件夹")
	}
	root := filepath.Join(share, "网盘")
	if e = os.Mkdir(root, 0750); e != nil && !os.IsExist(e) {
		return "", e
	}
	if !trustedDriveLocation(root) {
		return "", fail("网盘目录不能是符号链接")
	}
	return root, nil
}
func driveLocalLabel(p string) string {
	if strings.HasSuffix(p, "/SynoHub/网盘") {
		return "SynoHub/网盘"
	}
	return "SynoHubDrive"
}
