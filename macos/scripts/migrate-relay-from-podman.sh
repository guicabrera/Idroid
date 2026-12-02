#!/bin/sh
# Moves the relay from the podman container to the one embedded in the app
# (ADR-0011) keeping devices.json (tokens) and items, the admin secret and the
# address, so paired devices reconnect on their own.
#
#   macos/scripts/migrate-relay-from-podman.sh
#
# Rollback: launchctl bootout gui/$(id -u)/com.idroid.relay && podman start idroid-relay
# (the podman volume is never deleted).
set -eu
PODMAN=$(command -v podman || echo /opt/homebrew/bin/podman)
RELAY_DIR="$(cd "$(dirname "$0")/../../relay" && pwd)"
DATA="$HOME/Library/Application Support/idroid-relay"
PLIST="$HOME/Library/LaunchAgents/com.idroid.relay.plist"
HELPER=/Applications/Idroid.app/Contents/Helpers/idroid-relay

[ -x "$HELPER" ] || { echo "Falta $HELPER: rode macos/scripts/bundle.sh --install antes"; exit 1; }
[ -f "$RELAY_DIR/.env" ] || { echo "Falta $RELAY_DIR/.env (admin secret)"; exit 1; }
if [ -e "$DATA/devices.json" ]; then echo "$DATA já tem dados; não sobrescrevo"; exit 1; fi
SECRET=$(sed -n 's/^IDROID_ADMIN_SECRET=//p' "$RELAY_DIR/.env")
ADDR=$(sed -n 's/^IDROID_BIND_ADDR=//p' "$RELAY_DIR/.env")
RET=$(sed -n 's/^IDROID_RETENTION_DAYS=//p' "$RELAY_DIR/.env"); RET=${RET:-7}
[ -n "$SECRET" ] && [ -n "$ADDR" ] || { echo ".env sem IDROID_ADMIN_SECRET/IDROID_BIND_ADDR"; exit 1; }

echo "1/4 Parando o container (o volume fica)…"
"$PODMAN" stop idroid-relay >/dev/null

echo "2/4 Copiando dados…"
mkdir -p "$DATA" "$HOME/Library/Logs/Idroid"
"$PODMAN" cp idroid-relay:/data/. "$DATA/"
chmod 700 "$DATA"
echo "    $(ls "$DATA/items" | wc -l | tr -d ' ') itens, devices.json $(wc -c <"$DATA/devices.json" | tr -d ' ') bytes"

echo "3/4 Gravando o LaunchAgent…"
cat >"$PLIST" <<PL
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
	<key>Label</key><string>com.idroid.relay</string>
	<key>ProgramArguments</key><array><string>$HELPER</string></array>
	<key>EnvironmentVariables</key>
	<dict>
		<key>IDROID_ADMIN_SECRET</key><string>$SECRET</string>
		<key>IDROID_LISTEN_ADDR</key><string>$ADDR:8443</string>
		<key>IDROID_DATA_DIR</key><string>$DATA</string>
		<key>IDROID_RETENTION_DAYS</key><string>$RET</string>
	</dict>
	<key>RunAtLoad</key><true/>
	<key>KeepAlive</key><true/>
	<key>ThrottleInterval</key><integer>10</integer>
	<key>StandardOutPath</key><string>$HOME/Library/Logs/Idroid/relay.log</string>
	<key>StandardErrorPath</key><string>$HOME/Library/Logs/Idroid/relay.log</string>
</dict>
</plist>
PL
chmod 600 "$PLIST"
launchctl bootstrap "gui/$(id -u)" "$PLIST"

echo "4/4 Esperando /healthz…"
for _ in 1 2 3 4 5 6 7 8 9 10; do
	if curl -fsS "http://$ADDR:8443/healthz" >/dev/null 2>&1; then echo "Relay embutido no ar em $ADDR:8443"; exit 0; fi
	sleep 1
done
echo "Não respondeu; veja ~/Library/Logs/Idroid/relay.log. Rollback no topo do script."; exit 1
