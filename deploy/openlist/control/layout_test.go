package main

import (
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"testing"
)

func TestSharedRootNeverBecomesBrowsableDrive(t *testing.T) {
	for _, bad := range []string{"/volume1/SynoHub", "/volume1/SynoHub/配网", "/volume1/SynoHub/回收站", "/volume1/SynoHub/网盘/../配网", "/volume/SynoHubDrive"} {
		if driveLocation.MatchString(bad) {
			t.Fatal("accepted non-drive", bad)
		}
	}
	if !driveLocation.MatchString("/volume10/SynoHub/网盘") || driveLocalLabel("/volume10/SynoHub/网盘") != "SynoHub/网盘" {
		t.Fatal("new layout")
	}
	if !driveLocation.MatchString("/volume3/SynoHubDrive") || driveLocalLabel("/volume3/SynoHubDrive") != "SynoHubDrive" {
		t.Fatal("legacy layout")
	}
}

// Give the test its own DSM-shaped volume below TempDir instead of using any
// real /volumeN or /var/packages directory. Keep the production suffix rules.
func driveVolumeFixture(t *testing.T) (volume, links string) {
	t.Helper()
	root, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	original := driveLocation
	driveLocation = regexp.MustCompile("^" + regexp.QuoteMeta(root) + strings.TrimPrefix(original.String(), "^"))
	t.Cleanup(func() { driveLocation = original })
	volume, links = filepath.Join(root, "volume20"), t.TempDir()
	if err := os.Mkdir(volume, 0700); err != nil {
		t.Fatal(err)
	}
	return volume, links
}

func linkShareFixture(t *testing.T, volume, links, name string) string {
	t.Helper()
	p := filepath.Join(volume, name)
	if err := os.Mkdir(p, 0700); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink(p, filepath.Join(links, name)); err != nil {
		t.Fatal(err)
	}
	return p
}

func TestFirstRegistrationAndExistingDrive(t *testing.T) {
	for _, tc := range []struct {
		name                                          string
		central, oldShare, alreadyRegistered, wantErr bool
	}{
		{"first-package-on-empty-volume", true, false, false, false},
		{"first-registration-with-both-links", true, true, false, false},
		{"empty-registry-with-only-stale-link", false, true, false, true},
		{"registered-legacy-drive-survives-upgrade", true, true, true, false},
		{"registered-legacy-drive-with-only-old-link", false, true, true, false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			v, links := driveVolumeFixture(t)
			root := filepath.Join(v, "SynoHub", "网盘")
			old := filepath.Join(v, "SynoHubDrive")
			if tc.central {
				linkShareFixture(t, v, links, "SynoHub")
			}
			if tc.oldShare {
				linkShareFixture(t, v, links, "SynoHubDrive")
				if err := os.WriteFile(filepath.Join(old, "existing"), []byte("keep"), 0600); err != nil {
					t.Fatal(err)
				}
			}
			var registered []storage
			if tc.alreadyRegistered {
				a, _ := json.Marshal(obj{"root_folder_path": old})
				registered = []storage{{Mount: "/NAS", Driver: "Local", Status: "work", Addition: string(a)}}
			}
			creates := 0
			s := control{upstream: &http.Client{Transport: infoTransport(func(r *http.Request) (*http.Response, error) {
				switch r.URL.Path {
				case "/api/admin/storage/list":
					b, _ := json.Marshal(obj{"code": 200, "data": obj{"total": len(registered), "content": registered}})
					return infoResponse(string(b)), nil
				case "/api/admin/storage/create":
					var row storage
					if err := json.NewDecoder(r.Body).Decode(&row); err != nil {
						t.Fatal(err)
					}
					var a struct {
						Root string `json:"root_folder_path"`
					}
					if err := json.Unmarshal([]byte(row.Addition), &a); err != nil || a.Root != root || row.Driver != "Local" || row.Mount != "/NAS" {
						t.Fatalf("wrong new storage: %+v (%v)", row, err)
					}
					row.Status = "work"
					registered = append(registered, row)
					creates++
					return infoResponse(`{"code":200}`), nil
				default:
					t.Fatalf("unexpected route %q", r.URL.Path)
					return nil, nil
				}
			})}}
			err := s.initLocal(links)
			if (err != nil) != tc.wantErr {
				t.Fatalf("initLocal error: %v", err)
			}
			if err == nil {
				expected := root
				if tc.alreadyRegistered {
					expected = old
				}
				if s.local != expected {
					t.Fatalf("local=%q, want %q", s.local, expected)
				}
				if err = s.initLocal(links); err != nil {
					t.Fatalf("restart: %v", err)
				}
			}
			wantCreates := 0
			if !tc.alreadyRegistered && !tc.wantErr {
				wantCreates = 1
			}
			if creates != wantCreates {
				t.Fatalf("create count=%d, want %d", creates, wantCreates)
			}
			if tc.oldShare {
				data, err := os.ReadFile(filepath.Join(old, "existing"))
				if err != nil || string(data) != "keep" {
					t.Fatal("legacy content changed", err)
				}
			} else if _, err := os.Stat(old); !os.IsNotExist(err) {
				t.Fatal("created legacy root", err)
			}
			if wantCreates == 0 {
				if _, err := os.Stat(root); !os.IsNotExist(err) {
					t.Fatal("unexpected new directory", err)
				}
			}
		})
	}
}
