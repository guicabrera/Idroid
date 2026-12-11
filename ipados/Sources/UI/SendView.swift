import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

/// Send files, photos, text/links, or the clipboard to one device or all of them.
struct SendView: View {
    @EnvironmentObject var appState: AppState
    @State private var target: SendTarget = .all
    @State private var text = ""
    @State private var dropTargeted = false
    @State private var isImporting = false
    @State private var photos: [PhotosPickerItem] = []
    @FocusState private var editorFocused: Bool

    var body: some View {
        Group {
            if appState.devices.isEmpty {
                NoDevicesView()
            } else {
                ScrollView {
                    VStack(alignment: .leading, spacing: 24) {
                        destinationPicker
                        dropZone
                        composer
                    }
                    .padding(24)
                    .frame(maxWidth: 680)
                    .frame(maxWidth: .infinity)
                }
                .scrollDismissesKeyboard(.interactively)
            }
        }
        .navigationTitle("Send")
        .onAppear(perform: fixTarget)
        .onChange(of: appState.devices) { fixTarget() }
        .fileImporter(isPresented: $isImporting, allowedContentTypes: [.item], allowsMultipleSelection: true) { result in
            guard case .success(let urls) = result else { return }
            appState.sendFiles(LocalCopies.make(urls), to: target)
        }
        .onChange(of: photos) {
            guard !photos.isEmpty else { return }
            let picked = photos
            photos = []
            Task {
                let urls = await LocalCopies.make(picked)
                appState.sendFiles(urls, to: target)
            }
        }
    }

    private var destinationPicker: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Send to").font(.headline)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    if appState.devices.count > 1 {
                        chip("All devices", symbol: "square.grid.2x2", online: nil, value: .all)
                    }
                    ForEach(appState.devices) { device in
                        chip(device.name, symbol: device.symbolName, online: device.online, value: .device(device.id))
                    }
                }
            }
        }
    }

    private func chip(_ title: String, symbol: String, online: Bool?, value: SendTarget) -> some View {
        let selected = target == value
        return Button {
            target = value
        } label: {
            HStack(spacing: 6) {
                Image(systemName: symbol)
                Text(title)
                if let online { OnlineDot(online: online) }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 9)
            .background(selected ? Color.idroidIndigo : Color.secondary.opacity(0.12), in: Capsule())
            .foregroundStyle(selected ? Color.white : Color.primary)
        }
        .buttonStyle(.plain)
    }

    private var dropZone: some View {
        VStack(spacing: 14) {
            Image(systemName: "arrow.down.doc")
                .font(.system(size: 36, weight: .light))
                .foregroundStyle(dropTargeted ? Color.idroidIndigo : .secondary)
            Text("Drag files here").font(.title3.weight(.medium))
            HStack(spacing: 12) {
                Button { isImporting = true } label: {
                    Label("Files…", systemImage: "folder")
                }
                PhotosPicker(selection: $photos, matching: .any(of: [.images, .videos])) {
                    Label("Photos…", systemImage: "photo.on.rectangle")
                }
            }
            .buttonStyle(.bordered)
        }
        .frame(maxWidth: .infinity)
        .frame(height: 200)
        .background(
            RoundedRectangle(cornerRadius: 16)
                .fill(dropTargeted ? Color.idroidIndigo.opacity(0.08) : Color.secondary.opacity(0.05))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 16)
                .strokeBorder(style: StrokeStyle(lineWidth: 2, dash: [7, 5]))
                .foregroundStyle(dropTargeted ? Color.idroidIndigo : Color.secondary.opacity(0.4))
        )
        .onDrop(of: [.item], isTargeted: $dropTargeted) { providers in
            Task {
                let urls = await LocalCopies.make(providers)
                appState.sendFiles(urls, to: target)
            }
            return true
        }
    }

    private var composer: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Text or link").font(.headline)
            TextEditor(text: $text)
                .focused($editorFocused)
                .font(.body)
                .scrollContentBackground(.hidden)
                .padding(8)
                .frame(minHeight: 110, maxHeight: 200)
                .background(Color.secondary.opacity(0.08), in: RoundedRectangle(cornerRadius: 12))
                .overlay(alignment: .topLeading) {
                    if text.isEmpty {
                        Text("Type or paste something to send…")
                            .foregroundStyle(.tertiary)
                            .padding(.horizontal, 13)
                            .padding(.vertical, 16)
                            .allowsHitTesting(false)
                    }
                }
            HStack {
                Button {
                    appState.sendClipboard(to: target)
                } label: {
                    Label("Send Clipboard", systemImage: "doc.on.clipboard")
                }
                .buttonStyle(.bordered)
                Spacer()
                Button {
                    appState.sendText(text, to: target)
                    text = ""
                    editorFocused = false
                } label: {
                    Label("Send", systemImage: "paperplane.fill")
                }
                .buttonStyle(.borderedProminent)
                .keyboardShortcut(.return, modifiers: .command)
                .disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
        }
    }

    private func fixTarget() {
        if case .device(let id) = target, appState.devices.contains(where: { $0.id == id }) { return }
        target = appState.devices.count == 1 ? .device(appState.devices[0].id) : .all
    }
}

struct NoDevicesView: View {
    @EnvironmentObject var appState: AppState

    var body: some View {
        ContentUnavailableView {
            Label("No devices yet", systemImage: "laptopcomputer.and.iphone")
        } description: {
            Text("Pair your phone, a Mac or another iPad to start sharing.")
        } actions: {
            Button("Add Device…") { appState.isAddDevicePresented = true }
                .buttonStyle(.borderedProminent)
        }
    }
}
