package usque

import (
	"bytes"
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/x509"
	"encoding/hex"
	"encoding/json"
	"encoding/pem"
	"errors"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"strings"
	"testing"
	"time"

	"github.com/Diniboy1123/usque/models"
	"github.com/quic-go/quic-go/http3"
	N "github.com/sagernet/sing/common/network"
)

type registrationTransport func(*http.Request) (*http.Response, error)

func (f registrationTransport) RoundTrip(req *http.Request) (*http.Response, error) {
	return f(req)
}

func TestIndependentRegistrationSerials(t *testing.T) {
	// Intercept the upstream registration call before DNS or socket creation.
	original := http.DefaultTransport
	defer func() { http.DefaultTransport = original }()
	seen := map[string]bool{}
	http.DefaultTransport = registrationTransport(func(req *http.Request) (*http.Response, error) {
		defer req.Body.Close()
		var body models.Registration
		if req.Method != http.MethodPost || json.NewDecoder(req.Body).Decode(&body) != nil {
			t.Fatal("unexpected request")
		}
		serial, err := hex.DecodeString(body.Serial)
		if err != nil || len(serial) != 8 || seen[body.Serial] {
			t.Fatal("missing, malformed or reused device serial")
		}
		seen[body.Serial] = true
		return &http.Response{
			StatusCode: http.StatusOK,
			Body:       io.NopCloser(strings.NewReader(`{"id":"test","token":"dummy"}`)),
		}, nil
	})
	for range 2 {
		if _, err := Register(true); err != nil {
			t.Fatal(err)
		}
	}
	if len(seen) != 2 {
		t.Fatal("expected two registration requests")
	}
}

func pendingDevice(t *testing.T, id string) []byte {
	t.Helper()
	record, err := register(true, func(_, _, _ string, accepted bool) (*models.AccountData, error) {
		if !accepted {
			t.Fatal("missing consent")
		}
		return &models.AccountData{ID: id, Token: "mock-token"}, nil
	})
	if err != nil {
		t.Fatal(err)
	}
	return record
}

func TestEnrollment(t *testing.T) {
	if _, err := register(false, nil); err == nil {
		t.Fatal("registered without consent")
	}
	pending := pendingDevice(t, "first")
	other := pendingDevice(t, "second")
	d, _ := decode(pending)
	d2, _ := decode(other)
	if d.PrivateKey == d2.PrivateKey {
		t.Fatal("shared keys")
	}
	if ready, err := Ready(pending); err != nil || ready {
		t.Fatal("invalid pending state")
	}
	var key []byte
	update := func(id, token string, pub []byte, name string) (*models.AccountData, error) {
		if id != "first" || token != "mock-token" || name == "" {
			t.Fatal("wrong identity")
		}
		if key == nil {
			key = pub
			return nil, errors.New("mock-token")
		}
		if !bytes.Equal(key, pub) {
			t.Fatal("device key changed")
		}
		account := &models.AccountData{ID: id}
		peer := models.Peer{PublicKey: string(pem.EncodeToMemory(&pem.Block{Type: "PUBLIC KEY", Bytes: pub}))}
		peer.Endpoint.V4 = "192.0.2.2:0"
		peer.Endpoint.V6 = "[2001:db8::1]:0"
		account.Config.Peers = []models.Peer{peer}
		account.Config.Interface.Addresses.V4 = "172.16.0.2"
		return account, nil
	}
	if _, err := enroll(pending, update); err == nil || bytes.Contains([]byte(err.Error()), []byte("mock-token")) {
		t.Fatal("upstream error leaked or ignored")
	}
	device, err := enroll(pending, update)
	if err != nil {
		t.Fatal(err)
	}
	enrolled, _ := decode(device)
	if enrolled.EndpointV4 != "192.0.2.2" || enrolled.EndpointV6 != "2001:db8::1" {
		t.Fatal("bad endpoints")
	}
	if _, err := bindLicense(device, "bad", nil); err == nil {
		t.Fatal("accepted malformed license")
	}
	const license = "AAAAAAAA-BBBBBBBB-CCCCCCCC"
	refresh, err := bindLicense(device, license, func(id, token, value string) error {
		if id != "first" || value != license || token != "mock-token" {
			t.Fatal("wrong license request")
		}
		return nil
	})
	if err != nil || bytes.Contains(refresh, []byte(license)) {
		t.Fatal("license binding failed or retained license")
	}
	if _, err := enroll(refresh, update); err != nil {
		t.Fatal(err)
	}
	if _, err := enroll(other, func(string, string, []byte, string) (*models.AccountData, error) {
		return &models.AccountData{ID: "second"}, nil
	}); err == nil {
		t.Fatal("accepted missing peer")
	}
}

func dial(ctx context.Context, private, peer string, endpoint net.Addr, h2 bool, uri string) (*Tunnel, error) {
	s := Settings{SNI: "localhost"}
	_ = s.Normalize()
	proto := "h3"
	if h2 {
		proto = "h2"
	}
	return s.connectOne(ctx, private, peer, netip.MustParseAddrPort(endpoint.String()), proto, uri, N.SystemDialer)
}

func TestLocalConnectIP(t *testing.T) {
	// Loopback avoids contacting WARP or using the build machine's HTTP proxy.
	server := httptest.NewUnstartedServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodConnect || r.ProtoMajor != 2 || r.Header.Get("cf-connect-proto") != "cf-connect-ip" {
			w.WriteHeader(http.StatusBadRequest)
			return
		}
		w.Header().Set("Capsule-Protocol", "?1")
		w.WriteHeader(http.StatusOK)
		w.(http.Flusher).Flush()
		payload := make([]byte, 4096)
		for {
			n, err := r.Body.Read(payload)
			if err != nil {
				return
			}
			_, _ = w.Write(payload[:n])
			w.(http.Flusher).Flush()
		}
	}))
	server.EnableHTTP2 = true
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	pub, _ := x509.MarshalPKIXPublicKey(&key.PublicKey)
	peer := string(pem.EncodeToMemory(&pem.Block{Type: "PUBLIC KEY", Bytes: pub}))
	device, _ := decode(pendingDevice(t, "test"))
	cfg, err := TLSConfig(device.PrivateKey, peer, "localhost")
	if err != nil {
		t.Fatal(err)
	}
	server.TLS = cfg
	server.TLS.NextProtos = []string{"h2"}
	server.TLS.VerifyPeerCertificate = nil
	server.StartTLS()
	defer server.Close()
	public, _ := x509.MarshalPKIXPublicKey(server.Certificate().PublicKey)
	pin := string(pem.EncodeToMemory(&pem.Block{Type: "PUBLIC KEY", Bytes: public}))
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	endpoint := server.Listener.Addr().(*net.TCPAddr)
	tunnel, err := dial(ctx, device.PrivateKey, pin, endpoint, true, server.URL)
	if err != nil {
		t.Fatal(err)
	}
	testDatagram(t, tunnel)
	tunnel.Close()
	tunnel.Close()
	if _, err := dial(ctx, device.PrivateKey, peer, endpoint, true, server.URL); err == nil {
		t.Fatal("accepted wrong pin")
	}
	udp, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	defer udp.Close()
	h3 := &http3.Server{
		TLSConfig:       cfg.Clone(),
		EnableDatagrams: true,
		Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			if r.Method != http.MethodConnect || r.ProtoMajor != 3 || r.Proto != "cf-connect-ip" {
				w.WriteHeader(http.StatusBadRequest)
				return
			}
			w.Header().Set("Capsule-Protocol", "?1")
			w.WriteHeader(http.StatusOK)
			w.(http.Flusher).Flush()
			stream := w.(http3.HTTPStreamer).HTTPStream()
			data, err := stream.ReceiveDatagram(r.Context())
			if err == nil {
				_ = stream.SendDatagram(data)
			}
			<-r.Context().Done()
		}),
	}
	h3.TLSConfig.NextProtos = []string{"h3"}
	defer h3.Close()
	go h3.Serve(udp)
	tunnel, err = dial(ctx, device.PrivateKey, pin, udp.LocalAddr(), false, "https://localhost")
	if err != nil {
		t.Fatal("HTTP/3:", err)
	}
	testDatagram(t, tunnel)
	cancel()
	tunnel.Close()
}

func testDatagram(t *testing.T, tunnel *Tunnel) {
	t.Helper()
	p := []byte{0x45, 0, 0, 28, 0, 0, 0, 0, 64, 17, 0xc, 0xbe,
		172, 16, 0, 2, 192, 0, 2, 1, 0, 80, 0, 53, 0, 8, 0, 0}
	if err := tunnel.Write(p); err != nil {
		t.Fatal(err)
	}
	reply, err := tunnel.Read()
	if err != nil || len(reply) != len(p) || !bytes.Equal(reply[12:], p[12:]) {
		t.Fatalf("%s datagram: length=%d error=%v", tunnel.HTTP, len(reply), err)
	}
}
