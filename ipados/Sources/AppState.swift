import SwiftUI
import UIKit
import UserNotifications

/// Where the main window is showing.
enum AppSection: String, Hashable, CaseIterable {
    case inbox, send, files, devices
}

/// Where a send goes: one device, or every device in the group.
enum SendTarget: Hashable {
    case all
    case device(String)
}

/// A downloaded file waiting for the user to pick where it goes (Files,
/// another app…) via the share sheet, or to be previewed.
struct LocalFile: Identifiable {
    let url: URL
    var id: URL { url }
}

/// App-wide state for the iPad, a trimmed counterpart of the macOS AppState
/// (same names, so views shared with the Mac compile against it). An iPad
/// only sends, receives and drives Macs: it doesn't run commands, share its
/// folders or the mouse, and iOS suspends it in the background, so it
/// catches up whenever it comes back to the foreground.
@MainActor
final class AppState: ObservableObject {

    @Published var pairing: PairingConfig?
    @Published private(set) var me: PeerDevice?
    @Published private(set) var devices: [PeerDevice] = []
    @Published private(set) var isConnected = false
    @Published var inbox: [ItemMeta] = []
    @Published var isRefreshing = false
    @Published var errorMessage: String?
    @Published var statusMessage: String?

    @Published var section: AppSection? = .inbox
    @Published var isAddDevicePresented = false
    @Published var isSettingsPresented = false
    /// The device shown in the Files section.
    @Published var browsingDeviceID: String?
    /// Quick Look of a received or remote file.
    @Published var previewURL: URL?
    /// Share sheet for "Save" (Save to Files, AirDrop, other apps).
    @Published var exportFiles: [LocalFile] = []

    @Published var clipboardSyncEnabled: Bool {
        didSet {
            defaults.set(clipboardSyncEnabled, forKey: Keys.clipboardSync)
            clipboardSync.isEnabled = clipboardSyncEnabled
        }
    }
    @Published var clipboardSyncImages: Bool {
        didSet {
            defaults.set(clipboardSyncImages, forKey: Keys.clipboardImages)
            clipboardSync.syncImages = clipboardSyncImages
        }
    }
    @Published var notificationsEnabled: Bool {
        didSet { defaults.set(notificationsEnabled, forKey: Keys.notifications) }
    }

    let apiClient = RelayAPIClient()

    private let defaults = UserDefaults.standard
    private let pairingStore = PairingStore()
    private let syncController = RelaySyncController()
    private let clipboardSync = PadClipboardSync()
    private var knownItemIDs: Set<String>?
    private var statusClearTask: Task<Void, Never>?
    private var isActive = true

    private enum Keys {
        static let clipboardSync = "clipboardSync.enabled"
        static let clipboardImages = "clipboardSync.images"
        static let notifications = "notifications.enabled"
    }

    init() {
        clipboardSyncEnabled = defaults.object(forKey: Keys.clipboardSync) as? Bool ?? true
        clipboardSyncImages = defaults.object(forKey: Keys.clipboardImages) as? Bool ?? true
        notificationsEnabled = defaults.object(forKey: Keys.notifications) as? Bool ?? true
        clipboardSync.isEnabled = clipboardSyncEnabled
        clipboardSync.syncImages = clipboardSyncImages

        syncController.onNewItem = { [weak self] in self?.refreshInbox() }
        syncController.onDevicesChanged = { [weak self] in self?.refreshDevices() }
        syncController.onFSRequest = { [weak self] event in
            // Nothing on an iPad is shared: answer so the asker sees an empty
            // share (or "not supported" for commands) instead of a timeout.
            guard let self, let pairing = self.pairing else { return }
            let apiClient = self.apiClient
            Task.detached { await FileShareResponder.handle(event, folders: [], config: pairing, apiClient: apiClient) }
        }
        syncController.onConnectionChange = { [weak self] connected in
            guard let self, self.isConnected != connected else { return }
            self.isConnected = connected
            if connected {
                self.refreshInbox()
                self.refreshDevices()
            }
        }

        pairing = pairingStore.load()
        if let pairing { start(pairing) }
    }

    // MARK: - Lifecycle

    func scenePhaseChanged(to phase: ScenePhase) {
        switch phase {
        case .active:
            let wasInBackground = !isActive
            isActive = true
            guard let pairing else { return }
            // Inactive (Stage Manager, app switcher) can also cost the socket.
            if wasInBackground || !isConnected {
                syncController.connect(pairing, apiClient: apiClient)
            }
            clipboardSync.becameActive()
            refreshInbox()
            refreshDevices()
        case .background:
            isActive = false
        default:
            break
        }
    }

    /// `idroid://pair?relay=…&code=…`: the Mac's pairing QR code, scanned
    /// with the iPad's camera.
    func handle(_ url: URL) {
        guard url.scheme == "idroid", url.host == "pair",
              let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems,
              let relay = items.first(where: { $0.name == "relay" })?.value,
              let code = items.first(where: { $0.name == "code" })?.value else { return }
        Task {
            do {
                let claim = try await apiClient.claimPairing(
                    relayBaseURL: pairing?.relayBaseURL ?? relay, code: code,
                    name: me?.name ?? Platform.deviceName, token: pairing?.deviceToken
                )
                if pairing == nil {
                    savePairing(PairingConfig(relayBaseURL: relay, deviceToken: claim.device.token))
                } else {
                    refreshDevices()
                }
                showStatus("Paired")
            } catch RelayError.http(410) {
                errorMessage = "That code is wrong or expired — generate a new one."
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    // MARK: - Pairing and devices

    var thisDeviceName: String { me?.name ?? Platform.deviceName }

    func savePairing(_ config: PairingConfig) {
        pairingStore.save(config)
        pairing = config
        errorMessage = nil
        start(config)
    }

    private func start(_ config: PairingConfig) {
        refreshInbox()
        refreshDevices()
        syncController.connect(config, apiClient: apiClient)
        clipboardSync.start(config, apiClient: apiClient)
    }

    func refreshDevices() {
        Task { await loadDevices() }
    }

    private func loadDevices() async {
        guard let pairing else { return }
        do {
            let response = try await apiClient.listDevices(pairing)
            me = response.me
            devices = response.devices
            probeControllable()
        } catch RelayError.http(401) {
            forgetPairing()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    /// Devices that answer remote commands (Macs running Idroid); only those
    /// get Terminal/Copilot/VS Code/SSH.
    @Published private(set) var controllableIDs: Set<String> = []
    private var probedIDs: Set<String> = []

    private func probeControllable() {
        guard let pairing else { return }
        for device in devices where device.online && !probedIDs.contains(device.id) {
            probedIDs.insert(device.id)
            Task {
                if (try? await apiClient.commandCatalog(pairing, deviceID: device.id)) != nil {
                    controllableIDs.insert(device.id)
                } else {
                    probedIDs.remove(device.id)
                }
            }
        }
    }

    func isControllable(_ device: PeerDevice) -> Bool { controllableIDs.contains(device.id) }

    func deviceName(for id: String) -> String {
        devices.first { $0.id == id }?.name ?? "Unknown device"
    }

    func removeDevice(_ device: PeerDevice) {
        guard let pairing else { return }
        Task {
            do {
                try await apiClient.removeDevice(pairing, deviceID: device.id)
                showStatus("Removed \(device.name)")
                refreshDevices()
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    /// Unpairs this iPad from every device and returns to the pairing screen.
    func leave() {
        guard let pairing else { return }
        Task {
            if let id = me?.id {
                try? await apiClient.removeDevice(pairing, deviceID: id)
            }
            forgetPairing()
        }
    }

    func forgetPairing() {
        pairingStore.clear()
        syncController.disconnect()
        clipboardSync.stop()
        pairing = nil
        me = nil
        devices = []
        inbox = []
        knownItemIDs = nil
        isConnected = false
    }

    // MARK: - Inbox

    func refreshInbox() {
        guard let pairing else { return }
        isRefreshing = true
        Task {
            do {
                let items = try await apiClient.listInbox(pairing)
                let visible = items.filter { $0.kind != ItemKind.clipboard }
                    .sorted { $0.createdAt > $1.createdAt }
                notifyArrivals(visible)
                inbox = visible
                isRefreshing = false
                let clipboardItems = items.filter { $0.kind == ItemKind.clipboard }
                if !clipboardItems.isEmpty {
                    await applyIncomingClipboardItems(clipboardItems, pairing: pairing)
                }
            } catch {
                errorMessage = error.localizedDescription
                isRefreshing = false
            }
        }
    }

    private func applyIncomingClipboardItems(_ items: [ItemMeta], pairing: PairingConfig) async {
        for item in items {
            do {
                let result = try await apiClient.downloadItem(pairing, itemID: item.id)
                let data = try Data(contentsOf: result.fileURL)
                try? FileManager.default.removeItem(at: result.fileURL)
                clipboardSync.applyRemoteContent(data, contentType: item.contentType)
                try await apiClient.deleteItem(pairing, itemID: item.id)
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    func deleteItem(_ item: ItemMeta) {
        guard let pairing else { return }
        inbox.removeAll { $0.id == item.id }
        Task {
            do {
                try await apiClient.deleteItem(pairing, itemID: item.id)
            } catch {
                errorMessage = error.localizedDescription
                refreshInbox()
            }
        }
    }

    func clearInbox() {
        for item in inbox { deleteItem(item) }
    }

    /// Downloads into a folder named after the file, so the share sheet and
    /// Quick Look show the real filename.
    private func fetch(_ item: ItemMeta) async throws -> URL {
        guard let pairing else { throw RelayError.invalidResponse }
        let result = try await apiClient.downloadItem(pairing, itemID: item.id)
        return try Self.place(result.fileURL, named: result.filename ?? item.filename ?? "idroid-\(item.id)")
    }

    func open(_ item: ItemMeta) {
        Task {
            do { previewURL = try await fetch(item) } catch { errorMessage = error.localizedDescription }
        }
    }

    /// Opens the share sheet, where "Save to Files" is the iPad's "Save As…".
    func save(_ items: [ItemMeta]) {
        guard !items.isEmpty else { return }
        Task {
            do {
                var files: [LocalFile] = []
                for item in items { files.append(LocalFile(url: try await fetch(item))) }
                exportFiles = files
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    func copyToClipboard(_ item: ItemMeta) {
        guard let pairing else { return }
        Task {
            do {
                let result = try await apiClient.downloadItem(pairing, itemID: item.id)
                let data = try Data(contentsOf: result.fileURL)
                try? FileManager.default.removeItem(at: result.fileURL)
                clipboardSync.applyRemoteContent(data, contentType: item.contentType)
                showStatus("Copied to clipboard")
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    // MARK: - Remote browsing (ADR-0004)

    func browse(_ device: PeerDevice) {
        browsingDeviceID = device.id
        section = .files
    }

    func listRemote(deviceID: String, path: String) async throws -> [FSEntry] {
        guard let pairing else { return [] }
        return try await apiClient.listRemote(pairing, deviceID: deviceID, path: path)
    }

    private func fetchRemote(_ entry: FSEntry, deviceID: String) async throws -> URL {
        guard let pairing else { throw RelayError.invalidResponse }
        let tempURL = try await apiClient.downloadRemote(pairing, deviceID: deviceID, path: entry.path)
        return try Self.place(tempURL, named: entry.name)
    }

    func openRemote(_ entry: FSEntry, deviceID: String) {
        Task {
            do { previewURL = try await fetchRemote(entry, deviceID: deviceID) } catch { errorMessage = error.localizedDescription }
        }
    }

    func saveRemote(_ entries: [FSEntry], deviceID: String) {
        guard !entries.isEmpty else { return }
        Task {
            do {
                var files: [LocalFile] = []
                for entry in entries { files.append(LocalFile(url: try await fetchRemote(entry, deviceID: deviceID))) }
                exportFiles = files
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    /// Uploads local files into `folder` on another device.
    func uploadRemote(_ urls: [URL], deviceID: String, folder: String) async {
        guard let pairing, !urls.isEmpty else { return }
        var uploaded = 0
        for url in urls {
            let target = (folder == "/" ? "" : folder) + "/" + url.lastPathComponent
            do {
                _ = try await apiClient.uploadRemote(pairing, deviceID: deviceID, path: target, fileURL: url)
                uploaded += 1
            } catch {
                errorMessage = "Couldn't copy \(url.lastPathComponent): \(error.localizedDescription)"
                return
            }
        }
        let what = uploaded == 1 ? urls[0].lastPathComponent : "\(uploaded) files"
        let folderName = folder.split(separator: "/").last.map(String.init) ?? folder
        showStatus("Copied \(what) to \(folderName) on \(deviceName(for: deviceID))")
    }

    // MARK: - Sending

    private func recipients(_ target: SendTarget) -> [PeerDevice] {
        switch target {
        case .all: return devices
        case .device(let id): return devices.filter { $0.id == id }
        }
    }

    private func targetName(_ target: SendTarget) -> String {
        switch target {
        case .all: return devices.count == 1 ? devices[0].name : "all devices"
        case .device(let id): return deviceName(for: id)
        }
    }

    func sendText(_ text: String, to target: SendTarget) {
        guard let pairing, !text.isEmpty else { return }
        let peers = recipients(target)
        guard !peers.isEmpty else { errorMessage = "No device to send to — add one first"; return }
        Task {
            do {
                for peer in peers {
                    _ = try await apiClient.uploadText(pairing, to: peer.id, kind: ItemKind.text, text: text)
                }
                showStatus("Sent to \(targetName(target))")
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    /// `urls` must be readable without security scope (see `LocalCopies`).
    func sendFiles(_ urls: [URL], to target: SendTarget) {
        guard let pairing, !urls.isEmpty else { return }
        let peers = recipients(target)
        guard !peers.isEmpty else { errorMessage = "No device to send to — add one first"; return }
        showStatus(urls.count == 1 ? "Sending \(urls[0].lastPathComponent)…" : "Sending \(urls.count) files…")
        Task {
            do {
                for url in urls {
                    for peer in peers {
                        _ = try await apiClient.uploadFile(pairing, to: peer.id, fileURL: url)
                    }
                }
                let what = urls.count == 1 ? urls[0].lastPathComponent : "\(urls.count) files"
                showStatus("Sent \(what) to \(targetName(target))")
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    /// Sends whatever is on the iPad's clipboard right now.
    func sendClipboard(to target: SendTarget) {
        guard let pairing else { return }
        guard let (data, contentType) = clipboardSync.currentPayload() else {
            errorMessage = "Nothing on the clipboard that can be sent"
            return
        }
        let peers = recipients(target)
        Task {
            do {
                for peer in peers {
                    _ = try await PadClipboardSync.upload(data, contentType: contentType, to: peer.id, config: pairing, apiClient: apiClient)
                }
                showStatus("Clipboard sent to \(targetName(target))")
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    // MARK: - Status and notifications

    func showStatus(_ message: String) {
        errorMessage = nil
        statusMessage = message
        statusClearTask?.cancel()
        statusClearTask = Task {
            try? await Task.sleep(nanoseconds: 4_000_000_000)
            if !Task.isCancelled { statusMessage = nil }
        }
    }

    /// Only while in the background (the few seconds iOS allows): in the
    /// foreground the inbox itself shows what arrived.
    private func notifyArrivals(_ items: [ItemMeta]) {
        let ids = Set(items.map(\.id))
        defer { knownItemIDs = ids }
        guard let known = knownItemIDs, notificationsEnabled, !isActive else { return }
        for item in items where !known.contains(item.id) {
            let content = UNMutableNotificationContent()
            content.title = deviceName(for: item.senderID)
            content.body = item.kind == ItemKind.text ? "Sent you text" : "Sent \(item.filename ?? "a file")"
            content.sound = .default
            UNUserNotificationCenter.current().add(
                UNNotificationRequest(identifier: item.id, content: content, trigger: nil)
            )
        }
    }

    /// Moves a download to tmp/Idroid/<uuid>/<name>.
    private static func place(_ file: URL, named name: String) throws -> URL {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("Idroid", isDirectory: true)
            .appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let destination = dir.appendingPathComponent(name)
        try FileManager.default.moveItem(at: file, to: destination)
        return destination
    }
}
