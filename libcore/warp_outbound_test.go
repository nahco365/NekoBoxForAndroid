package libcore

import (
	"context"
	"errors"
	"strings"
	"testing"
	"time"

	box "github.com/sagernet/sing-box"
	"github.com/sagernet/sing-box/adapter/certificate"
	"github.com/sagernet/sing-box/option"
	M "github.com/sagernet/sing/common/metadata"
)

type missingWarpRecord struct{ NB4AInterface }

func (missingWarpRecord) WarpRecord(id string) ([]byte, error) {
	return nil, errors.New("private device data")
}

// Exercise the same configuration and local account lookup as a profile test.
func TestWarpOutboundAccountFailure(t *testing.T) {
	old := intfNB4A
	intfNB4A = missingWarpRecord{}
	defer func() { intfNB4A = old }()
	ctx := box.Context(context.Background(), nekoboxAndroidInboundRegistry(), nekoboxAndroidOutboundRegistry(),
		nekoboxAndroidEndpointRegistry(), nekoboxAndroidDNSTransportRegistry(nil), nekoboxAndroidServiceRegistry(), certificate.NewRegistry())
	var options option.Options
	err := options.UnmarshalJSONContext(ctx, []byte(`{"outbounds":[{"type":"usque","tag":"proxy",
    "account":"0123456789abcdef0123456789abcdef","http_version":"auto","ip_version":"auto",
    "connections":1,"mtu":1280,"timeout":6,"port":443,"keep_alive":30,"congestion":"cubic",
    "sni":"consumer-masque.cloudflareclient.com","domain_strategy":""}],"route":{"final":"proxy"}}`))
	if err != nil {
		t.Fatal(err)
	}
	instance, err := box.New(box.Options{Options: options, Context: ctx})
	if err != nil {
		t.Fatal(err)
	}
	if err = instance.Start(); err != nil {
		t.Fatal(err)
	}
	defer instance.Close()
	ctx, cancel := context.WithTimeout(ctx, time.Second)
	defer cancel()
	for range 2 {
		_, err = instance.Outbound().Default().DialContext(ctx, "tcp", M.ParseSocksaddr("192.0.2.1:443"))
		if err == nil || !strings.Contains(err.Error(), "local credential unavailable") || strings.Contains(err.Error(), "private device data") {
			t.Fatalf("unexpected account error: %v", err)
		}
	}
}
