import AppKit
import SwiftUI

/// This Mac plus every device in its group; add or remove devices here.
struct DevicesView: View {
    @EnvironmentObject var appState: AppState

    private let columns = [GridItem(.adaptive(minimum: 220), spacing: 16)]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                if let me = appState.me {
                    VStack(alignment: .leading, spacing: 10) {
                        Text("This Mac").font(.headline)
                        DeviceCard(device: me, isSelf: true)
                            .frame(maxWidth: 320)
                    }
                }

                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        Text("Paired devices").font(.headline)
                        Spacer()
                        Button {
                            appState.isAddDevicePresented = true
                        } label: {
                            Label("Add Device", systemImage: "plus")
                        }
                    }
                    if appState.devices.isEmpty {
                        NoDevicesView().frame(height: 220)
                    } else {
                        LazyVGrid(columns: columns, alignment: .leading, spacing: 16) {
                            ForEach(appState.devices) { device in
                                DeviceCard(device: device, isSelf: false)
                            }
                        }
                        Text("Drop files on a device to send them to it. Clipboard copies go to every device.")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }
            .padding(24)
        }
        .navigationTitle("Devices")
        .toolbar {
            Button {
                appState.refreshDevices()
            } label: {
                Label("Refresh", systemImage: "arrow.clockwise")
            }
        }
    }
}

private struct DeviceCard: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.openWindow) private var openWindow
    let device: PeerDevice
    let isSelf: Bool
    @State private var confirmRemove = false
    @State private var dropTargeted = false

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .top) {
                Image(systemName: isSelf ? "desktopcomputer" : device.symbolName)
                    .font(.system(size: 28, weight: .light))
                    .foregroundStyle(Color.idroidIndigo)
                    .frame(width: 44, height: 44)
                Spacer()
                if !isSelf {
                    Menu {
                        Button("Send Files…") { appState.pickAndSendFiles(to: .device(device.id)) }
                        Button("Send Clipboard") { appState.sendClipboard(to: .device(device.id)) }
                        Button("Browse Files") { appState.browse(device) }
                            .disabled(!device.online)
                        if appState.isControllable(device) {
                        Divider()
                        Section("Control this device") {
                            Button("Terminal") { openWindow(id: RemoteWindow.id, value: RemoteTarget(deviceID: device.id, kind: .terminal)) }
                            Button("Copilot") { openWindow(id: RemoteWindow.id, value: RemoteTarget(deviceID: device.id, kind: .copilot)) }
                            Button("New Copilot Chat") { openWindow(id: RemoteWindow.id, value: RemoteTarget(deviceID: device.id, kind: .copilotNew)) }
                            Button("VS Code") { appState.openRemoteVSCode(device) }
                            Button("VS Code Folder…") {
                                if let folder = askFolder(device) { appState.openRemoteVSCode(device, folder: folder) }
                            }
                            Button("SSH in Terminal") { appState.openRemoteSSH(device) }
                        }
                        .disabled(!device.online)
                        }
                        Divider()
                        Button("Remove Device…", role: .destructive) { confirmRemove = true }
                    } label: {
                        Image(systemName: "ellipsis.circle").font(.title3)
                    }
                    .menuStyle(.borderlessButton)
                    .menuIndicator(.hidden)
                    .fixedSize()
                }
            }

            VStack(alignment: .leading, spacing: 3) {
                Text(device.name).font(.headline).lineLimit(1)
                HStack(spacing: 6) {
                    OnlineDot(online: isSelf ? appState.isConnected : device.online)
                    Text(statusText).font(.caption).foregroundStyle(.secondary)
                }
            }

            if !isSelf && !appState.isControllable(device) {
                // Phone: screen mirror (ADR-0009) and shared mouse/keyboard (ADR-0008), front and center.
                HStack(spacing: 6) {
                    remoteButton(appState.isMirroring && appState.inputShareDeviceID == device.id ? "Parar espelho" : "Espelhar tela",
                                 "iphone.and.arrow.forward") { appState.mirror(device) }
                    remoteButton(appState.inputShareEnabled && appState.inputShareDeviceID == device.id ? "Mouse: ligado" : "Mouse: desligado",
                                 "cursorarrow.motionlines") { appState.toggleInputShare(device) }
                }
                .disabled(!device.online)
                // Phone Desktop (ADR-0010) goes over adb, not the relay: usable even when the card shows offline.
                remoteButton({
                    switch appState.phoneDesktopState {
                    case .off: return "Desktop (DeX)"
                    case .starting: return "DeX: abrindo…"
                    case .running: return "Fechar DeX"
                    case .stopping: return "DeX: fechando…"
                    }
                }(), "macwindow.on.rectangle") { appState.togglePhoneDesktop() }
                if appState.inputShareDeviceID == device.id && appState.inputShareEnabled {
                    Text(appState.inputShareStatusText)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }

            if !isSelf && appState.isControllable(device) {
                HStack(spacing: 6) {
                    remoteButton("Terminal", "terminal") { openWindow(id: RemoteWindow.id, value: RemoteTarget(deviceID: device.id, kind: .terminal)) }
                    remoteButton("Copilot", "sparkles") { openWindow(id: RemoteWindow.id, value: RemoteTarget(deviceID: device.id, kind: .copilot)) }
                    remoteButton("VS Code", "chevron.left.forwardslash.chevron.right") { appState.openRemoteVSCode(device) }
                    remoteButton("SSH", "network") { appState.openRemoteSSH(device) }
                }
                .disabled(!device.online)
                Button {
                    appState.pickAndSendFiles(to: .device(device.id))
                } label: {
                    Label("Send Files…", systemImage: "paperplane")
                        .frame(maxWidth: .infinity)
                }
                .controlSize(.large)
            }
        }
        .padding(16)
        .background(
            RoundedRectangle(cornerRadius: 14)
                .fill(dropTargeted ? Color.idroidIndigo.opacity(0.12) : Color.secondary.opacity(0.07))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 14)
                .strokeBorder(dropTargeted ? Color.idroidIndigo : Color.secondary.opacity(0.15), lineWidth: dropTargeted ? 2 : 1)
        )
        .onDrop(of: [.fileURL], isTargeted: isSelf ? nil : $dropTargeted) { providers in
            guard !isSelf else { return false }
            loadFileURLs(providers) { appState.sendFiles($0, to: .device(device.id)) }
            return true
        }
        .confirmationDialog("Remove \(device.name)?", isPresented: $confirmRemove) {
            Button("Remove", role: .destructive) { appState.removeDevice(device) }
        } message: {
            Text("It stops receiving from and sending to your devices, and has to be paired again to come back.")
        }
    }

    private func remoteButton(_ title: String, _ symbol: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 3) {
                Image(systemName: symbol).font(.system(size: 14))
                Text(title).font(.caption2)
            }
            .frame(maxWidth: .infinity)
        }
        .buttonStyle(.bordered)
        .help(title + " on " + device.name)
    }

    private var statusText: String {
        if isSelf { return appState.isConnected ? "Connected" : "Offline" }
        var text = device.online ? "Online" : "Offline"
        if let date = ISO8601DateFormatter.relay.date(from: device.createdAt) {
            text += " · paired \(date.formatted(date: .abbreviated, time: .omitted))"
        }
        return text
    }
}

/// Pairs another device into this Mac's group, from the Devices screen or the menu bar.
struct AddDeviceSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(spacing: 0) {
            PairingView(onPaired: {
                appState.refreshDevices()
                appState.showStatus("Device added")
                dismiss()
            })
            Divider()
            HStack {
                Spacer()
                Button("Done") { dismiss() }
                    .keyboardShortcut(.cancelAction)
            }
            .padding(12)
        }
        .frame(width: 480)
    }
}

extension ISO8601DateFormatter {
    /// Go's time.Time JSON uses RFC 3339 with optional fractional seconds.
    static let relay: ISO8601DateFormatter = {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return formatter
    }()
}

/// Asks which folder on the other Mac VS Code should open (empty = its vault).
@MainActor
private func askFolder(_ device: PeerDevice) -> String? {
    let alert = NSAlert()
    alert.messageText = "Open a folder in VS Code on \(device.name)"
    alert.informativeText = "Full path on that Mac, e.g. /Users/you/Projects/App. Leave empty for its Obsidian vault."
    let field = NSTextField(frame: NSRect(x: 0, y: 0, width: 360, height: 24))
    alert.accessoryView = field
    alert.addButton(withTitle: "Open")
    alert.addButton(withTitle: "Cancel")
    alert.window.initialFirstResponder = field
    guard alert.runModal() == .alertFirstButtonReturn else { return nil }
    let path = field.stringValue.trimmingCharacters(in: .whitespacesAndNewlines)
    return path.isEmpty ? nil : path
}
