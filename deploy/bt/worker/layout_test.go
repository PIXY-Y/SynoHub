package main

import (
	"strings"
	"testing"
)

func TestControlLayoutRejectsUntrustedParentWriters(t *testing.T) {
	a := "ACL version: 1\n[0] group:administrators:allow:rwxpdDaARWcCo:fd--\n[1] user:SynoHubBT:allow:rwxpdDaARWcCo:fd--\n[2] user:SynoHubRecycle:allow:rwxpdDaARWc--:fd--\n[3] user:SynoHubOpenList:allow:rwxpdDaARWc--:fd--"
	if !trustedParentACL(a) || !trustedParentACL(a+"\n[4] everyone::allow:r-x---a-R-c--:fd--") {
		t.Fatal("legitimate root rejected")
	}
	for _, writer := range []string{"everyone:", "group:users", "user:SynoHubUnknown", "user:other"} {
		if trustedParentACL(a + "\n[4] " + writer + ":allow:-----D-------:fd--") {
			t.Fatal(writer)
		}
	}
	if allowedACL(a) {
		t.Fatal("allowed other package accounts into BT controls")
	}
}
func TestLayoutQuarantineAndSeparatedDownloadPaths(t *testing.T) {
	q := fixtureQueue(t)
	q.controlRoot = centralControl
	src, e := q.folder(&task{Path: centralControl + "/downloads"})
	if e != nil {
		t.Fatal(e)
	}
	src.Close()
	for _, p := range []string{centralControl, centralControl + "/metadata", centralControl + "/inbox", legacyControl + "/downloads"} {
		if d, e := q.folder(&task{Path: p}); e == nil {
			d.Close()
			t.Fatal(p)
		}
	}
	if !validControlRoot("/volume1/SynoHub/BT") || !validControlRoot("/volume3/SynoHubBT") || validControlRoot("/volume1/anything/BT") {
		t.Fatal("root validation")
	}
	if strings.Contains(q.absoluteFolder(&task{Path: centralControl + "/downloads"}), legacyControl) {
		t.Fatal("legacy path remapped incorrectly")
	}

}

func TestReadOnlyDSMShareMapFindsOnlyExactLegacySection(t *testing.T) {
	body := "[Other]\n path=/volume2/Other\n[SynoHubBT]\n path=/volume1/SynoHubBT\n[Another]\n path=/volume1/Another\n"
	p, e := legacyRegisteredPath(body)
	if e != nil || p != "/volume1/SynoHubBT" {
		t.Fatal(p, e)
	}
	for _, bad := range []string{"[Other]\npath=/volume1/SynoHubBT", "[SynoHubBT]\npath=/volume1/Other", body + "[SynoHubBT]\npath=/volume2/SynoHubBT"} {
		if _, e = legacyRegisteredPath(bad); e == nil {
			t.Fatal("accepted ambiguous mapping")
		}
	}
}
