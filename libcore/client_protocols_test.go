package libcore

import (
	"context"
	"testing"

	box "github.com/sagernet/sing-box"
	"github.com/sagernet/sing-box/adapter/certificate"
	"github.com/sagernet/sing-box/option"
)

func TestClientProtocolOptions(t *testing.T) {
	out := nekoboxAndroidOutboundRegistry()
	endpoints := nekoboxAndroidEndpointRegistry()
	ctx := box.Context(context.Background(), nekoboxAndroidInboundRegistry(), out, endpoints,
		nekoboxAndroidDNSTransportRegistry(nil), nekoboxAndroidServiceRegistry(), certificate.NewRegistry())
	for _, tc := range []struct {
		name, group, config string
	}{
		{"masque", "endpoints", `{"type":"masque-client","server":"vpn.example.org","server_port":443,"version":3,"tls":{"enabled":true},"address":["192.0.2.2/32"],"mtu":1280}`},
		{"warp", "outbounds", `{"type":"usque","account":"0123456789abcdef0123456789abcdef","http_version":"auto","connections":2,"port":443,"sni":"example.org","ip_version":"4","congestion":"cubic","mtu":1280,"timeout":6,"keep_alive":30}`},
		{"snell4", "outbounds", `{"type":"snell","server":"example.org","server_port":443,"version":4,"psk":"demo","obfs_mode":"tls"}`},
		{"snell6", "outbounds", `{"type":"snell","server":"example.org","server_port":443,"version":6,"psk":"demo","mode":"default"}`},
		{"openconnect", "endpoints", `{"type":"openconnect","server":"https://example.org","flavor":"anyconnect","no_udp":true}`},
		{"openvpn", "endpoints", `{"type":"openvpn-client","servers":[{"server":"example.org","server_port":443,"network":"tcp"}],"tls":{"remote_certificate_tls":"server","certificate":"demo"}}`},
	} {
		t.Run(tc.name, func(t *testing.T) {
			var config option.Options
			if err := config.UnmarshalJSONContext(ctx, []byte(`{"`+tc.group+`":[`+tc.config+`]}`)); err != nil {
				t.Fatal(err)
			}
		})
	}
}
