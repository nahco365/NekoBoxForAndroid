package libcore

import (
	"context"
	"errors"
	"net"
	"sync"

	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/adapter/outbound"
	"github.com/sagernet/sing-box/common/dialer"
	"github.com/sagernet/sing-box/log"
	"github.com/sagernet/sing-box/option"
	M "github.com/sagernet/sing/common/metadata"
	N "github.com/sagernet/sing/common/network"
	"libcore/usque"
)

type warpOptions struct {
	option.DialerOptions
	usque.Settings
	Account string `json:"account"`
}

func registerWarp(registry *outbound.Registry) {
	outbound.Register[warpOptions](registry, "usque", newWarp)
}

type warpOutbound struct {
	outbound.Adapter
	ctx        context.Context
	cancel     context.CancelFunc
	via        N.Dialer
	options    warpOptions
	mu         sync.Mutex
	connecting *warpAttempt
	session    *usque.Session
	reset      context.CancelFunc
}

type warpAttempt struct {
	done chan struct{}
	err  error
}

func newWarp(ctx context.Context, _ adapter.Router, _ log.ContextLogger, tag string, opts warpOptions) (adapter.Outbound, error) {
	if len(opts.Account) != 32 {
		return nil, errors.New("warp: missing local account")
	}
	if err := opts.Normalize(); err != nil {
		return nil, err
	}
	via, err := dialer.New(ctx, opts.DialerOptions, false)
	if err != nil {
		return nil, err
	}
	life, cancel := context.WithCancel(ctx)
	return &warpOutbound{Adapter: outbound.NewAdapterWithDialerOptions("usque", tag, []string{N.NetworkTCP, N.NetworkUDP}, opts.DialerOptions), ctx: life, cancel: cancel, via: via, options: opts}, nil
}

func (w *warpOutbound) connect(ctx context.Context) (N.Dialer, error) {
	w.mu.Lock()
	if w.ctx.Err() != nil {
		w.mu.Unlock()
		return nil, net.ErrClosed
	}
	if w.session != nil {
		select {
		case <-w.session.Done:
			w.session = nil
		default:
			d := w.session
			w.mu.Unlock()
			return d, nil
		}
	}
	if w.connecting == nil {
		life, reset := context.WithCancel(w.ctx)
		w.reset = reset
		attempt := &warpAttempt{done: make(chan struct{})}
		w.connecting = attempt
		go func() {
			session, err := w.start(life)
			w.mu.Lock()
			defer w.mu.Unlock()
			if err == nil {
				err = life.Err()
			}
			if err != nil {
				attempt.err = err
				reset()
			} else {
				w.session = session
			}
			close(attempt.done)
			w.connecting = nil
		}()
	}
	ready := w.connecting
	w.mu.Unlock()
	select {
	case <-ctx.Done():
		return nil, ctx.Err()
	case <-w.ctx.Done():
		return nil, net.ErrClosed
	case <-ready.done:
		if ready.err != nil {
			return nil, ready.err
		}
		w.mu.Lock()
		defer w.mu.Unlock()
		if w.session == nil {
			return nil, errors.New("warp: network changed")
		}
		return w.session, nil
	}
}

func (w *warpOutbound) start(ctx context.Context) (*usque.Session, error) {
	if intfNB4A == nil {
		return nil, errors.New("warp: platform unavailable")
	}
	data, err := intfNB4A.WarpRecord(w.options.Account)
	if err != nil {
		return nil, errors.New("warp: local credential unavailable")
	}
	defer clear(data)
	return w.options.Settings.Start(ctx, data, w.via)
}

func (w *warpOutbound) DialContext(ctx context.Context, network string, destination M.Socksaddr) (net.Conn, error) {
	d, err := w.connect(ctx)
	if err != nil {
		return nil, err
	}
	return d.DialContext(ctx, network, destination)
}
func (w *warpOutbound) ListenPacket(ctx context.Context, destination M.Socksaddr) (net.PacketConn, error) {
	d, err := w.connect(ctx)
	if err != nil {
		return nil, err
	}
	return d.ListenPacket(ctx, destination)
}
func (w *warpOutbound) InterfaceUpdated(context.Context) {
	w.mu.Lock()
	defer w.mu.Unlock()
	if w.reset != nil {
		w.reset()
	}
	w.session = nil
}
func (w *warpOutbound) Close() error { w.cancel(); return nil }
