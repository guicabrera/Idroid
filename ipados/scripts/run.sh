#!/bin/zsh
# Builds Idroid for the connected iPad, installs and launches it.
#   scripts/run.sh            # first connected iPad
#   scripts/run.sh <udid>     # a specific device (xcrun devicectl list devices)
set -euo pipefail
cd "$(dirname "$0")/.."

device=${1:-$(xcrun devicectl list devices 2>/dev/null | awk '/connected/ && /iPad/ { for (i = 1; i <= NF; i++) if ($i ~ /^[0-9A-F]{8}-[0-9A-F]{16}$/) { print $i; exit } }')}
[[ -n $device ]] || { echo "No connected iPad (xcrun devicectl list devices)" >&2; exit 1; }

xcodegen generate -q
xcodebuild -project Idroid.xcodeproj -scheme Idroid -configuration Debug \
  -destination "id=$device" -derivedDataPath build -allowProvisioningUpdates -quiet build

app=build/Build/Products/Debug-iphoneos/Idroid.app
xcrun devicectl device install app --device "$device" "$app"
xcrun devicectl device process launch --device "$device" --terminate-existing com.idroid.ipad
