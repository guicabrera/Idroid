import SwiftUI

struct SettingsView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var confirmLeave = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Toggle("Sync clipboard", isOn: $appState.clipboardSyncEnabled)
                    Toggle("Include images", isOn: $appState.clipboardSyncImages)
                        .disabled(!appState.clipboardSyncEnabled)
                } header: {
                    Text("Clipboard")
                } footer: {
                    Text("Copies from your other devices land on this iPad's clipboard. Copies made here are sent when Idroid is open (iPadOS doesn't let apps watch the clipboard in the background). To skip the \"Paste from…\" prompt, set Paste from Other Apps to Allow.")
                }
                Section {
                    Button("Open Idroid in Settings") {
                        if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                    }
                }

                Section {
                    Toggle("Notify when something arrives", isOn: $appState.notificationsEnabled)
                } header: {
                    Text("Notifications")
                }

                Section("Relay") {
                    LabeledContent("Address", value: appState.pairing?.relayBaseURL ?? "—")
                    LabeledContent("Status", value: appState.isConnected ? "Connected" : "Offline — retrying")
                    LabeledContent("This iPad", value: appState.thisDeviceName)
                }

                Section {
                    Button("Leave Group", role: .destructive) { confirmLeave = true }
                } footer: {
                    Text("Unpairs this iPad from every device.")
                }
            }
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
            }
            .confirmationDialog("Leave the group?", isPresented: $confirmLeave, titleVisibility: .visible) {
                Button("Leave Group", role: .destructive) {
                    appState.leave()
                    dismiss()
                }
            }
        }
    }
}
