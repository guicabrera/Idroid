package relay

import (
	"context"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

func newRelay(t *testing.T, cfg Config) (*Server, *httptest.Server) {
	t.Helper()
	cfg.AdminSecret = "secret"
	cfg.DataDir = t.TempDir()
	cfg.Retention = time.Hour
	devices, items, h, pairing, err := NewStores(cfg)
	if err != nil {
		t.Fatal(err)
	}
	s := NewServer(cfg, devices, items, h, pairing)
	ts := httptest.NewServer(s)
	t.Cleanup(ts.Close)
	return s, ts
}

func TestReplicaSyncsTokensForwardsItemsAndRefusesPairing(t *testing.T) {
	_, primary := newRelay(t, Config{Role: RolePrimary, Relays: []string{"http://a:8443", "http://b:8443"}})
	replicaSrv, replica := newRelay(t, Config{Role: RoleReplica, PrimaryURL: primary.URL})

	// Pair two devices on the primary.
	var start pairStartResponse
	if code := call(t, primary, "POST", "/pair/start", "", map[string]string{"name": "mac"}, &start); code != 200 && code != 201 {
		t.Fatalf("pair/start: %d", code)
	}
	var claim struct {
		Device Device `json:"device"`
	}
	if code := call(t, primary, "POST", "/pair/claim", "", map[string]string{"code": start.Pairing.Code, "name": "phone"}, &claim); code != 200 && code != 201 {
		t.Fatalf("pair/claim: %d", code)
	}
	mac, phone := start.Device, claim.Device

	// Before syncing, the replica doesn't know the token.
	if code := call(t, replica, "GET", "/devices", mac.Token, nil, nil); code != http.StatusUnauthorized {
		t.Fatalf("replica before sync: %d", code)
	}

	client := &http.Client{Timeout: 5 * time.Second}
	if err := replicaSrv.syncFromPrimary(context.Background(), client); err != nil {
		t.Fatal(err)
	}

	// Same tokens work on the replica, same group.
	var list devicesResponse
	if code := call(t, replica, "GET", "/devices", mac.Token, nil, &list); code != 200 {
		t.Fatalf("replica /devices: %d", code)
	}
	if len(list.Devices) != 1 || list.Devices[0].ID != phone.ID {
		t.Fatalf("replica group: %+v", list)
	}

	var relays relaysResponse
	if code := call(t, replica, "GET", "/relays", mac.Token, nil, &relays); code != 200 || len(relays.Relays) != 2 || relays.Role != RoleReplica {
		t.Fatalf("replica /relays: %d %+v", code, relays)
	}

	// Identity changes are refused on the replica.
	if code := call(t, replica, "POST", "/pair/start", "", map[string]string{"name": "x"}, nil); code != http.StatusServiceUnavailable {
		t.Fatalf("replica pair/start: %d", code)
	}
	if code := call(t, replica, "DELETE", "/devices/"+phone.ID, mac.Token, nil, nil); code != http.StatusServiceUnavailable {
		t.Fatalf("replica unpair: %d", code)
	}

	// An item sent while on the replica ends up in the primary's inbox.
	if code := upload(t, replica, mac.Token, phone.ID); code != http.StatusCreated {
		t.Fatalf("replica upload: %d", code)
	}
	replicaSrv.forwardItems(context.Background(), client)
	var inbox []ItemMeta
	if code := call(t, primary, "GET", "/inbox", phone.Token, nil, &inbox); code != 200 || len(inbox) != 1 || inbox[0].SenderID != mac.ID {
		t.Fatalf("primary inbox after forward: %d %+v", code, inbox)
	}
	if left := replicaSrv.items.All(); len(left) != 0 {
		t.Fatalf("replica kept %d item(s)", len(left))
	}

	// Unpair on the primary propagates.
	if code := call(t, primary, "DELETE", "/devices/"+phone.ID, mac.Token, nil, nil); code != http.StatusNoContent {
		t.Fatalf("primary unpair: %d", code)
	}
	if err := replicaSrv.syncFromPrimary(context.Background(), client); err != nil {
		t.Fatal(err)
	}
	if code := call(t, replica, "GET", "/devices", phone.Token, nil, nil); code != http.StatusUnauthorized {
		t.Fatalf("unpaired token still valid on replica: %d", code)
	}
}

func TestAdminReplicaNeedsSecret(t *testing.T) {
	_, primary := newRelay(t, Config{Role: RolePrimary})
	if code := call(t, primary, "GET", "/admin/replica", "", nil, nil); code != http.StatusForbidden {
		t.Fatalf("no secret: %d", code)
	}
}
