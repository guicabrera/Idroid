import QuickLook
import SwiftUI

struct ContentView: View {
    @EnvironmentObject var appState: AppState

    var body: some View {
        if appState.pairing != nil {
            MainView()
        } else {
            ScrollView {
                PairingView()
                    .frame(maxWidth: 520)
                    .padding(.top, 60)
                    .frame(maxWidth: .infinity)
            }
            .overlay(alignment: .bottom) { StatusBanner() }
        }
    }
}

/// Sidebar + detail, collapsing to a stack in narrow Split View/Slide Over.
struct MainView: View {
    @EnvironmentObject var appState: AppState

    var body: some View {
        NavigationSplitView {
            Sidebar()
        } detail: {
            NavigationStack {
                switch appState.section ?? .inbox {
                case .inbox: InboxView()
                case .send: SendView()
                case .files: FilesView()
                case .devices: DevicesView()
                }
            }
        }
        .overlay(alignment: .bottom) { StatusBanner() }
        .sheet(isPresented: $appState.isAddDevicePresented) { AddDeviceSheet() }
        .sheet(isPresented: $appState.isSettingsPresented) { SettingsView() }
        .quickLookPreview($appState.previewURL)
        .sheet(isPresented: exportBinding) {
            ShareSheet(items: appState.exportFiles.map(\.url))
        }
    }

    private var exportBinding: Binding<Bool> {
        Binding(get: { !appState.exportFiles.isEmpty }, set: { if !$0 { appState.exportFiles = [] } })
    }
}

private struct Sidebar: View {
    @EnvironmentObject var appState: AppState

    var body: some View {
        List(selection: $appState.section) {
            Section {
                Label("Inbox", systemImage: "tray.and.arrow.down")
                    .badge(appState.inbox.count)
                    .tag(AppSection.inbox)
                Label("Send", systemImage: "paperplane")
                    .tag(AppSection.send)
                Label("Files", systemImage: "folder")
                    .tag(AppSection.files)
                Label("Devices", systemImage: "laptopcomputer.and.iphone")
                    .badge(appState.devices.count)
                    .tag(AppSection.devices)
            }

            Section("Devices") {
                ForEach(appState.devices) { device in
                    HStack(spacing: 8) {
                        Image(systemName: device.symbolName)
                            .foregroundStyle(.secondary)
                            .frame(width: 22)
                        Text(device.name).lineLimit(1)
                        Spacer()
                        OnlineDot(online: device.online)
                    }
                    .tag(AppSection.devices)
                }
                Button {
                    appState.isAddDevicePresented = true
                } label: {
                    Label("Add Device…", systemImage: "plus.circle")
                }
            }
        }
        .navigationTitle("Idroid")
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    appState.isSettingsPresented = true
                } label: {
                    Label("Settings", systemImage: "gearshape")
                }
            }
        }
        .safeAreaInset(edge: .bottom) { footer }
        .refreshable {
            appState.refreshDevices()
            appState.refreshInbox()
        }
    }

    private var footer: some View {
        HStack(spacing: 8) {
            OnlineDot(online: appState.isConnected)
            VStack(alignment: .leading, spacing: 1) {
                Text(appState.thisDeviceName).font(.callout).lineLimit(1)
                Text(appState.isConnected ? "Connected to relay" : "Relay offline — retrying")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
            Spacer()
        }
        .padding(12)
        .background(.bar)
    }
}

/// Transient "Sent" / "Saved" confirmation and error messages.
struct StatusBanner: View {
    @EnvironmentObject var appState: AppState

    var body: some View {
        Group {
            if let error = appState.errorMessage {
                banner(error, symbol: "exclamationmark.triangle.fill", tint: .red) { appState.errorMessage = nil }
            } else if let status = appState.statusMessage {
                banner(status, symbol: "checkmark.circle.fill", tint: .green) { appState.statusMessage = nil }
            }
        }
        .animation(.default, value: appState.errorMessage)
        .animation(.default, value: appState.statusMessage)
    }

    private func banner(_ text: String, symbol: String, tint: Color, dismiss: @escaping () -> Void) -> some View {
        HStack(spacing: 8) {
            Image(systemName: symbol).foregroundStyle(tint)
            Text(text).lineLimit(2)
            Spacer()
            Button(action: dismiss) { Image(systemName: "xmark") }
                .buttonStyle(.borderless)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12))
        .frame(maxWidth: 560)
        .padding(16)
        .transition(.move(edge: .bottom).combined(with: .opacity))
    }
}

struct AddDeviceSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                PairingView(onPaired: {
                    appState.refreshDevices()
                    appState.showStatus("Device added")
                    dismiss()
                })
                .frame(maxWidth: .infinity)
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() } }
            }
        }
    }
}

/// The system share sheet: Save to Files, AirDrop, other apps.
struct ShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }

    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}
