package libcore

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/x509"
	"encoding/base64"
	"encoding/pem"
	"testing"

	"libcore/usque"
)

func probeKeys(t *testing.T, curve elliptic.Curve) (string, string) {
	t.Helper()
	key, err := ecdsa.GenerateKey(curve, rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	private, err := x509.MarshalECPrivateKey(key)
	if err != nil {
		t.Fatal(err)
	}
	public, err := x509.MarshalPKIXPublicKey(&key.PublicKey)
	if err != nil {
		t.Fatal(err)
	}
	return base64.StdEncoding.EncodeToString(private), string(pem.EncodeToMemory(&pem.Block{Type: "PUBLIC KEY", Bytes: public}))
}

func TestUsqueTransport(t *testing.T) {
	const sni = "probe.invalid"
	for _, curve := range []elliptic.Curve{elliptic.P256(), elliptic.P384()} {
		t.Run(curve.Params().Name, func(t *testing.T) {
			private, public := probeKeys(t, curve)
			peerPrivate, peerPublic := probeKeys(t, curve)
			client, err := usque.TLSConfig(private, peerPublic, sni)
			if err != nil {
				t.Fatal(err)
			}
			peer, err := usque.TLSConfig(peerPrivate, public, sni)
			if err != nil {
				t.Fatal(err)
			}
			verify := client.VerifyPeerCertificate
			if verify == nil || client.ServerName != sni {
				t.Fatal("missing pin verification or wrong SNI")
			}
			if err := verify(peer.Certificates[0].Certificate, nil); err != nil {
				t.Fatal(err)
			}
			if verify(client.Certificates[0].Certificate, nil) == nil || verify(nil, nil) == nil {
				t.Fatal("accepted unpinned or missing certificate")
			}
			for _, args := range [][3]string{{"bad", public, sni}, {private, "bad", sni}, {private, public, ""}} {
				if _, err := usque.TLSConfig(args[0], args[1], args[2]); err == nil {
					t.Fatal("accepted invalid credentials or empty SNI")
				}
			}
		})
	}
}
