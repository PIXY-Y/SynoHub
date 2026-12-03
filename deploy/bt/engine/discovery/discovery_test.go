package main

import (
	"bytes"
	"context"
	"fmt"
	"net"
	"net/url"
	"testing"
	"time"
)

func TestUDPTrackerAndDHT(t *testing.T) {
	hash := bytes.Repeat([]byte{0x31}, 20)
	id := "-TB0001-0123456789ab"
	for _, proto := range []string{"tracker", "DHT"} {
		t.Run(proto, func(t *testing.T) {
			s, e := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
			if e != nil {
				t.Fatal(e)
			}
			defer s.Close()
			s.SetDeadline(time.Now().Add(5 * time.Second))
			server := make(chan error, 1)
			go func() {
				b := make([]byte, 1500)
				n, addr, e := s.ReadFromUDP(b)
				if e != nil {
					server <- e
					return
				}
				ep := []byte{127, 0, 0, 1, 0x30, 0x39}
				if proto == "tracker" {
					if n != 16 || be.Uint64(b) != 0x41727101980 {
						server <- fmt.Errorf("connection request")
						return
					}
					r := make([]byte, 16)
					copy(r[4:], b[12:16])
					be.PutUint64(r[8:], 17)
					s.WriteToUDP(r, addr)
					n, addr, e = s.ReadFromUDP(b)
					if e != nil || n != 98 || be.Uint32(b[8:]) != 1 || !bytes.Equal(b[16:36], hash) || string(b[36:56]) != id || be.Uint64(b[56:]) != 25 || be.Uint64(b[64:]) != 100 || be.Uint64(b[72:]) != 6 || be.Uint16(b[96:]) != 0 {
						server <- fmt.Errorf("announce fields")
						return
					}
					r = make([]byte, 20)
					be.PutUint32(r, 1)
					copy(r[4:], b[12:16])
					be.PutUint32(r[8:], 60)
					s.WriteToUDP(append(r, ep...), addr)
				} else {
					v, e := (&decoder{b: b[:n]}).value(0)
					if e != nil {
						server <- e
						return
					}
					q := v.(map[string]any)
					if q["q"] != "get_peers" || q["ro"] != int64(1) || q["a"].(map[string]any)["info_hash"] != string(hash) {
						server <- fmt.Errorf("DHT query")
						return
					}
					body := []byte("d1:rd2:id20:" + id + "6:valuesl6:")
					body = append(body, ep...)
					body = append(body, "ee1:t4:"+q["t"].(string)+"1:y1:re"...)
					s.WriteToUDP(body, addr)
				}
				server <- nil
			}()
			got := 0
			offer := func(ip net.IP, p int) {
				if ip.String() == "127.0.0.1" && p == 12345 {
					got++
				}
			}
			if proto == "tracker" {
				u, _ := url.Parse("udp://" + s.LocalAddr().String())
				if delay := udpTrack(context.Background(), u, hash, id, counters{left: 100, download: 25, upload: 6}, offer); delay != time.Minute {
					t.Errorf("tracker interval: %s", delay)
				}
			} else {
				lookupNode(context.Background(), s.LocalAddr().String(), hash, []byte(id), offer)
			}
			if e := <-server; e != nil {
				t.Fatal(e)
			}
			if got != 1 {
				t.Errorf("got %d peers", got)
			}
		})
	}
}
