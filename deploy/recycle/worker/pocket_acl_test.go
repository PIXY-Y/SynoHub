package main

import (
	"strings"
	"testing"
)

func TestNativeDsmPocketRequiresTwoScopedACEs(t *testing.T) {
	const report = "ACL version: 1\nArchive: has_ACL,is_support_ACL\nOwner: [pkg(user)]\n---------------------\n[0] user:pkg:allow:rwxpdDaARWcCo:---- (level:0)\n[1] user:alice:allow:rwxpdDaARWc--:---- (level:0)"
	if e := checkPocketACEs(report, "pkg", "alice"); e != nil {
		t.Fatal(e)
	}
	for _, bad := range []string{
		strings.Replace(report, "---------------------", "----unexpected----", 1),
		report + "\n[2] everyone::allow:r-x---a------:---- (level:1)",
		strings.Replace(report, "has_ACL,is_support_ACL", "is_inherit,is_support_ACL,has_ACL", 1),
		strings.Replace(report, "rwxpdDaARWc--:----", "rwxpdDaARWcCo:----", 1),
		strings.Replace(report, "user:alice:", "group:users:", 1),
		strings.Replace(report, "(level:0)", "(level:1)", 1),
		report[:strings.Index(report, "[1]")],
	} {
		if checkPocketACEs(bad, "pkg", "alice") == nil {
			t.Fatal("unexpected ACL accepted", bad)
		}
	}
	if safeAceUser("alice:allow:foo") || safeAceUser("a\nb") || !safeAceUser("two names") {
		t.Fatal("invalid ACL name validation")
	}
}
