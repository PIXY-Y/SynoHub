package main

import (
	"bufio"
	"bytes"
	"context"
	"crypto/rand"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"os/signal"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"
)

// Only data from a tracker/peer is decoded here. The torrent data plane is libtorrent.
type decoder struct {
	b []byte
	i int
}

func (d *decoder) value(depth int) (any, error) {
	if d.i >= len(d.b) || depth > 16 {
		return nil, fmt.Errorf("invalid bencode")
	}
	marker := d.b[d.i]
	d.i++
	switch marker {
	case 'i':
		j := bytes.IndexByte(d.b[d.i:], 'e')
		if j < 0 {
			return nil, io.ErrUnexpectedEOF
		}
		v, e := strconv.ParseInt(string(d.b[d.i:d.i+j]), 10, 64)
		d.i += j + 1
		return v, e
	case 'd', 'l':
		m := map[string]any{}
		var l []any
		for d.i < len(d.b) && d.b[d.i] != 'e' {
			v, e := d.value(depth + 1)
			if e != nil {
				return nil, e
			}
			if marker == 'l' {
				l = append(l, v)
			} else {
				k, ok := v.(string)
				if !ok {
					return nil, fmt.Errorf("invalid key")
				}
				v, e = d.value(depth + 1)
				if e != nil {
					return nil, e
				}
				m[k] = v
			}
		}
		if d.i >= len(d.b) {
			return nil, io.ErrUnexpectedEOF
		}
		d.i++
		if marker == 'l' {
			return l, nil
		}
		return m, nil
	default:
		d.i--
		j := bytes.IndexByte(d.b[d.i:], ':')
		if j < 1 || j > 9 {
			return nil, fmt.Errorf("invalid length")
		}
		n, e := strconv.Atoi(string(d.b[d.i : d.i+j]))
		d.i += j + 1
		if e != nil || n < 0 || n > len(d.b)-d.i {
			return nil, io.ErrUnexpectedEOF
		}
		s := string(d.b[d.i : d.i+n])
		d.i += n
		return s, nil
	}
}

type discovery struct {
	Discovery, Private bool
	Hashes, Trackers   []string
}
type offer func(net.IP, int)

func compact(s string, w int, peer offer) {
	for len(s) >= w+2 {
		peer(net.IP([]byte(s[:w])), int(binary.BigEndian.Uint16([]byte(s[w:w+2]))))
		s = s[w+2:]
	}
}

var client = &http.Client{Timeout: 12 * time.Second, Transport: &http.Transport{Proxy: nil, MaxResponseHeaderBytes: 32768}}

func httpTrack(ctx context.Context, u *url.URL, hash []byte, id string, stats counters, peer offer) time.Duration {
	q := u.Query()
	q.Set("info_hash", string(hash))
	q.Set("peer_id", id)
	q.Set("port", "0")
	q.Set("uploaded", strconv.FormatInt(stats.upload, 10))
	q.Set("downloaded", strconv.FormatInt(stats.download, 10))
	q.Set("left", strconv.FormatInt(stats.left, 10))
	q.Set("numwant", "80")
	q.Set("compact", "1")
	u.RawQuery = q.Encode()
	req, e := http.NewRequestWithContext(ctx, "GET", u.String(), nil)
	if e != nil {
		return 0
	}
	req.Header.Set("User-Agent", "SynoHubBT/0.2")
	r, e := client.Do(req)
	if e != nil {
		return 0
	}
	defer r.Body.Close()
	if r.StatusCode != 200 {
		return 0
	}
	b, e := io.ReadAll(io.LimitReader(r.Body, 1<<20))
	if e != nil {
		return 0
	}
	v, e := (&decoder{b: b}).value(0)
	if e != nil {
		return 0
	}
	m, _ := v.(map[string]any)
	if m == nil || m["failure reason"] != nil {
		return 0
	}
	if p, ok := m["peers"].(string); ok {
		compact(p, 4, peer)
	}
	if p, ok := m["peers6"].(string); ok {
		compact(p, 16, peer)
	}
	if l, ok := m["peers"].([]any); ok {
		for _, v := range l {
			p, _ := v.(map[string]any)
			ip, _ := p["ip"].(string)
			port, _ := p["port"].(int64)
			peer(net.ParseIP(ip), int(port))
		}
	}
	iv, _ := m["interval"].(int64)
	min, _ := m["min interval"].(int64)
	if iv < min {
		iv = min
	}
	if iv < 30 {
		iv = 30
	}
	if iv > 86400 {
		iv = 86400
	}
	return time.Duration(iv) * time.Second
}

var be = binary.BigEndian

func udpTrack(ctx context.Context, u *url.URL, hash []byte, id string, stats counters, peer offer) time.Duration {
	// BEP 15 packets travel on a connected, ephemeral outbound socket. No listener or mapping.
	d := net.Dialer{Timeout: 5 * time.Second}
	c, e := d.DialContext(ctx, "udp", u.Host)
	if e != nil {
		return 0
	}
	defer c.Close()
	stop := context.AfterFunc(ctx, func() { c.Close() })
	defer stop()
	query := func(b []byte, action uint32) []byte {
		be.PutUint32(b[8:], action)
		rand.Read(b[12:16])
		c.SetDeadline(time.Now().Add(5 * time.Second))
		if _, e := c.Write(b); e != nil {
			return nil
		}
		var reply [65536]byte
		n, e := c.Read(reply[:])
		if e != nil || n < 8 || be.Uint32(reply[:]) != action || !bytes.Equal(reply[4:8], b[12:16]) {
			return nil
		}
		return reply[:n]
	}
	b := make([]byte, 16)
	be.PutUint64(b, 0x41727101980)
	r := query(b, 0)
	if len(r) < 16 {
		return 0
	}
	b = make([]byte, 98)
	copy(b, r[8:16])
	copy(b[16:], hash)
	copy(b[36:], id)
	be.PutUint64(b[56:], uint64(stats.download))
	be.PutUint64(b[64:], uint64(stats.left))
	be.PutUint64(b[72:], uint64(stats.upload))
	rand.Read(b[88:92])
	be.PutUint32(b[92:], 80)
	r = query(b, 1)
	if len(r) < 20 {
		return 0
	}
	w := 4
	if c.RemoteAddr().(*net.UDPAddr).IP.To4() == nil {
		w = 16
	}
	compact(string(r[20:]), w, peer)
	iv := be.Uint32(r[8:])
	if iv < 30 {
		iv = 30
	}
	if iv > 86400 {
		iv = 86400
	}
	return time.Duration(iv) * time.Second
}

type counters struct{ left, download, upload int64 }

func tracking(ctx context.Context, urls []string, hash []byte, id string, peer offer, progress func() counters) {
	if len(urls) == 0 {
		return
	}
	current := 0
	for ctx.Err() == nil {
		var delay time.Duration
		for offset := 0; offset < len(urls) && ctx.Err() == nil; offset++ {
			idx := (current + offset) % len(urls)
			u, e := url.Parse(urls[idx])
			if e != nil || u.Host == "" {
				continue
			}
			switch strings.ToLower(u.Scheme) {
			case "http", "https":
				delay = httpTrack(ctx, u, hash, id, progress(), peer)
			case "udp":
				delay = udpTrack(ctx, u, hash, id, progress(), peer)
			}
			if delay > 0 {
				current = idx
				break
			}
		}
		if delay == 0 {
			delay = 45 * time.Second
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(delay):
		}
	}
}
func run() int {
	name, e := os.Executable()
	if e != nil {
		return 1
	}
	seed := make([]byte, 6)
	if _, e = rand.Read(seed); e != nil {
		return 1
	}
	id := "-SH0200-" + hex.EncodeToString(seed)
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	args := append([]string{}, os.Args[1:]...)
	args = append(args, "--peer-id", id)
	cmd := exec.Command(filepath.Join(filepath.Dir(name), "bt-session"), args...)
	cmd.SysProcAttr = &syscall.SysProcAttr{Pdeathsig: syscall.SIGTERM}
	input, e := cmd.StdinPipe()
	if e != nil {
		return 1
	}
	out, e := cmd.StdoutPipe()
	if e != nil {
		return 1
	}
	sig := make(chan os.Signal, 1)
	signal.Notify(sig, os.Interrupt, syscall.SIGTERM)
	defer signal.Stop(sig)
	if e = cmd.Start(); e != nil {
		fmt.Println("{\"state\":\"failed\",\"error\":\"BT session executable missing\"}")
		return 1
	}
	var lock sync.Mutex
	last := counters{left: 1}
	progress := func() counters { lock.Lock(); defer lock.Unlock(); return last }
	peer := func(ip net.IP, p int) {
		if ip == nil || ip.IsMulticast() || ip.IsUnspecified() || p < 1 || p > 65535 {
			return
		}
		fmt.Fprintf(input, "%s %d\n", ip.String(), p)
	}
	go func() {
		select {
		case <-sig:
			cmd.Process.Signal(syscall.SIGTERM)
			cancel()
		case <-ctx.Done():
		}
	}()
	var end context.CancelFunc
	defer func() {
		if end != nil {
			end()
		}
	}()
	sc := bufio.NewScanner(out)
	sc.Buffer(make([]byte, 8192), 1<<20)
	for sc.Scan() {
		s := sc.Bytes()
		var d discovery
		if json.Unmarshal(s, &d) != nil {
			continue
		}
		if d.Discovery {
			if end != nil {
				end()
			}
			var sub context.Context
			sub, end = context.WithCancel(ctx)
			for _, h := range d.Hashes {
				hash, e := hex.DecodeString(h)
				if e != nil || len(hash) != 20 {
					continue
				}
				if len(d.Trackers) > 32 {
					d.Trackers = d.Trackers[:32]
				}
				if d.Private {
					// BEP 27: consult only one of the torrent's original trackers at a time.
					go tracking(sub, d.Trackers, hash, id, peer, progress)
				} else {
					for _, u := range d.Trackers {
						go tracking(sub, []string{u}, hash, id, peer, progress)
					}
				}
				if !d.Private {
					go findDHT(sub, hash, peer)
				}
			}
			continue
		}
		var v struct {
			Total, Done, PayloadUp, PayloadDown int64
			State                               string
		}
		if json.Unmarshal(s, &v) == nil && v.State != "" {
			lock.Lock()
			last = counters{left: v.Total - v.Done, upload: v.PayloadUp, download: v.PayloadDown}
			if last.left < 1 {
				last.left = 1
			}
			lock.Unlock()
			fmt.Println(string(s))
		}
	}
	input.Close()
	e = cmd.Wait()
	if e == nil {
		return 0
	}
	if se, ok := e.(*exec.ExitError); ok && se.ExitCode() == 75 {
		return 75
	}
	return 1
}
func main() { os.Exit(run()) }
