# idroid-relay

The Mac mini store-and-forward relay from [ADR-0001](../docs/03-architecture/ADR-0001-transport-and-relay-architecture.md) and [ADR-0002](../docs/03-architecture/ADR-0002-automatic-clipboard-sync.md). It accepts uploads (files, text/links, clipboard pushes) for a recipient device and holds them until that device fetches them, bounded by a retention window — the fallback path for when a direct device-to-device connection over the tailnet isn't available.

It assumes it only runs behind Tailscale: there's no internet-facing hardening, rate limiting, or TLS termination here. Transport encryption comes from the tailnet (WireGuard); this service only adds per-device bearer tokens so that one paired device can't read or write another's inbox.

## API

All endpoints except `/healthz`, `/admin/devices`, and `/pair/*` require `Authorization: Bearer <device token>`.

| Method & path | Purpose |
|---|---|
| `GET /healthz` | Liveness check, no auth. |
| `POST /pair/start` | Begin a pairing session, no auth needed. Body: `{"name": "mac-mini"}`. Mints a device token for the calling app immediately (returned in `device`) and a short-lived 6-digit `pairing.code` (5 min) that the user reads aloud, types in, or otherwise hands to the other device — this is the actual in-app pairing flow, not a stand-in. Returns `{device: {id, name, token, created_at}, pairing: {session_id, code, expires_at}}`. |
| `POST /pair/claim` | The second device calls this with the code from `/pair/start`. Body: `{"code": "510445", "name": "phone"}`. Mints a token for the caller and consumes the code (one-time use; a replay gets `410 Gone`). Returns `{device: {id, name, token, created_at}, peer: {id, name}}` — `peer` is the *other* device, so both sides end up knowing each other's device id without any manual copy-pasting. |
| Pairing with a token | Both `/pair/start` and `/pair/claim` also accept `Authorization: Bearer <token>`. An already-paired device sends it so the relay reuses its identity, and pairing **merges the two devices' groups** (see below) instead of minting a second device. |
| `GET /devices` | The caller (`self`) plus every other device in its group (`devices`), each with `{id, name, created_at, online}` — `online` means it holds a websocket open right now. Never includes tokens. |
| `DELETE /devices/{id}` | Unpairs a device in the caller's group (or the caller itself): its token stops working and its pending items are deleted. The rest of the group gets a `devices_changed` push. |
| `GET /pair/status/{session_id}` | Polled by the device that called `/pair/start` to learn when the other side has claimed the code. Returns `{claimed: false}` until then, then `{claimed: true, peer: {id, name}}`. |
| `POST /admin/devices` | Mint a new device token out of band. Requires header `X-Admin-Secret: <secret>`. Body: `{"name": "phone"}`. Returns `{id, name, token, created_at}` — kept for scripting/operator use now that `/pair/start` + `/pair/claim` is the primary in-app pairing flow. |
| `POST /upload` | Multipart form. Fields: `recipient` (device id, must be in the sender's group), `kind` (`file`\|`text`\|`clipboard`), optional `filename`, optional `content_type`; file part `payload`. Returns the created item's metadata. |
| `GET /inbox` | List pending items addressed to the authenticated device. |
| `GET /inbox/{id}/content` | Download an item's payload. 404s if the item doesn't belong to the authenticated device. |
| `DELETE /inbox/{id}` | Remove an item once picked up. |
| `GET /fs/{device_id}/list?path=/…` | Live listing of a folder another device in the caller's group shares ([ADR-0004](../docs/03-architecture/ADR-0004-live-file-access.md)); `/` lists its shared folders. Returns `{entries: [{name, path, is_dir, size, modified, mime}]}`. `503` if the device is offline, `504` if it doesn't answer within 20 s. |
| `GET /fs/{device_id}/content?path=/…` | Same, streaming a file's bytes. Nothing is stored on the relay. |
| `PUT /fs/{device_id}/upload?path=/…/name` | Copies the request body into a shared folder as that file (the device may rename it if the name is taken); returns the created entry with `201`. The target pulls the body with `GET /fs/pull/{request_id}` while it arrives, then answers as usual. Nothing is stored on the relay. |
| `GET /fs/{device_id}/commands` | The target Mac's command catalog (named commands, terminal switch, SSH host/user, vault) — [Remote commands API](../docs/07-api-reference/remote-commands-api.md). |
| `PUT /fs/{device_id}/exec` | Runs a command or named command on the target Mac; the JSON body is pulled like an upload and the output is **flushed chunk by chunk** as it is produced, ending with a `\u001E{"exit","cwd"}` trailer. |
| `PUT /fs/{device_id}/complete` | Command/path completion from the target Mac. |
| `GET /fs/pull/{request_id}` | For the target of an upload: streams the caller's body, once. `410` if unknown, expired or already read. |
| `POST /fs/respond/{request_id}` | How the target answers an `fs_request` push: header `X-Idroid-Status` (status for the caller), `Content-Type`, body passed through as is. Only the addressed device may answer; `410` once the caller gave up. |
| `GET /ws` | Upgrade to a websocket; the relay pushes `{"event":"new_item","item_id":"..."}` whenever a new item lands in that device's inbox, `{"event":"devices_changed"}` when a device joins or leaves its group, and `{"event":"fs_request","request_id","op","path","sender_id"}` when another device browses its shared folders or sends a command (op `commands`, `exec`, `complete`). Browsers can't set custom headers during the handshake, so the token may also be passed as `?token=`. This is a latency optimization only — `GET /inbox` remains the source of truth if a push is missed. |

**Device groups.** Every device belongs to one group — the set of devices that can send to each other. A new device starts alone; pairing two devices merges their groups, so pairing the phone with the Mac mini and then with the MacBook (or an iPad) puts all of them in one group, and clipboard copies go to every member. Devices registered before groups existed start alone and need to pair again.

Items are deleted automatically once they are older than `IDROID_RETENTION_DAYS` (default 7), via a background sweep that runs hourly — whether or not they were ever picked up.

## Configuration

Read from environment variables (kept this way so the launchd plist can stay a static file with no secrets baked into a config file on disk):

| Variable | Default | Notes |
|---|---|---|
| `IDROID_ADMIN_SECRET` | — | Required. No fallback; the relay refuses to start without it. Generate with `openssl rand -hex 32`. |
| `IDROID_LISTEN_ADDR` | `:8443` | Prefer binding to the Mac mini's Tailscale interface IP specifically (`tailscale ip -4`) rather than `0.0.0.0`, so the relay is unreachable even if a router misconfiguration ever forwarded the port. |
| `IDROID_DATA_DIR` | `~/Library/Application Support/idroid-relay` | Where device records and item blobs are persisted. |
| `IDROID_RETENTION_DAYS` | `7` | How long an item is kept before the cleanup sweep deletes it. |

## Redundância (ADR-0012)

| Variável | Notas |
|---|---|
| `IDROID_ROLE` | `primary` (padrão) ou `replica`. |
| `IDROID_PRIMARY_URL` | No reserva: URL do principal. O `IDROID_ADMIN_SECRET` tem que ser o mesmo do principal. |
| `IDROID_RELAYS` | No principal: lista ordenada separada por vírgula (ele mesmo primeiro, depois os reservas). Os clientes recebem via `GET /relays` e usam o primeiro que responder. |

Endpoints novos: `GET /relays` (token), `GET /admin/replica` e `POST /admin/items` (`X-Admin-Secret`, só no principal). No reserva, `/pair/*`, `DELETE /devices/{id}` e `POST /admin/devices` respondem `503`. `/healthz` passa a trazer `role` (e, no reserva, `primary_up`/`last_sync`). Configuração pelo app Mac: Settings → Relay → Redundância.

## Running locally

```sh
export IDROID_ADMIN_SECRET="$(openssl rand -hex 32)"
go run ./cmd/idroid-relay
```

## Installing on the Mac mini as a launchd agent

1. Build a binary and put it on `PATH`:

   ```sh
   go build -o /usr/local/bin/idroid-relay ./cmd/idroid-relay
   ```

2. Copy the plist and fill in a real admin secret:

   ```sh
   cp launchd/com.idroid.relay.plist ~/Library/LaunchAgents/com.idroid.relay.plist
   # edit ~/Library/LaunchAgents/com.idroid.relay.plist:
   #   - replace REPLACE_WITH_A_GENERATED_SECRET with `openssl rand -hex 32`
   #   - set IDROID_LISTEN_ADDR to the Mac mini's tailnet IP (`tailscale ip -4`) + :8443
   ```

   This installs it as a **per-user LaunchAgent** (runs while the Mac mini's account is logged in), which is the simplest option for a machine that stays logged in — no root, no system-level data directory permissions to manage. If the Mac mini should run it even when no one is logged in, install the same plist as a LaunchDaemon in `/Library/LaunchDaemons` instead, running as a dedicated user, and point `IDROID_DATA_DIR` at a path that user owns.

3. Load it:

   ```sh
   launchctl load ~/Library/LaunchAgents/com.idroid.relay.plist
   ```

4. Check it's up (from the Mac mini itself, or from another tailnet device once you've confirmed the bound address):

   ```sh
   curl http://127.0.0.1:8443/healthz
   ```

5. From here, pairing the client apps to each other is in-app (see Android/macOS READMEs): one app calls `/pair/start` and shows a 6-digit code, the other calls `/pair/claim` with it. `POST /admin/devices` below is only needed for scripting or if you want to mint a token out of band instead:

   ```sh
   curl -X POST http://127.0.0.1:8443/admin/devices \
     -H "X-Admin-Secret: <the secret from the plist>" \
     -H "Content-Type: application/json" \
     -d '{"name": "guilherme-phone"}'
   ```

Logs: `/tmp/idroid-relay.log` and `/tmp/idroid-relay.err.log` (see `StandardOutPath`/`StandardErrorPath` in the plist).

## What's deliberately out of scope here

- **QR code pairing.** The PIN flow (`/pair/start` + `/pair/claim`) is implemented and is what the apps use today; encoding the same code into a QR image (for the initiator to display) and scanning it (camera access on Android, `AVFoundation`/`CIQRCodeGenerator` on macOS) is still open, per ADR-0001's feature priority list.
- **Per-app clipboard exclusion list** from ADR-0002 — the relay just stores whatever `kind=clipboard` payload it's given; filtering sensitive clipboard content happens on the Android side before it's ever uploaded.
- **TLS** — relies entirely on the tailnet being the trust boundary. If the relay is ever exposed outside Tailscale, add TLS (e.g. via `tailscale serve`) before that happens.
