package relay

// Relay redundancy (ADR-0012): one primary owns device identities; replicas
// copy them so that, when the primary is down, every client moves to the
// first replica that answers and keeps working with the same tokens. Live
// state (websockets, fs proxy, input pipes) needs both ends on the same
// relay, which holds because all clients walk the same ordered list.
//
// Items sent while on a replica are forwarded to the primary once it is back
// (POST /admin/items), so clients never have to read two inboxes.

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log"
	"mime/multipart"
	"net/http"
	"sync"
	"time"
)

const replicaSyncInterval = 30 * time.Second

// replicaStatus is what a replica reports on /healthz.
type replicaStatus struct {
	mu        sync.Mutex
	lastSync  time.Time
	primaryUp bool
	lastError string
	relays    []string
}

func (rs *replicaStatus) set(ok bool, err error) {
	rs.mu.Lock()
	defer rs.mu.Unlock()
	rs.primaryUp = ok
	if ok {
		rs.lastSync = time.Now().UTC()
		rs.lastError = ""
	} else if err != nil {
		rs.lastError = err.Error()
	}
}

type healthResponse struct {
	Status    string     `json:"status"`
	Role      string     `json:"role"`
	PrimaryUp *bool      `json:"primary_up,omitempty"`
	LastSync  *time.Time `json:"last_sync,omitempty"`
	SyncError string     `json:"sync_error,omitempty"`
}

func (s *Server) handleHealth(w http.ResponseWriter, r *http.Request) {
	resp := healthResponse{Status: "ok", Role: s.role()}
	if s.cfg.IsReplica() {
		s.replica.mu.Lock()
		up := s.replica.primaryUp
		resp.PrimaryUp = &up
		if !s.replica.lastSync.IsZero() {
			t := s.replica.lastSync
			resp.LastSync = &t
		}
		resp.SyncError = s.replica.lastError
		s.replica.mu.Unlock()
	}
	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) role() string {
	if s.cfg.IsReplica() {
		return RoleReplica
	}
	return RolePrimary
}

// primaryOnly wraps identity-changing endpoints: a replica would lose the
// change at the next sync, so it refuses with a message the apps can show.
func (s *Server) primaryOnly(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if s.cfg.IsReplica() {
			http.Error(w, "relay reserva: parear ou desparear só com o relay principal no ar", http.StatusServiceUnavailable)
			return
		}
		next(w, r)
	}
}

func (s *Server) checkAdmin(w http.ResponseWriter, r *http.Request) bool {
	if r.Header.Get("X-Admin-Secret") != s.cfg.AdminSecret {
		http.Error(w, "forbidden", http.StatusForbidden)
		return false
	}
	return true
}

// --- GET /relays --------------------------------------------------------------

type relaysResponse struct {
	Relays []string `json:"relays"`
	Role   string   `json:"role"`
}

// handleRelays gives clients the ordered failover list. Empty list = only
// the relay they already know.
func (s *Server) handleRelays(w http.ResponseWriter, r *http.Request) {
	relays := s.cfg.Relays
	if s.cfg.IsReplica() {
		// The list lives on the primary; serve the last synced copy.
		s.replica.mu.Lock()
		if len(s.replica.relays) > 0 {
			relays = s.replica.relays
		}
		s.replica.mu.Unlock()
	}
	if relays == nil {
		relays = []string{}
	}
	writeJSON(w, http.StatusOK, relaysResponse{Relays: relays, Role: s.role()})
}

// --- GET /admin/replica (primary) ----------------------------------------------

type replicaSnapshot struct {
	Devices []Device `json:"devices"`
	Relays  []string `json:"relays"`
}

func (s *Server) handleAdminReplica(w http.ResponseWriter, r *http.Request) {
	if !s.checkAdmin(w, r) {
		return
	}
	if s.cfg.IsReplica() {
		http.Error(w, "this relay is a replica", http.StatusConflict)
		return
	}
	writeJSON(w, http.StatusOK, replicaSnapshot{Devices: s.devices.Snapshot(), Relays: s.cfg.Relays})
}

// --- POST /admin/items (primary) ------------------------------------------------

// handleAdminItems stores an item on behalf of sender_id: how a replica hands
// over what it queued while the primary was down. Same form as /upload plus
// a "sender" field.
func (s *Server) handleAdminItems(w http.ResponseWriter, r *http.Request) {
	if !s.checkAdmin(w, r) {
		return
	}
	r.Body = http.MaxBytesReader(w, r.Body, maxUploadBytes)
	if err := r.ParseMultipartForm(32 << 20); err != nil {
		http.Error(w, "invalid multipart form: "+err.Error(), http.StatusBadRequest)
		return
	}
	sender, recipient := r.FormValue("sender"), r.FormValue("recipient")
	if !s.devices.SameGroup(sender, recipient) {
		// Unpaired meanwhile: nothing to deliver to. 410 so the replica drops it.
		http.Error(w, "sender/recipient not in the same group", http.StatusGone)
		return
	}
	kind := ItemKind(r.FormValue("kind"))
	switch kind {
	case ItemKindFile, ItemKindText, ItemKindClipboard:
	default:
		http.Error(w, "bad kind", http.StatusBadRequest)
		return
	}
	file, _, err := r.FormFile("payload")
	if err != nil {
		http.Error(w, "missing \"payload\" file part", http.StatusBadRequest)
		return
	}
	defer file.Close()
	contentType := r.FormValue("content_type")
	if contentType == "" {
		contentType = "application/octet-stream"
	}
	meta, err := s.items.Save(sender, recipient, kind, r.FormValue("filename"), contentType, s.cfg.Retention, file)
	if err != nil {
		log.Printf("save forwarded item: %v", err)
		http.Error(w, "internal error", http.StatusInternalServerError)
		return
	}
	s.hub.NotifyNewItem(recipient, meta.ID)
	writeJSON(w, http.StatusCreated, meta)
}

// --- Replica loop ---------------------------------------------------------------

// StartReplicaLoop keeps a replica in sync with its primary until ctx ends.
// No-op on a primary. The returned func blocks until the loop has exited.
func (s *Server) StartReplicaLoop(ctx context.Context) func() {
	done := make(chan struct{})
	if !s.cfg.IsReplica() {
		close(done)
		return func() {}
	}
	client := &http.Client{Timeout: 15 * time.Second}
	go func() {
		defer close(done)
		wasUp := false
		for {
			err := s.syncFromPrimary(ctx, client)
			up := err == nil
			s.replica.set(up, err)
			if up && !wasUp {
				log.Printf("replica: primary %s reachable", s.cfg.PrimaryURL)
			} else if !up && wasUp {
				log.Printf("replica: primary unreachable: %v", err)
			}
			if up {
				s.forwardItems(ctx, client)
				if len(s.hub.OnlineIDs()) > 0 {
					// Clients that failed over to us go back to the primary.
					s.hub.NotifyUsePrimary()
				}
			}
			wasUp = up
			select {
			case <-ctx.Done():
				return
			case <-time.After(replicaSyncInterval):
			}
		}
	}()
	return func() { <-done }
}

func (s *Server) syncFromPrimary(ctx context.Context, client *http.Client) error {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, s.cfg.PrimaryURL+"/admin/replica", nil)
	if err != nil {
		return err
	}
	req.Header.Set("X-Admin-Secret", s.cfg.AdminSecret)
	resp, err := client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		body, _ := io.ReadAll(io.LimitReader(resp.Body, 200))
		return fmt.Errorf("primary answered %d: %s", resp.StatusCode, bytes.TrimSpace(body))
	}
	var snap replicaSnapshot
	if err := json.NewDecoder(resp.Body).Decode(&snap); err != nil {
		return fmt.Errorf("decode snapshot: %w", err)
	}
	if len(snap.Relays) > 0 {
		s.replica.mu.Lock()
		s.replica.relays = snap.Relays
		s.replica.mu.Unlock()
	}
	changed, err := s.devices.Replace(snap.Devices)
	if err != nil {
		return fmt.Errorf("persist snapshot: %w", err)
	}
	for _, g := range changed {
		s.notifyGroupChanged(g)
	}
	if len(changed) > 0 {
		log.Printf("replica: synced %d device(s), %d group(s) changed", len(snap.Devices), len(changed))
	}
	return nil
}

// forwardItems moves every item queued here to the primary.
func (s *Server) forwardItems(ctx context.Context, client *http.Client) {
	for _, meta := range s.items.All() {
		status, err := s.forwardItem(ctx, client, meta)
		switch {
		case err != nil:
			log.Printf("replica: forward item %s: %v", meta.ID, err)
			return // primary went away again; retry next round
		case status == http.StatusCreated || status == http.StatusGone:
			_ = s.items.Delete(meta.ID)
		default:
			log.Printf("replica: forward item %s: primary answered %d", meta.ID, status)
		}
	}
}

func (s *Server) forwardItem(ctx context.Context, client *http.Client, meta *ItemMeta) (int, error) {
	payload, err := s.items.OpenPayload(meta.ID)
	if err != nil {
		return 0, err
	}
	defer payload.Close()

	pr, pw := io.Pipe()
	mw := multipart.NewWriter(pw)
	go func() {
		fields := map[string]string{
			"sender": meta.SenderID, "recipient": meta.RecipientID, "kind": string(meta.Kind),
			"filename": meta.Filename, "content_type": meta.ContentType,
		}
		for k, v := range fields {
			if err := mw.WriteField(k, v); err != nil {
				pw.CloseWithError(err)
				return
			}
		}
		part, err := mw.CreateFormFile("payload", "payload")
		if err == nil {
			_, err = io.Copy(part, payload)
		}
		if err == nil {
			err = mw.Close()
		}
		pw.CloseWithError(err)
	}()

	req, err := http.NewRequestWithContext(ctx, http.MethodPost, s.cfg.PrimaryURL+"/admin/items", pr)
	if err != nil {
		return 0, err
	}
	req.Header.Set("Content-Type", mw.FormDataContentType())
	req.Header.Set("X-Admin-Secret", s.cfg.AdminSecret)
	// Large files get far more than the 15 s sync timeout.
	resp, err := (&http.Client{Transport: client.Transport, Timeout: 10 * time.Minute}).Do(req)
	if err != nil {
		return 0, err
	}
	resp.Body.Close()
	return resp.StatusCode, nil
}
