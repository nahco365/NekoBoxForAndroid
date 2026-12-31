//go:build with_gvisor

package usque

import (
	"context"
	M "github.com/sagernet/sing/common/metadata"
	"net/netip"
	"testing"
	"time"
)

func TestWarpStackUDP(t *testing.T) {
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	echo := make(chan []byte, 4)
	link := &Tunnel{Close: func() {}, Read: func() ([]byte, error) {
		select {
		case <-ctx.Done():
			return nil, ctx.Err()
		case p := <-echo:
			return p, nil
		}
	}, Write: func(p []byte) error {
		if len(p) < 28 || p[9] != 17 {
			return nil
		}
		b := append([]byte(nil), p...)
		copy(b[12:16], p[16:20])
		copy(b[16:20], p[12:16])
		copy(b[20:22], p[22:24])
		copy(b[22:24], p[20:22])
		select {
		case echo <- b:
		case <-ctx.Done():
		}
		return nil
	}}
	s, err := startStack(ctx, cancel, []netip.Prefix{netip.MustParsePrefix("172.16.0.2/32")}, 1280, []*Tunnel{link})
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	c, err := s.DialContext(ctx, "udp", M.ParseSocksaddr("192.0.2.1:53"))
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	c.SetDeadline(time.Now().Add(3 * time.Second))
	if _, err := c.Write([]byte("hello")); err != nil {
		t.Fatal(err)
	}
	buf := make([]byte, 64)
	n, err := c.Read(buf)
	if err != nil || string(buf[:n]) != "hello" {
		t.Fatalf("UDP roundtrip: %v", err)
	}
}

func TestWarpSettings(t *testing.T) {
	for _, bad := range []Settings{{Connections: 9}, {MTU: 9000}, {Endpoint: "127.0.0.1"}, {Endpoint: "192.0.2.1", IPVersion: "6"}, {Congestion: "unsupported"}, {Timeout: -1}} {
		if bad.Normalize() == nil {
			t.Fatal("accepted invalid settings")
		}
	}
}
