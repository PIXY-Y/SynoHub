package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"strconv"
	"strings"
	"time"
)

type dsmIdentity struct {
	UID       int
	IsManager bool
}

type dsmFolder struct {
	Path     string
	RealPath string
	IsDir    bool
	Writable bool
}

type dsmAuth interface {
	who(sid string) (dsmIdentity, error)
	folderInfo(sid, virtualPath string) (dsmFolder, error)
}

var errUnauthorized = errors.New("DSM 登录无效或已过期")

type fsError int

func (e fsError) Error() string {
	switch e {
	case 105, 403, 407, 411:
		return "当前账号无权访问此目录"
	case 106, 107, 119:
		return errUnauthorized.Error()
	case 408:
		return "所选目录不存在或已失效"
	}
	return fmt.Sprintf("File Station 错误 %d", int(e))
}

func (e fsError) Is(target error) bool {
	return target == errUnauthorized && (e == 106 || e == 107 || e == 119)
}

type localDSM struct {
	endpoint string
	client   *http.Client
}

func newDSMClient() localDSM {
	port, e := strconv.Atoi(strings.TrimSpace(os.Getenv("SYNOHUB_DSM_PORT")))
	if e != nil || port < 1 || port > 65535 {
		port = 5000
	}
	return localDSM{
		endpoint: fmt.Sprintf("http://127.0.0.1:%d/webapi/entry.cgi", port),
		client: &http.Client{
			Timeout:       20 * time.Second,
			Transport:     &http.Transport{Proxy: nil},
			CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
		},
	}
}

func (d localDSM) call(sid, api, method string, params url.Values, out any) error {
	params.Set("api", "SYNO.FileStation."+api)
	params.Set("method", method)
	params.Set("version", "2")
	params.Set("_sid", sid)
	r, e := d.client.PostForm(d.endpoint, params)
	if e != nil {
		return errors.New("File Station 连接失败")
	}
	defer r.Body.Close()
	var v struct {
		Success bool
		Error   struct{ Code int }
		Data    json.RawMessage
	}
	if r.StatusCode != 200 || json.NewDecoder(io.LimitReader(r.Body, 2<<20)).Decode(&v) != nil {
		return errors.New("File Station 响应无效")
	}
	if !v.Success {
		return fsError(v.Error.Code)
	}
	if out != nil {
		return json.Unmarshal(v.Data, out)
	}
	return nil
}

func (d localDSM) who(sid string) (dsmIdentity, error) {
	var v struct {
		UID       int  `json:"uid"`
		IsManager bool `json:"is_manager"`
	}
	e := d.call(sid, "Info", "get", url.Values{}, &v)
	if e != nil || v.UID <= 0 {
		return dsmIdentity{}, errUnauthorized
	}
	return dsmIdentity{UID: v.UID, IsManager: v.IsManager}, nil
}

func (d localDSM) folderInfo(sid, virtualPath string) (dsmFolder, error) {
	rawPath, _ := json.Marshal([]string{virtualPath})
	var v struct {
		Files []struct {
			Path       string
			IsDir      bool `json:"isdir"`
			Code       int
			Additional struct {
				RealPath     string `json:"real_path"`
				VolumeStatus *struct {
					Readonly bool `json:"readonly"`
				} `json:"volume_status"`
				Perm *struct {
					Write  *bool `json:"write"`
					Append *bool `json:"append"`
					ACL    *struct {
						Write  *bool `json:"write"`
						Append *bool `json:"append"`
					} `json:"acl"`
				} `json:"perm"`
			}
		}
	}
	e := d.call(sid, "List", "getinfo", url.Values{
		"path":       {string(rawPath)},
		"additional": {`["real_path","perm","volume_status"]`},
	}, &v)
	if e != nil {
		return dsmFolder{}, e
	}
	if len(v.Files) != 1 {
		return dsmFolder{}, errors.New("File Station 未确认所选目录")
	}
	f := v.Files[0]
	if f.Code != 0 {
		return dsmFolder{}, fsError(f.Code)
	}
	if f.Path != virtualPath || !f.IsDir || !strings.HasPrefix(f.Additional.RealPath, "/") {
		return dsmFolder{}, errors.New("目标必须是有效的 DSM 文件夹")
	}
	writable := true
	if f.Additional.VolumeStatus != nil && f.Additional.VolumeStatus.Readonly {
		writable = false
	} else if f.Additional.Perm != nil {
		perm := f.Additional.Perm
		writePtr, appendPtr := perm.Write, perm.Append
		if perm.ACL != nil {
			writePtr, appendPtr = perm.ACL.Write, perm.ACL.Append
		}
		if writePtr != nil && !*writePtr {
			writable = false
		}
		if appendPtr != nil && !*appendPtr {
			writable = false
		}
	}
	return dsmFolder{
		Path:     f.Path,
		RealPath: f.Additional.RealPath,
		IsDir:    f.IsDir,
		Writable: writable,
	}, nil
}
