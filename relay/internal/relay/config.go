package relay

import (
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

// Config holds runtime settings for the relay, sourced from environment
// variables so the launchd plist can stay a plain, static file.
type Config struct {
	// ListenAddr is the address the HTTP server binds to, e.g. ":8443".
	// Bind to the tailnet interface in production (see README).
	ListenAddr string

	// DataDir is where device records and item blobs are persisted.
	DataDir string

	// AdminSecret authorizes device-provisioning calls (POST /admin/devices).
	// Required: the relay refuses to start without one.
	AdminSecret string

	// Retention is how long an undelivered item is kept before the cleanup
	// sweep deletes it.
	Retention time.Duration

	// Role is "primary" (default) or "replica" (ADR-0012). A replica copies
	// device identities from PrimaryURL and refuses pairing changes.
	Role       string
	PrimaryURL string

	// Relays is the ordered relay list handed to clients (GET /relays):
	// they use the first one that answers /healthz. Empty means just this one.
	Relays []string
}

func (c Config) IsReplica() bool { return c.Role == RoleReplica }

const (
	RolePrimary = "primary"
	RoleReplica = "replica"
)

func LoadConfig() (Config, error) {
	cfg := Config{
		ListenAddr:  getEnv("IDROID_LISTEN_ADDR", ":8443"),
		DataDir:     getEnv("IDROID_DATA_DIR", defaultDataDir()),
		AdminSecret: os.Getenv("IDROID_ADMIN_SECRET"),
	}

	retentionDays := getEnv("IDROID_RETENTION_DAYS", "7")
	days, err := strconv.Atoi(retentionDays)
	if err != nil {
		return Config{}, err
	}
	cfg.Retention = time.Duration(days) * 24 * time.Hour

	if cfg.AdminSecret == "" {
		return Config{}, errMissingAdminSecret
	}

	cfg.Role = getEnv("IDROID_ROLE", RolePrimary)
	cfg.PrimaryURL = strings.TrimRight(os.Getenv("IDROID_PRIMARY_URL"), "/")
	for _, r := range strings.Split(os.Getenv("IDROID_RELAYS"), ",") {
		if r = strings.TrimRight(strings.TrimSpace(r), "/"); r != "" {
			cfg.Relays = append(cfg.Relays, r)
		}
	}
	switch cfg.Role {
	case RolePrimary:
	case RoleReplica:
		if cfg.PrimaryURL == "" {
			return Config{}, errMissingPrimaryURL
		}
	default:
		return Config{}, errInvalidRole
	}

	return cfg, nil
}

func getEnv(key, fallback string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return fallback
}

// defaultDataDir avoids requiring root: the relay is meant to run as a
// per-user launchd agent (see launchd/com.idroid.relay.plist), not a
// system daemon, so its default storage lives under the user's own
// Application Support directory.
func defaultDataDir() string {
	if home, err := os.UserHomeDir(); err == nil {
		return filepath.Join(home, "Library", "Application Support", "idroid-relay")
	}
	return "idroid-relay-data"
}
