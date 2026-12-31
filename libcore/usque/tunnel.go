package usque

import (
	"context"
	"crypto/tls"
	"errors"
	"io"
	"net"
	"net/http"
	"net/netip"
	"strings"
	"sync"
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
			if err != nil || !s.accept(ip) {
				continue
			}
			if ctx.Err() != nil {
				return nil, ctx.Err()
			}
			t, err := s.connectOne(ctx, d.PrivateKey, d.EndpointPubKey, netip.AddrPortFrom(ip, s.Port), h, connectURI, via)
			if err == nil {
				return t, nil
			}
		}
	}
	return nil, errors.New("warp: no reachable MASQUE endpoint")
}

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
	}
	if !timer.Stop() || ctx.Err() != nil || err != nil {
		cancel()
		if t != nil {
			t.Close()
		}
		return nil, errors.New("warp: CONNECT-IP handshake failed")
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
		return nil, err
	}
	stop := context.AfterFunc(ctx, func() { raw.Close() })
	defer stop()
	tr := &http.Transport{ForceAttemptHTTP2: true, DisableCompression: true, TLSClientConfig: cfg,
		DialContext: func(context.Context, string, string) (net.Conn, error) { return raw, nil }}
	headers := http.Header{"User-Agent": {""}, "Cf-Connect-Proto": {"cf-connect-ip"}, "Pq-Enabled": {"false"}}
	client := &http.Client{Transport: tr, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	c, rsp, err := connectip.DialH2(ctx, client, uritemplate.MustNew(uri), headers)
	if err != nil || c == nil || rsp == nil || rsp.StatusCode != 200 || rsp.ProtoMajor != 2 {
		raw.Close()
		if c != nil {
			c.Close()
		}
		return nil, errors.New("warp: HTTP/2 rejected")
	}
	c.SetAllowAnyRoute(true)
	return &Tunnel{Read: c.ReadPacketZeroCopy, Write: func(packet []byte) error { _, err := c.WritePacket(packet); return err },
		Close: func() { raw.Close(); c.Close(); tr.CloseIdleConnections() }}, nil
}

func (s Settings) openH3(ctx context.Context, cfg *tls.Config, endpoint M.Socksaddr, uri string, via N.Dialer) (*Tunnel, error) {
	pc, err := via.ListenPacket(ctx, endpoint)
	if err != nil {
		return nil, err
	}
	transport := &quic.Transport{Conn: pc, ConnectionIDLength: 20}
	shutdown := sync.OnceFunc(func() { pc.Close(); transport.Close() })
	stop := context.AfterFunc(ctx, shutdown)
	defer stop()
	conn, err := transport.Dial(ctx, endpoint.UDPAddr(), cfg, &quic.Config{EnableDatagrams: true, InitialPacketSize: 1400, KeepAlivePeriod: time.Duration(s.KeepAlive) * time.Second})
	if err != nil {
		shutdown()
		return nil, err
	}
	if s.Congestion == "bbr" {
		conn.SetCongestionControl(bbr.NewBbrSenderWithProfile(conn.InitialPacketSize(), bbr.ProfileStandard))
	} else {
		conn.SetCongestionControl(cubic.NewCubicSender(cubic.DefaultClock{TimeFunc: time.Now}, conn.InitialPacketSize(), s.Congestion == "reno"))
	}
	tr := &http3.Transport{EnableDatagrams: true, DisableCompression: true, AdditionalSettings: map[uint64]uint64{0x276: 1}}
	closeAll := sync.OnceFunc(func() { conn.CloseWithError(0, ""); shutdown(); tr.Close() })
	stream, err := tr.NewClientConn(conn).OpenRequestStream(ctx)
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
		return nil, errors.New("warp: HTTP/3 rejected")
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
