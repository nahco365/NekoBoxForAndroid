package usque

import (
	"context"
	"crypto/x509"
	"encoding/json"
	"encoding/pem"
	"errors"
	"net"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"sync/atomic"
	"testing"
	"time"

	M "github.com/sagernet/sing/common/metadata"
	N "github.com/sagernet/sing/common/network"
)

// Simulate a mobile link where UDP packets disappear but HTTPS works.
type blockedUDP struct {
	N.Dialer
	tcp      string
	tries    atomic.Int32
	canceled chan struct{}
}

func (d *blockedUDP) ListenPacket(ctx context.Context, _ M.Socksaddr) (net.PacketConn, error) {
	<-ctx.Done()
	close(d.canceled)
	return nil, ctx.Err()
}
func (d *blockedUDP) DialContext(ctx context.Context, network string, dest M.Socksaddr) (net.Conn, error) {
	d.tries.Add(1)
	return d.Dialer.DialContext(ctx, network, M.ParseSocksaddr(d.tcp))
}

func TestAutoFallbackBeforeURLTestDeadline(t *testing.T) {
	device, _ := decode(pendingDevice(t, "auto"))
	key, _ := device.GetEcPrivateKey()
	pub, _ := x509.MarshalPKIXPublicKey(&key.PublicKey)
	device.EndpointPubKey = string(pem.EncodeToMemory(&pem.Block{Type: "PUBLIC KEY", Bytes: pub}))
	device.EndpointV4, device.EndpointH2V4, device.IPv4 = "192.0.2.1", "192.0.2.2", "172.16.0.2"
	record, _ := json.Marshal(device)
	cfg, err := TLSConfig(device.PrivateKey, device.EndpointPubKey, serverName)
	if err != nil {
		t.Fatal(err)
	}
	server := httptest.NewUnstartedServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.ProtoMajor != 2 || r.Method != "CONNECT" || r.Header.Get("Cf-Connect-Proto") != "cf-connect-ip" || r.TLS.ServerName != serverName {
			w.WriteHeader(400)
			return
		}
		w.WriteHeader(200)
		w.(http.Flusher).Flush()
		<-r.Context().Done()
	}))
	server.TLS = cfg.Clone()
	server.TLS.NextProtos = []string{"h2"}
	server.TLS.VerifyPeerCertificate = nil
	server.EnableHTTP2 = true
	server.StartTLS()
	defer server.Close()
	via := &blockedUDP{Dialer: N.SystemDialer, tcp: server.Listener.Addr().String(), canceled: make(chan struct{})}
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()
	link, err := (Settings{}).Connect(ctx, record, via)
	if err != nil {
		t.Fatalf("H2 attempts=%d: %v", via.tries.Load(), err)
	}
	defer link.Close()
	if link.HTTP != "h2" || via.tries.Load() != 1 {
		t.Fatal("unexpected fallback")
	}
	select {
	case <-via.canceled:
	case <-time.After(time.Second):
		t.Fatal("lost UDP attempt was not canceled")
	}
}

func TestRaceTargetsKeepsWinnerUntilClosed(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	var winner context.Context
	attempts := 0
	link, err := raceTargets(ctx, []target{{http: "h3"}, {http: "h2"}}, func(c context.Context, d target) (*Tunnel, error) {
		attempts++
		winner = c
		return &Tunnel{HTTP: d.http, Close: func() {}}, nil
	})
	if err != nil || attempts != 1 || link.HTTP != "h3" || winner.Err() != nil {
		t.Fatal("did not retain preferred connection")
	}
	link.Close()
	if winner.Err() == nil {
		t.Fatal("winner not released")
	}
}

func TestFailureDetailsAreSafe(t *testing.T) {
	addr := netip.MustParseAddrPort("192.0.2.1:443")
	_, err := raceTargets(context.Background(), []target{{addr, "h3"}, {addr, "h2"}}, func(ctx context.Context, d target) (*Tunnel, error) {
		if d.http == "h3" {
			return nil, errors.New("secret: token")
		}
		return nil, rejectedStatus(403)
	})
	if err == nil || err.Error() != "warp: h3/v4 connection failed, h2/v4 HTTP 403" {
		t.Fatal("unexpected error details")
	}
}
