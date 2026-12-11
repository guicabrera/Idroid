import SwiftUI

/// Browses the folders another device shares (ADR-0004), live through the
/// relay while that device is online. Each folder is a pushed screen, so the
/// back button and swipe-back walk up the tree.
struct FilesView: View {
    @EnvironmentObject var appState: AppState

    private var device: PeerDevice? {
        appState.devices.first { $0.id == appState.browsingDeviceID }
    }

    var body: some View {
        Group {
            if appState.devices.isEmpty {
                ContentUnavailableView("No devices", systemImage: "laptopcomputer.and.iphone", description: Text("Pair a device to browse its files."))
            } else if let device, !device.online {
                ContentUnavailableView("\(device.name) is offline", systemImage: "wifi.slash", description: Text("Open Idroid on it to browse its files."))
            } else if let device {
                FolderView(device: device, path: "/")
                    .id(device.id)
            }
        }
        .navigationTitle(device?.name ?? "Files")
        .navigationDestination(for: FolderRoute.self) { route in
            if let device = appState.devices.first(where: { $0.id == route.deviceID }) {
                FolderView(device: device, path: route.path)
            }
        }
        .toolbar {
            ToolbarItem(placement: .topBarLeading) {
                Picker("Device", selection: $appState.browsingDeviceID) {
                    ForEach(appState.devices) { device in
                        Text(device.name + (device.online ? "" : " (offline)")).tag(Optional(device.id))
                    }
                }
                .pickerStyle(.menu)
            }
        }
        .onAppear(perform: pickDefaultDevice)
        .onChange(of: appState.devices) { pickDefaultDevice() }
    }

    private func pickDefaultDevice() {
        if device == nil {
            appState.browsingDeviceID = appState.devices.first { $0.online }?.id ?? appState.devices.first?.id
        }
    }
}

struct FolderRoute: Hashable {
    let deviceID: String
    let path: String
}

private struct FolderView: View {
    @EnvironmentObject var appState: AppState
    let device: PeerDevice
    let path: String

    @State private var entries: [FSEntry]?
    @State private var loadError: String?
    @State private var isMissing = false
    @State private var isImporting = false
    @State private var isDropTargeted = false
    @State private var uploadingCount = 0

    private var title: String {
        path == "/" ? device.name : (path.split(separator: "/").last.map(String.init) ?? path)
    }

    /// Files can be copied into any folder inside a share, not the list of shares itself.
    private var canUpload: Bool { path != "/" && !isMissing && entries != nil }

    private var sorted: [FSEntry] {
        let all = entries ?? []
        let byName: (FSEntry, FSEntry) -> Bool = { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
        return all.filter(\.isDir).sorted(by: byName) + all.filter { !$0.isDir }.sorted(by: byName)
    }

    var body: some View {
        content
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .task { await load() }
            .refreshable { await load() }
            .toolbar {
                ToolbarItemGroup(placement: .primaryAction) {
                    if uploadingCount > 0 { ProgressView() }
                    Button { isImporting = true } label: {
                        Label("Copy Files Here", systemImage: "square.and.arrow.down.on.square")
                    }
                    .disabled(!canUpload)
                }
            }
            .fileImporter(isPresented: $isImporting, allowedContentTypes: [.item], allowsMultipleSelection: true) { result in
                guard case .success(let urls) = result else { return }
                upload(LocalCopies.make(urls))
            }
            .onDrop(of: [.item], isTargeted: $isDropTargeted) { providers in
                guard canUpload else { return false }
                Task { upload(await LocalCopies.make(providers)) }
                return true
            }
            .overlay {
                if isDropTargeted && canUpload {
                    RoundedRectangle(cornerRadius: 12)
                        .strokeBorder(Color.idroidIndigo, style: StrokeStyle(lineWidth: 2, dash: [7, 5]))
                        .padding(8)
                        .allowsHitTesting(false)
                }
            }
    }

    @ViewBuilder
    private var content: some View {
        if isMissing {
            ContentUnavailableView("Folder not available", systemImage: "folder.badge.questionmark",
                                   description: Text("It may have been moved, deleted or is no longer shared on \(device.name)."))
        } else if let loadError, entries == nil {
            ContentUnavailableView {
                Label("Couldn't load this folder", systemImage: "exclamationmark.triangle")
            } description: {
                Text(loadError)
            } actions: {
                Button("Try Again") { Task { await load() } }
            }
        } else if let entries, entries.isEmpty {
            if path == "/" {
                ContentUnavailableView("Nothing shared", systemImage: "folder.badge.questionmark",
                                       description: Text("On \(device.name), open Idroid and add a folder under Shared folders."))
            } else {
                ContentUnavailableView("Empty folder", systemImage: "folder")
            }
        } else if entries == nil {
            ProgressView()
        } else {
            List(sorted) { entry in
                row(entry)
            }
        }
    }

    @ViewBuilder
    private func row(_ entry: FSEntry) -> some View {
        if entry.isDir {
            NavigationLink(value: FolderRoute(deviceID: device.id, path: entry.path)) {
                label(entry)
            }
        } else {
            Button { appState.openRemote(entry, deviceID: device.id) } label: {
                label(entry)
            }
            .contextMenu {
                Button { appState.openRemote(entry, deviceID: device.id) } label: { Label("Open", systemImage: "eye") }
                Button { appState.saveRemote([entry], deviceID: device.id) } label: { Label("Save or Share…", systemImage: "square.and.arrow.up") }
            }
            .swipeActions {
                Button { appState.saveRemote([entry], deviceID: device.id) } label: { Label("Save", systemImage: "square.and.arrow.up") }
                    .tint(.idroidIndigo)
            }
        }
    }

    private func label(_ entry: FSEntry) -> some View {
        HStack(spacing: 12) {
            Image(systemName: entry.symbolName)
                .font(.title3)
                .foregroundStyle(entry.isDir ? Color.idroidIndigo : .secondary)
                .frame(width: 32)
            VStack(alignment: .leading, spacing: 2) {
                Text(entry.name).foregroundStyle(.primary).lineLimit(1).truncationMode(.middle)
                if !entry.isDir {
                    Text(details(entry)).font(.caption).foregroundStyle(.secondary)
                }
            }
        }
    }

    private func details(_ entry: FSEntry) -> String {
        var parts = [ByteCountFormatter.string(fromByteCount: entry.size, countStyle: .file)]
        if let date = entry.modifiedDate { parts.append(date.formatted(date: .abbreviated, time: .shortened)) }
        return parts.joined(separator: " · ")
    }

    private func load() async {
        do {
            entries = try await appState.listRemote(deviceID: device.id, path: path)
            loadError = nil
            isMissing = false
        } catch {
            guard !Task.isCancelled else { return }
            if case RelayError.http(404) = error, path != "/" {
                isMissing = true
            } else {
                loadError = Self.describe(error)
                if entries != nil { appState.errorMessage = loadError }
            }
        }
    }

    private func upload(_ urls: [URL]) {
        guard !urls.isEmpty else { return }
        uploadingCount += urls.count
        Task {
            await appState.uploadRemote(urls, deviceID: device.id, folder: path)
            uploadingCount -= urls.count
            await load()
        }
    }

    private static func describe(_ error: Error) -> String {
        switch error {
        case RelayError.http(503): return "The device went offline."
        case RelayError.http(504): return "The device didn't answer. Make sure Idroid is running on it."
        default: return error.localizedDescription
        }
    }
}
