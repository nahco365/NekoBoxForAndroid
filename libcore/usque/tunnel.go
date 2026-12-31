package usque

import (
	"context"
	"crypto/tls"
	"crypto/x509"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/netip"
	"strings"
	"sync"
	"syscall"
	"time"

	connectip "github.com/Diniboy1123/connect-ip-go"
	"github.com/Diniboy1123/usque/config"
	"github.com/sagernet/quic-go"
	"github.com/sagernet/quic-go/http3"
	cubic "github.com/sagernet/sing-quic/congestion_meta1"
	bbr "github.com/sagernet/sing-quic/congestion_meta2"
	M "github.com/sagernet/sing/common/metadata"
	N "github.com/sagernet/sing/common/network"
	"github.com/yosida95/uritemplate/v3"
)

const connectURI = "https://cloudflareaccess.com"

type Settings struct {
	IPVersion   string `json:"ip_version,omitempty"`
	Endpoint    string `json:"endpoint,omitempty"`
	Port        uint16 `json:"port,omitempty"`
	HTTP        string `json:"http_version,omitempty"`
	Congestion  string `json:"congestion,omitempty"`
	Connections int    `json:"connections,omitempty"`
	SNI         string `json:"sni,omitempty"`
	MTU         uint32 `json:"mtu,omitempty"`
	KeepAlive   int    `json:"keep_alive,omitempty"`
	Timeout     int    `json:"timeout,omitempty"`
}

func (s *Settings) Normalize() error {
	if s.IPVersion == "" {
		s.IPVersion = "auto"
	}
	if s.HTTP == "" {
		s.HTTP = "auto"
	}
	if s.Congestion == "" {
		s.Congestion = "cubic"
	}
	if s.Connections == 0 {
		s.Connections = 1
	}
	if s.Port == 0 {
		s.Port = 443
	}
	if s.MTU == 0 {
		s.MTU = 1280
	}
	if s.Timeout == 0 {
		s.Timeout = 6
	}
	if s.KeepAlive == 0 {
		s.KeepAlive = 30
	}
	if s.SNI == "" {
		s.SNI = serverName
	}
	if (s.IPVersion != "auto" && s.IPVersion != "4" && s.IPVersion != "6") ||
		(s.HTTP != "auto" && s.HTTP != "h2" && s.HTTP != "h3") ||
		(s.Congestion != "cubic" && s.Congestion != "reno" && s.Congestion != "bbr") ||
		s.Connections < 1 || s.Connections > 8 || s.MTU < 1280 || s.MTU > 1350 ||
		s.KeepAlive < 5 || s.KeepAlive > 120 || s.Timeout < 2 || s.Timeout > 30 ||
		len(s.SNI) > 253 || strings.ContainsAny(s.SNI, " /:\r\n\t") {
		return errors.New("warp: invalid network settings")
	}
	if s.Endpoint != "" {
		ip, err := netip.ParseAddr(s.Endpoint)
		if err != nil || !ip.IsGlobalUnicast() || ip.IsPrivate() || ip.Is4In6() || ip.Zone() != "" || !s.accept(ip) {
			return errors.New("warp: invalid endpoint")
		}
	}
	return nil
}

func (s Settings) accept(ip netip.Addr) bool {
	return s.IPVersion == "auto" || (s.IPVersion == "4") == ip.Is4()
}

type Tunnel struct {
	Read  func() ([]byte, error)
	Write func([]byte) error
	Close func()
	HTTP  string
}

func Open(ctx context.Context, data []byte, h2 bool) (*Tunnel, error) {
	s := Settings{HTTP: "h3"}
	if h2 {
		s.HTTP = "h2"
	}
	return s.Connect(ctx, data, N.SystemDialer)
}

func (s Settings) Connect(ctx context.Context, data []byte, via N.Dialer) (*Tunnel, error) {
	if err := s.Normalize(); err != nil {
		return nil, err
	}
	if ready, err := Ready(data); err != nil || !ready {
		return nil, invalidDevice
	}
	d, _ := decode(data)
	var targets []target
	// Start the other transport before waiting for an unreachable address family.
	for _, v6 := range []bool{false, true} {
		for _, h := range []string{"h3", "h2"} {
			if s.HTTP != "auto" && h != s.HTTP {
				continue
			}
			addresses := []string{d.EndpointV4, d.EndpointV6}
			if h == "h2" {
				v4 := d.EndpointH2V4
				if v4 == "" {
					v4 = config.DefaultEndpointH2V4
				}
				addresses = []string{v4, d.EndpointH2V6}
			}
			if s.Endpoint != "" {
				addresses = []string{s.Endpoint}
			}
			for _, a := range addresses {
				ip, err := netip.ParseAddr(a)
				if err != nil || !s.accept(ip) || ip.Is6() != v6 {
					continue
				}
				targets = append(targets, target{netip.AddrPortFrom(ip, s.Port), h})
			}
		}
	}
	if len(targets) == 0 {
		return nil, errors.New("warp: no matching endpoint")
	}
	return raceTargets(ctx, targets, func(attempt context.Context, t target) (*Tunnel, error) {
		return s.connectOne(attempt, d.PrivateKey, d.EndpointPubKey, t.addr, t.http, connectURI, via)
	})
}

type target struct {
	addr netip.AddrPort
	http string
}

type handshakeError struct {
	stage string
	cause error
}

func (e *handshakeError) Error() string { return e.stage + " " + failureReason(e.cause) }
func (e *handshakeError) Unwrap() error { return e.cause }

// Give the preferred transport a head start. Only a successful CONNECT wins.
// Each attempt has its own lifetime so losing sockets close without killing the winner.
func raceTargets(ctx context.Context, targets []target, dial func(context.Context, target) (*Tunnel, error)) (*Tunnel, error) {
	type result struct {
		idx    int
		tunnel *Tunnel
		err    error
	}
	results := make(chan result)
	finished := make(chan struct{})
	defer close(finished)
	cancels := make([]context.CancelFunc, len(targets))
	winner := -1
	defer func() {
		for i, cancel := range cancels {
			if i != winner && cancel != nil {
				cancel()
			}
		}
	}()
	var next, pending int
	start := func() {
		i := next
		next++
		pending++
		attempt, cancel := context.WithCancel(ctx)
		cancels[i] = cancel
		go func() {
			link, err := dial(attempt, targets[i])
			select {
			case results <- result{i, link, err}:
			case <-finished:
				if link != nil {
					link.Close()
				}
			}
		}()
	}
	const delay = 300 * time.Millisecond
	timer := time.NewTimer(delay)
	defer timer.Stop()
	start()
	failures := make([]string, len(targets))
	for pending > 0 {
		select {
		case <-ctx.Done():
			return nil, ctx.Err()
		case <-timer.C:
			if next < len(targets) {
				start()
				timer.Reset(delay)
			}
		case res := <-results:
			pending--
			if res.err == nil {
				winner = res.idx
				closeLink := res.tunnel.Close
				res.tunnel.Close = sync.OnceFunc(func() { cancels[res.idx](); closeLink() })
				return res.tunnel, nil
			}
			cancels[res.idx]()
			t := targets[res.idx]
			family := "4"
			if t.addr.Addr().Is6() {
				family = "6"
			}
			failures[res.idx] = t.http + "/v" + family + " " + failureReason(res.err)
			if next < len(targets) && pending == 0 {
				start()
				timer.Reset(delay)
			}
		}
	}
	return nil, errors.New("warp: " + strings.Join(failures, ", "))
}

// Never propagate account data, URLs or arbitrary transport errors to Android.
func failureReason(err error) string {
	var stage *handshakeError
	var cert x509.CertificateInvalidError
	var timeout net.Error
	var status rejectedStatus
	switch {
	case errors.As(err, &stage):
		return stage.Error()
	case errors.As(err, &cert):
		return "pin mismatch"
	case errors.As(err, &status):
		return status.Error()
	case errors.Is(err, context.DeadlineExceeded) || errors.As(err, &timeout) && timeout.Timeout():
		return "timeout"
	case errors.Is(err, context.Canceled):
		return "canceled"
	case strings.Contains(err.Error(), "tls: access denied"), strings.Contains(err.Error(), "bad certificate"):
		return "client certificate rejected"
	case errors.Is(err, syscall.ECONNRESET):
		return "reset"
	case errors.Is(err, syscall.ECONNREFUSED):
		return "refused"
	case errors.Is(err, io.EOF), errors.Is(err, io.ErrUnexpectedEOF):
		return "closed"
	case strings.Contains(err.Error(), "network is unreachable"):
		return "network unreachable"
	case errors.Is(err, errDatagrams):
		return "datagrams unavailable"
	default:
		return "connection failed"
	}
}

type rejectedStatus int

func (status rejectedStatus) Error() string { return fmt.Sprintf("HTTP %d", status) }

var errDatagrams = errors.New("warp: HTTP/3 datagrams unavailable")

func (s Settings) connectOne(parent context.Context, private, peer string, addr netip.AddrPort, h, uri string, via N.Dialer) (*Tunnel, error) {
	cfg, err := TLSConfig(private, peer, s.SNI)
	if err != nil {
		return nil, err
	}
	ctx, cancel := context.WithCancel(parent)
	timer := time.AfterFunc(time.Duration(s.Timeout)*time.Second, cancel)
	endpoint := M.Socksaddr{Addr: addr.Addr(), Port: addr.Port()}
	var t *Tunnel
	if h == "h2" {
		t, err = openH2(ctx, cfg, endpoint, uri, via)
	} else {
		t, err = s.openH3(ctx, cfg, endpoint, uri, via)
		// The WARP edge can reject the first response with a QUIC protocol
		// violation. Retry once within the same handshake deadline as USQUE does.
		if errors.Is(err, errRetryH3) && ctx.Err() == nil {
			t, err = s.openH3(ctx, cfg, endpoint, uri, via)
		}
	}
	expired := !timer.Stop()
	if expired || ctx.Err() != nil || err != nil {
		cancel()
		if t != nil {
			t.Close()
		}
		if expired {
			var stage *handshakeError
			if errors.As(err, &stage) {
				return nil, &handshakeError{stage.stage, context.DeadlineExceeded}
			}
			return nil, context.DeadlineExceeded
		}
		if err != nil {
			return nil, err
		}
		return nil, ctx.Err()
	}
	release := t.Close
	t.Close = sync.OnceFunc(func() { cancel(); release() })
	t.HTTP = h
	context.AfterFunc(ctx, t.Close)
	return t, nil
}

func openH2(ctx context.Context, cfg *tls.Config, endpoint M.Socksaddr, uri string, via N.Dialer) (*Tunnel, error) {
	cfg.NextProtos = []string{"h2"}
	raw, err := via.DialContext(ctx, N.NetworkTCP, endpoint)
	if err != nil {
		return nil, &handshakeError{"TCP", err}
	}
	stop := context.AfterFunc(ctx, func() { raw.Close() })
	defer stop()
	// Negotiate h2 directly on the protected socket. Never send CONNECT over
	// HTTP/1.1 when the endpoint did not advertise the required protocol.
	secure := tls.Client(raw, cfg)
	if err := secure.HandshakeContext(ctx); err != nil {
		raw.Close()
		return nil, &handshakeError{"TLS", err}
	}
	if secure.ConnectionState().NegotiatedProtocol != "h2" {
		raw.Close()
		return nil, &handshakeError{"TLS", errors.New("missing h2")}
	}
	protocols := new(http.Protocols)
	protocols.SetHTTP2(true)
	tr := &http.Transport{Protocols: protocols, DisableCompression: true,
		DialTLSContext: func(context.Context, string, string) (net.Conn, error) { return secure, nil }}
	headers := http.Header{"User-Agent": {""}, "Cf-Connect-Proto": {"cf-connect-ip"}, "Pq-Enabled": {"false"}}
	client := &http.Client{Transport: tr, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	c, rsp, err := connectip.DialH2(ctx, client, uritemplate.MustNew(uri), headers)
	if err != nil || c == nil || rsp == nil || rsp.StatusCode != 200 || rsp.ProtoMajor != 2 {
		raw.Close()
		if c != nil {
			c.Close()
		}
		if rsp != nil && rsp.StatusCode != 200 {
			return nil, rejectedStatus(rsp.StatusCode)
		}
		if err != nil {
			return nil, &handshakeError{"CONNECT", err}
		}
		return nil, &handshakeError{"CONNECT", errors.New("warp: HTTP/2 rejected")}
	}
	c.SetAllowAnyRoute(true)
	return &Tunnel{Read: c.ReadPacketZeroCopy, Write: func(packet []byte) error { _, err := c.WritePacket(packet); return err },
		Close: func() { raw.Close(); c.Close(); tr.CloseIdleConnections() }}, nil
}

var errRetryH3 = errors.New("warp: HTTP/3 protocol violation")

func (s Settings) openH3(ctx context.Context, cfg *tls.Config, endpoint M.Socksaddr, uri string, via N.Dialer) (*Tunnel, error) {
	pc, err := via.ListenPacket(ctx, endpoint)
	if err != nil {
		return nil, &handshakeError{"UDP", err}
	}
	transport := &quic.Transport{Conn: pc, ConnectionIDLength: 20}
	shutdown := sync.OnceFunc(func() { pc.Close(); transport.Close() })
	stop := context.AfterFunc(ctx, shutdown)
	defer stop()
	conn, err := transport.Dial(ctx, endpoint.UDPAddr(), cfg, &quic.Config{EnableDatagrams: true, InitialPacketSize: max(1350, uint16(s.MTU)+50), KeepAlivePeriod: time.Duration(s.KeepAlive) * time.Second})
	if err != nil {
		shutdown()
		return nil, &handshakeError{"QUIC", err}
	}
	if s.Congestion == "bbr" {
		conn.SetCongestionControl(bbr.NewBbrSenderWithProfile(conn.InitialPacketSize(), bbr.ProfileStandard))
	} else {
		conn.SetCongestionControl(cubic.NewCubicSender(cubic.DefaultClock{TimeFunc: time.Now}, conn.InitialPacketSize(), s.Congestion == "reno"))
	}
	tr := &http3.Transport{EnableDatagrams: true, DisableCompression: true, AdditionalSettings: map[uint64]uint64{0x276: 1}}
	closeAll := sync.OnceFunc(func() { conn.CloseWithError(0, ""); shutdown(); tr.Close() })
	client := tr.NewClientConn(conn)
	select {
	case <-ctx.Done():
		closeAll()
		return nil, &handshakeError{"SETTINGS", ctx.Err()}
	case <-client.Context().Done():
		closeAll()
		return nil, &handshakeError{"SETTINGS", net.ErrClosed}
	case <-client.ReceivedSettings():
		if !client.Settings().EnableDatagrams {
			closeAll()
			return nil, errDatagrams
		}
	}
	stream, err := client.OpenRequestStream(ctx)
	if err != nil {
		closeAll()
		return nil, err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodConnect, uri, nil)
	if err != nil {
		closeAll()
		return nil, err
	}
	req.Proto = "cf-connect-ip"
	req.Header.Set("Capsule-Protocol", "?1")
	req.Header.Set("User-Agent", "")
	if err = stream.SendRequestHeader(req); err != nil {
		closeAll()
		return nil, err
	}
	rsp, err := stream.ReadResponse()
	if err != nil || rsp.StatusCode != 200 {
		closeAll()
		if err != nil {
			if strings.Contains(err.Error(), "PROTOCOL_VIOLATION") {
				return nil, errRetryH3
			}
			return nil, &handshakeError{"CONNECT", err}
		}
		return nil, rejectedStatus(rsp.StatusCode)
	}
	// WARP uses context ID zero for IP datagrams. Drain the control stream
	// so FIN and connection errors retire the session even while idle.
	go func() { io.Copy(io.Discard, rsp.Body); rsp.Body.Close(); closeAll() }()
	return &Tunnel{Close: closeAll, Read: func() ([]byte, error) {
		for {
			datagram, err := stream.ReceiveDatagram(ctx)
			if err != nil {
				return nil, err
			}
			if len(datagram) > 1 && datagram[0] == 0 {
				return datagram[1:], nil
			}
		}
	}, Write: func(p []byte) error {
		packet := make([]byte, len(p)+1)
		copy(packet[1:], p)
		return stream.SendDatagram(packet)
	}}, nil
}
