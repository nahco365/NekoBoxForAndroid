// Package usque adapts the upstream library without the CLI or global AppConfig.
package usque

import (
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"errors"
	"math/big"
	"time"

	"github.com/Diniboy1123/usque/api"
	"github.com/Diniboy1123/usque/config"
)

// TLSConfig prepares one device's MASQUE client with mandatory peer pinning.
func TLSConfig(privateKey, endpointKey, serverName string) (*tls.Config, error) {
	device := config.Config{PrivateKey: privateKey, EndpointPubKey: endpointKey}
	key, err := device.GetEcPrivateKey()
	if err != nil {
		return nil, errors.New("usque: invalid device private key")
	}
	peer, err := device.GetEcEndpointPublicKey()
	if err != nil {
		return nil, errors.New("usque: invalid endpoint key")
	}
	if serverName == "" {
		return nil, errors.New("usque: missing server name")
	}
	// Match Usque's one-day client certificate without writing credentials to disk.
	now := time.Now()
	template := &x509.Certificate{
		SerialNumber: big.NewInt(1),
		NotBefore:    now,
		NotAfter:     now.Add(24 * time.Hour),
	}
	certDER, err := x509.CreateCertificate(rand.Reader, template, template, &key.PublicKey, key)
	if err != nil {
		return nil, err
	}
	return api.PrepareTlsConfig(key, peer, [][]byte{certDER}, serverName, false)
}
