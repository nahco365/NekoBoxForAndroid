package libcore

import (
	"context"
	"encoding/json"
	"time"

	N "github.com/sagernet/sing/common/network"
	"libcore/usque"
)

// Opaque records contain device credentials. Only pass them to encrypted storage.
func RegisterUsque(consent bool) ([]byte, error) { return usque.Register(consent) }

func EnrollUsque(record []byte) ([]byte, error) { return usque.Enroll(record) }

func UsqueReady(record []byte) (bool, error) { return usque.Ready(record) }

func BindUsqueLicense(record []byte, license string) ([]byte, error) {
	return usque.BindLicense(record, license)
}

func TestUsqueTunnel(record []byte, http2 bool) error {
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	tunnel, err := usque.Open(ctx, record, http2)
	if err != nil {
		return err
	}
	tunnel.Close()
	return nil
}

func ProbeWarp(record []byte, settings string) (string, error) {
	var s usque.Settings
	if err := json.Unmarshal([]byte(settings), &s); err != nil {
		return "", err
	}
	ctx, cancel := context.WithTimeout(context.Background(), 35*time.Second)
	defer cancel()
	t, err := s.Connect(ctx, record, N.SystemDialer)
	if err != nil {
		return "", err
	}
	defer t.Close()
	return t.HTTP, nil
}
