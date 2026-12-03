package main

import (
	"bytes"
	"context"
	"crypto/rand"
	"fmt"
	"net"
	"sort"
	"time"
)

type node struct {
	distance []byte
	address  string
}

func lookupNode(ctx context.Context, address string, hash, id []byte, peer offer) []node {
	d := net.Dialer{Timeout: 2 * time.Second}
	c, e := d.DialContext(ctx, "udp", address)
	if e != nil {
		return nil
	}
	defer c.Close()
	stop := context.AfterFunc(ctx, func() { c.Close() })
	defer stop()
	var tx [4]byte
	rand.Read(tx[:])
	q := []byte("d1:ad2:id20:")
	q = append(q, id...)
	q = append(q, "9:info_hash20:"...)
	q = append(q, hash...)
	q = append(q, "e1:q9:get_peers2:roi1e1:t4:"...)
	q = append(q, tx[:]...)
	q = append(q, "1:y1:qe"...)
	c.SetDeadline(time.Now().Add(2500 * time.Millisecond))
	if _, e = c.Write(q); e != nil {
		return nil
	}
	b := make([]byte, 8192)
	n, e := c.Read(b)
	if e != nil {
		return nil
	}
	v, e := (&decoder{b: b[:n]}).value(0)
	if e != nil {
		return nil
	}
	m, _ := v.(map[string]any)
	if m["t"] != string(tx[:]) || m["y"] != "r" {
		return nil
	}
	r, _ := m["r"].(map[string]any)
	if list, ok := r["values"].([]any); ok {
		for _, v := range list {
			if str, ok := v.(string); ok && (len(str) == 6 || len(str) == 18) {
				compact(str, len(str)-2, peer)
			}
		}
	}
	var result []node
	for _, x := range []struct {
		name  string
		width int
	}{{"nodes", 4}, {"nodes6", 16}} {
		s, _ := r[x.name].(string)
		w := 20 + x.width + 2
		for len(s) >= w {
			dist := make([]byte, 20)
			for i := range dist {
				dist[i] = s[i] ^ hash[i]
			}
			ip := net.IP([]byte(s[20 : 20+x.width]))
			p := be.Uint16([]byte(s[w-2 : w]))
			if p > 0 && ip.IsGlobalUnicast() && !ip.IsPrivate() {
				result = append(result, node{dist, net.JoinHostPort(ip.String(), fmt.Sprint(p))})
			}
			s = s[w:]
		}
	}
	return result
}

// BEP 5 read-only lookup. Never binds a server, publishes a peer port, or answers queries.
func findDHT(ctx context.Context, hash []byte, peer offer) {
	id := make([]byte, 20)
	rand.Read(id)
	for ctx.Err() == nil {
		var todo []node
		for _, h := range []string{"router.bittorrent.com:6881", "router.utorrent.com:6881", "dht.transmissionbt.com:6881"} {
			todo = append(todo, node{bytes.Repeat([]byte{255}, 20), h})
		}
		seen := map[string]bool{}
		for count := 0; count < 45 && len(todo) > 0 && ctx.Err() == nil; {
			n := 0
			returned := make(chan []node, 3)
			for len(todo) > 0 && n < 3 {
				t := todo[0]
				todo = todo[1:]
				if seen[t.address] {
					continue
				}
				seen[t.address] = true
				n++
				count++
				go func(t node) { returned <- lookupNode(ctx, t.address, hash, id, peer) }(t)
			}
			for i := 0; i < n; i++ {
				todo = append(todo, (<-returned)...)
			}
			sort.Slice(todo, func(i, j int) bool { return bytes.Compare(todo[i].distance, todo[j].distance) < 0 })
			if len(todo) > 128 {
				todo = todo[:128]
			}
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(3 * time.Minute):
		}
	}
}
