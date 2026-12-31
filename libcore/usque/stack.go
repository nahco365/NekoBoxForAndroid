package usque

import (
	"context"
	"encoding/binary"
	"errors"
	"net/netip"
	"sync"

	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/common/dialer"
	stack "github.com/sagernet/sing-box/transport/device"
	"github.com/sagernet/sing/common/buf"
	"github.com/sagernet/sing/common/logger"
	N "github.com/sagernet/sing/common/network"
)

// A single userspace IP stack owns the WARP addresses and allocates ports
// across all MASQUE connections. No extra Android VPN interface is created.
type Session struct {
	N.Dialer
	Done  <-chan struct{}
	Close func()
}

func (s Settings) Start(ctx context.Context, data []byte, via N.Dialer) (*Session, error) {
	if err := s.Normalize(); err != nil {
		return nil, err
	}
	device, err := decode(data)
	if err != nil {
		return nil, err
	}
	var addresses []netip.Prefix
	for _, ip := range []string{device.IPv4, device.IPv6} {
		if addr, err := netip.ParseAddr(ip); err == nil {
			addresses = append(addresses, netip.PrefixFrom(addr, addr.BitLen()))
		}
	}
	if len(addresses) == 0 {
		return nil, invalidDevice
	}
	life, cancel := context.WithCancel(ctx)
	type result struct {
		link *Tunnel
		err  error
	}
	results := make(chan result, s.Connections)
	for i := 0; i < s.Connections; i++ {
		go func() { t, err := s.Connect(life, data, via); results <- result{t, err} }()
	}
	var links []*Tunnel
	var failure error
	for i := 0; i < s.Connections; i++ {
		r := <-results
		if r.err != nil {
			failure = r.err
		} else {
			links = append(links, r.link)
		}
	}
	if life.Err() != nil || len(links) == 0 {
		cancel()
		if failure != nil {
			return nil, failure
		}
		return nil, life.Err()
	}
	session, err := startStack(life, cancel, addresses, s.MTU, links)
	if err != nil {
		cancel()
		return nil, errors.New("warp: network stack initialization failed")
	}
	return session, nil
}

func startStack(ctx context.Context, cancel context.CancelFunc, addresses []netip.Prefix, mtu uint32, links []*Tunnel) (*Session, error) {
	dev, err := stack.New(stack.Options{Context: ctx, Logger: logger.NOP(), MTU: mtu, Configuration: stack.Configuration{Address: addresses, MTU: mtu}})
	if err != nil {
		return nil, err
	}
	// Never block a network stack callback on network IO. Each link keeps packet order.
	queues := make([]chan *buf.Buffer, len(links))
	var writers sync.RWMutex
	stopped := false
	for i := range queues {
		queues[i] = make(chan *buf.Buffer, 128)
	}
	dev.SetPacketWriter(func(packets []*buf.Buffer) error {
		writers.RLock()
		defer writers.RUnlock()
		if stopped {
			buf.ReleaseMulti(packets)
			return context.Canceled
		}
		for _, p := range packets {
			q := queues[flowIndex(p.Bytes(), len(links))]
			select {
			case q <- p:
			default:
				p.Release()
			}
		}
		return nil
	})
	if err := dev.Start(); err != nil {
		dev.Close()
		return nil, err
	}
	for i, t := range links {
		go func(q chan *buf.Buffer) {
			for p := range q {
				if ctx.Err() == nil && t.Write(p.Bytes()) != nil {
					cancel()
				}
				p.Release()
			}
		}(queues[i])
		go func() {
			defer cancel()
			for ctx.Err() == nil {
				p, err := t.Read()
				if err != nil {
					return
				}
				if len(p) < 20 || len(p) > 65535 {
					continue
				}
				if err := dev.WriteInboundBuffers([]*buf.Buffer{buf.As(p)}); err != nil {
					return
				}
			}
		}()
	}
	context.AfterFunc(ctx, func() {
		writers.Lock()
		stopped = true
		for _, q := range queues {
			close(q)
		}
		writers.Unlock()
		for _, t := range links {
			t.Close()
		}
		dev.Close()
	})
	return &Session{Dialer: dialer.NewResolveDialer(ctx, dev, true, "", adapter.DNSQueryOptions{}, 0), Done: ctx.Done(), Close: cancel}, nil
}

// Keep TCP and UDP flows on the same transport even when packets interleave.
func flowIndex(packet []byte, count int) int {
	if count <= 1 || len(packet) < 20 {
		return 0
	}
	offset := int(packet[0]&15) * 4
	if packet[0]>>4 == 6 {
		offset = 40
	}
	if offset < 20 || offset+4 > len(packet) {
		return 0
	}
	ports := binary.BigEndian.Uint32(packet[offset:])
	return int((ports ^ (ports >> 16) ^ binary.BigEndian.Uint32(packet[offset-4:])) % uint32(count))
}
