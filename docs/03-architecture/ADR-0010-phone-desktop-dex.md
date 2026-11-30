---
tags:
  - idroid
  - architecture
  - adr
created: 2026-11-30
modified: 2026-11-30
decision_date: 2026-11-30
status: rejected
deciders: [Guilherme Cabrera]
supersedes:
superseded_by:
---

# ADR-0010: Phone Desktop (Samsung DeX in a Mac window)

> **Rejected 2026-11-30:** removed from the app — needs developer mode + adb (cable or wireless debugging) on every restart, leaves a preview window on the phone, and a dropped adb connection left that window stuck. Kept as the record of what was tested.
>
> **Summary:** The Mac app turns on Android's *simulated secondary display* over adb, which Samsung's desktop (DeX on One UI 9 / Android 17 desktop mode) treats as a connected display, and mirrors it with scrcpy using UHID mouse and keyboard. Closing the window removes the display.

## Context

Tested on a Galaxy S26 Ultra (SM-S948B, Android 17, One UI 9.0):

| Display | Windows (title bar, drag, resize) | Phone stays clean | Result |
|---|---|---|---|
| scrcpy `--new-display` (virtual) | none — SecondaryLauncher only; `set-display-windowing-mode 5` gives bare floating windows | yes | dragging with injected events crashed SystemUI (`DesktopModeVisualIndicator` NPE) → phone locks |
| VirtualDeviceManager display (shell + APP_STREAMING association, `setHomeSupported`) + `VirtualMouse` | none — apps fullscreen, windowing mode can't be changed | yes | mouse/keyboard OK, no windows |
| Wireless DeX to a TV, mirrored with `--display-id` | native | yes | needs a Miracast sink; the Mac can't be one (no Wi-Fi Direct) |
| **Simulated secondary display** (`overlay_display_devices`) | **native** | no — small preview window on the phone | **works**; mouse default display moves to it |

Injected (non-HID) drags crash SystemUI's desktop mode; real input devices don't. UHID devices from scrcpy count as real.

## Decision

- Menu **Phone Desktop (DeX)** (⇧⌘D) in the Mac app → `PhoneDesktopController`:
  1. adb device: USB preferred (also enables `tcpip 5555` and remembers the phone's Tailscale address); otherwise an already connected network device or the remembered address.
  2. `settings put global overlay_display_devices 1920x1080/160`; `show_ime_with_hard_keyboard 0`; wait for the `type OVERLAY` display.
  3. `scrcpy --display-id=N --mouse=uhid --keyboard=uhid --no-audio --max-fps=60`.
  4. scrcpy exits (window closed or menu Stop) → `settings delete global overlay_display_devices`.
- Requires USB debugging, adb and scrcpy (Homebrew) on the Mac.

## Consequences

- A small preview window shows on the phone while the desktop is open (shrink with pinch, move to a corner).
- Mouse is captured by scrcpy: left ⌘ releases it.
- Mouse latency follows the network (USB best); Wi-Fi power save adds jitter.
- adb over the network ends when the phone restarts: plug the cable once again.
- Next: own video/input pipeline (no scrcpy), auto re-enable of wireless debugging via `WRITE_SECURE_SETTINGS`, and keep looking for a display type that gets windows without the preview.

## Status history

| Date | Status | Notes |
|------|--------|-------|
| 2026-11-30 | accepted | v1 in macOS (PhoneDesktopController + scrcpy). |
| 2026-11-30 | rejected | Removed from the Mac app (needs developer mode/adb; preview window stuck when adb dropped). |
