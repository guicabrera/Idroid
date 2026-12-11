import SwiftUI

/// What a pushed remote screen shows: the phone's tabs for driving a Mac.
struct RemoteRoute: Hashable {
    enum Kind: Hashable { case terminal, copilot, copilotNew }
    let deviceID: String
    let kind: Kind
}

/// This iPad and every device in its group, with what can be done with each.
struct DevicesView: View {
    @EnvironmentObject var appState: AppState
    @State private var removing: PeerDevice?

    var body: some View {
        List {
            if let me = appState.me {
                Section("This iPad") {
                    DeviceHeader(device: me, online: appState.isConnected)
                }
            }
            Section("Devices") {
                if appState.devices.isEmpty {
                    Text("No other devices yet.").foregroundStyle(.secondary)
                }
                ForEach(appState.devices) { device in
                    DeviceCard(device: device, onRemove: { removing = device })
                }
                Button {
                    appState.isAddDevicePresented = true
                } label: {
                    Label("Add Device…", systemImage: "plus.circle")
                }
            }
        }
        .navigationTitle("Devices")
        .refreshable { appState.refreshDevices() }
        .navigationDestination(for: RemoteRoute.self) { route in
            RemoteScreen(route: route)
        }
        .confirmationDialog("Remove \(removing?.name ?? "")?", isPresented: removingBinding, titleVisibility: .visible) {
            Button("Remove", role: .destructive) {
                if let removing { appState.removeDevice(removing) }
            }
        } message: {
            Text("It stops receiving from this group until it's paired again.")
        }
    }

    private var removingBinding: Binding<Bool> {
        Binding(get: { removing != nil }, set: { if !$0 { removing = nil } })
    }
}

private struct DeviceHeader: View {
    let device: PeerDevice
    let online: Bool

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: device.symbolName)
                .font(.title2)
                .foregroundStyle(Color.idroidIndigo)
                .frame(width: 40)
            VStack(alignment: .leading, spacing: 2) {
                Text(device.name).font(.headline)
                Text(online ? "Online" : "Offline").font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            OnlineDot(online: online)
        }
        .padding(.vertical, 4)
    }
}

private struct DeviceCard: View {
    @EnvironmentObject var appState: AppState
    let device: PeerDevice
    let onRemove: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            DeviceHeader(device: device, online: device.online)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    if appState.isControllable(device) {
                        NavigationLink(value: RemoteRoute(deviceID: device.id, kind: .terminal)) {
                            action("Terminal", "apple.terminal")
                        }
                        NavigationLink(value: RemoteRoute(deviceID: device.id, kind: .copilot)) {
                            action("Copilot", "sparkles")
                        }
                        Button { appState.openRemoteVSCode(device) } label: {
                            action("VS Code", "chevron.left.forwardslash.chevron.right")
                        }
                        Button { appState.openRemoteSSH(device) } label: {
                            action("SSH", "network")
                        }
                    }
                    Button { appState.browse(device) } label: {
                        action("Files", "folder")
                    }
                    Button { appState.section = .send } label: {
                        action("Send", "paperplane")
                    }
                }
                .buttonStyle(.bordered)
            }
        }
        .padding(.vertical, 6)
        .contextMenu {
            Button(role: .destructive, action: onRemove) { Label("Remove Device", systemImage: "minus.circle") }
        }
        .swipeActions {
            Button(role: .destructive, action: onRemove) { Label("Remove", systemImage: "minus.circle") }
        }
    }

    private func action(_ title: String, _ symbol: String) -> some View {
        Label(title, systemImage: symbol).padding(.horizontal, 4)
    }
}

/// Terminal or Copilot on another Mac (the views are shared with the macOS app).
private struct RemoteScreen: View {
    @EnvironmentObject var appState: AppState
    let route: RemoteRoute

    var body: some View {
        if let pairing = appState.pairing, let device = appState.devices.first(where: { $0.id == route.deviceID }) {
            Group {
                switch route.kind {
                case .terminal:
                    RemoteTerminalView(device: device, pairing: pairing)
                case .copilot, .copilotNew:
                    RemoteCopilotView(device: device, pairing: pairing, startNew: route.kind == .copilotNew)
                }
            }
            .navigationTitle(route.kind == .terminal ? "Terminal — \(device.name)" : "Copilot — \(device.name)")
            .navigationBarTitleDisplayMode(.inline)
        } else {
            ContentUnavailableView("Device not available", systemImage: "desktopcomputer.trianglebadge.exclamationmark",
                                   description: Text("It was removed from this group, or Idroid isn't paired."))
        }
    }
}

extension AppState {
    /// Opens the other Mac's VS Code (ADR-0007) in Safari: the bridge
    /// publishes it on the tailnet, which this iPad reaches too.
    func openRemoteVSCode(_ device: PeerDevice, folder: String? = nil) {
        guard let pairing else { return }
        showStatus("Opening VS Code on \(device.name)…")
        Task {
            do {
                let bridge = BridgeClient(api: apiClient, config: pairing, deviceID: device.id)
                let data = try await bridge.call("POST", "/vscode", body: ["folder": folder])
                struct Answer: Decodable { let url: String }
                let answer = try JSONDecoder().decode(Answer.self, from: data)
                guard let url = URL(string: answer.url) else { throw RelayError.invalidResponse }
                await UIApplication.shared.open(url)
            } catch {
                errorMessage = "VS Code on \(device.name): \(error.localizedDescription)"
            }
        }
    }

    /// Hands ssh://user@host to whatever SSH app is installed (Termius, Blink…).
    func openRemoteSSH(_ device: PeerDevice) {
        guard let pairing else { return }
        Task {
            do {
                let catalog = try await apiClient.commandCatalog(pairing, deviceID: device.id)
                guard catalog.remoteLogin else {
                    errorMessage = "\(device.name) has Remote Login off: turn it on in System Settings → General → Sharing."
                    return
                }
                let safe = { (s: String) in s.allSatisfy { $0.isLetter || $0.isNumber || "._-".contains($0) } }
                guard safe(catalog.user), safe(catalog.sshHost), let url = URL(string: "ssh://\(catalog.user)@\(catalog.sshHost)") else {
                    throw RelayError.invalidResponse
                }
                if !(await UIApplication.shared.open(url)) {
                    errorMessage = "No SSH app installed: install Termius or Blink Shell and try again."
                }
            } catch {
                errorMessage = "SSH to \(device.name): \(error.localizedDescription)"
            }
        }
    }
}
