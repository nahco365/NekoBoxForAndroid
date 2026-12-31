package usque

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"errors"
	"net/netip"
	"regexp"
	"strings"

	"github.com/Diniboy1123/usque/api"
	"github.com/Diniboy1123/usque/config"
	"github.com/Diniboy1123/usque/models"
)

const serverName = "consumer-masque.cloudflareclient.com"

var invalidDevice = errors.New("usque: invalid device data")

var licensePattern = regexp.MustCompile("^[a-zA-Z0-9]{8}-[a-zA-Z0-9]{8}-[a-zA-Z0-9]{8}$")

// BindLicense returns a pending record after changing accounts. The caller
// must persist it and re-enroll the same device key to refresh the peer pin.
func BindLicense(data []byte, license string) ([]byte, error) {
	return bindLicense(data, license, api.UpdateLicenceKey)
}

func bindLicense(data []byte, license string, bind func(string, string, string) error) ([]byte, error) {
	if !licensePattern.MatchString(license) {
		return nil, errors.New("usque: invalid license format")
	}
	if ready, err := Ready(data); !ready || err != nil {
		return nil, invalidDevice
	}
	d, err := decode(data)
	if err != nil {
		return nil, err
	}
	if err := bind(d.ID, d.AccessToken, license); err != nil {
		return nil, errors.New("usque: license binding failed")
	}
	return json.Marshal(config.Config{ID: d.ID, AccessToken: d.AccessToken, PrivateKey: d.PrivateKey})
}

// Register returns a pending identity. Persist it before calling Enroll so
// a failed PATCH can be retried without creating another device.
func Register(consent bool) ([]byte, error) {
	return register(consent, api.Register)
}

func register(consent bool, create func(string, string, string, bool) (*models.AccountData, error)) ([]byte, error) {
	if !consent {
		return nil, errors.New("usque: consent required")
	}
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		return nil, err
	}
	der, err := x509.MarshalECPrivateKey(key)
	if err != nil {
		return nil, err
	}
	account, err := create("Android", "en_US", "", consent)
	if err != nil || account == nil || account.ID == "" || strings.ContainsAny(account.ID, "/?#") || account.Token == "" {
		return nil, errors.New("usque: registration failed")
	}
	return json.Marshal(config.Config{
		ID: account.ID, AccessToken: account.Token, PrivateKey: base64.StdEncoding.EncodeToString(der),
	})
}

func decode(data []byte) (*config.Config, error) {
	var d config.Config
	if json.Unmarshal(data, &d) != nil || d.ID == "" || d.AccessToken == "" || strings.ContainsAny(d.ID, "/?#") {
		return nil, invalidDevice
	}
	if _, err := d.GetEcPrivateKey(); err != nil {
		return nil, invalidDevice
	}
	return &d, nil
}

func address(value string, v6 bool) string {
	ip, err := netip.ParseAddr(value)
	if err != nil {
		ap, err := netip.ParseAddrPort(value)
		if err != nil {
			return ""
		}
		ip = ap.Addr()
	}
	if ip.Is6() != v6 || ip.Zone() != "" || !ip.IsGlobalUnicast() {
		return ""
	}
	return ip.String()
}

func Ready(data []byte) (bool, error) {
	d, err := decode(data)
	if err != nil {
		return false, err
	}
	if d.EndpointPubKey == "" {
		return false, nil
	}
	if _, err := d.GetEcEndpointPublicKey(); err != nil ||
		(address(d.EndpointV4, false) == "" && address(d.EndpointV6, true) == "") ||
		(address(d.IPv4, false) == "" && address(d.IPv6, true) == "") {
		return false, invalidDevice
	}
	return true, nil
}

func Enroll(data []byte) ([]byte, error) {
	return enroll(data, api.EnrollKey)
}

func enroll(data []byte, update func(string, string, []byte, string) (*models.AccountData, error)) ([]byte, error) {
	d, err := decode(data)
	if err != nil || d.EndpointPubKey != "" {
		return nil, invalidDevice
	}
	key, err := d.GetEcPrivateKey()
	if err != nil {
		return nil, invalidDevice
	}
	pub, err := x509.MarshalPKIXPublicKey(&key.PublicKey)
	if err != nil {
		return nil, err
	}
	account, err := update(d.ID, d.AccessToken, pub, "NekoBox")
	if err != nil || account == nil || account.ID != d.ID || len(account.Config.Peers) == 0 {
		return nil, errors.New("usque: enrollment failed")
	}
	peer := account.Config.Peers[0]
	d.EndpointPubKey = peer.PublicKey
	d.EndpointV4 = address(peer.Endpoint.V4, false)
	d.EndpointV6 = address(peer.Endpoint.V6, true)
	d.EndpointH2V4 = config.DefaultEndpointH2V4
	d.IPv4 = address(account.Config.Interface.Addresses.V4, false)
	d.IPv6 = address(account.Config.Interface.Addresses.V6, true)
	encoded, err := json.Marshal(d)
	if err != nil {
		return nil, err
	}
	if ready, err := Ready(encoded); err != nil || !ready {
		return nil, invalidDevice
	}
	return encoded, nil
}
