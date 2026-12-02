import AppKit
import Combine
import Foundation
import ServiceManagement
import UserNotifications

/// Where the main window is showing; lives here (not in a view) so the menu
/// bar can jump straight to a section.
enum AppSection: String, Hashable, CaseIterable {
    case inbox, send, files, devices
}

/// Where a send goes: one device, or every device in the group.
enum SendTarget: Hashable {
    case all
    case device(String)
}

/// App-wide state, the macOS counterpart to IdroidViewModel.kt. Owns the
/// API client, the pairing store, and the always-on sync controllers.
@MainActor
final class AppState: ObservableObject {

    /// The relay config in use right now: the saved one, or the same token
    /// pointed at a fallback relay while the primary is down (ADR-0012).
    @Published var pairing: PairingConfig?
    /// What's saved in the Keychain (where this Mac was paired).
    private var homePairing: PairingConfig?
    private let failover = RelayFailover()
    @Published private(set) var isOnFallbackRelay = false
    @Published private(set) var me: PeerDevice?
    @Published private(set) var devices: [PeerDevice] = []
    @Published private(set) var isConnected = false
    @Published var inbox: [ItemMeta] = []
    @Published var isRefreshing = false
    @Published var errorMessage: String?
    @Published var statusMessage: String?
    @Published private(set) var saveLocation: SaveLocation
    /// Folders on this Mac that paired devices can browse (ADR-0004).
    @Published private(set) var sharedFolders: [SharedFolder]
    /// Named commands paired devices may run (ADR-0005).
    @Published var commandActions: [CommandAction] {
        didSet { commandStore.saveActions(commandActions) }
    }
    /// Lets paired devices run any command and complete paths; off by default.
    @Published var terminalEnabled: Bool {
        didSet { commandStore.terminalEnabled = terminalEnabled }
    }

    @Published var section: AppSection = .inbox
    @Published var isAddDevicePresented = false
    /// The device shown in the Files section.
    @Published var browsingDeviceID: String?

    @Published var clipboardSyncEnabled: Bool {
        didSet {
            defaults.set(clipboardSyncEnabled, forKey: Keys.clipboardSync)
            clipboardSyncController.isEnabled = clipboardSyncEnabled
        }
    }
    @Published var clipboardSyncImages: Bool {
        didSet {
            defaults.set(clipboardSyncImages, forKey: Keys.clipboardImages)
            clipboardSyncController.syncImages = clipboardSyncImages
        }
    }
    // Shared mouse and keyboard (ADR-0008).
    @Published var inputShareEnabled: Bool {
        didSet { defaults.set(inputShareEnabled, forKey: Keys.inputShare); applyInputShare() }
    }
    @Published var inputShareDeviceID: String? {
        didSet { defaults.set(inputShareDeviceID, forKey: Keys.inputShareDevice); applyInputShare() }
    }
    @Published var inputShareEdge: InputShareController.Edge {
        didSet { defaults.set(inputShareEdge.rawValue, forKey: Keys.inputShareEdge); applyInputShare() }
    }
    @Published var inputShareSpeed: Double {
        didSet { defaults.set(inputShareSpeed, forKey: Keys.inputShareSpeed); inputShareController.speed = inputShareSpeed }
    }
    @Published private(set) var inputShareStatus: InputShareController.Status = .off
    @Published private(set) var isMirroring = false

    /// Screen mirror (ADR-0009): needs the input pipe up (Settings → Mouse on, phone ready).
    func toggleMirror() {
        if isMirroring {
            inputShareController.stopMirror()
            isMirroring = false
            return
        }
        guard inputShareEnabled, inputShareStatus == .ready || inputShareStatus == .controlling else {
            Self.alert("Não dá para espelhar ainda",
                       "Ligue Ajustes → Mouse, escolha o celular e espere o status \"Pronto\". No celular, o serviço \"Idroid: mouse e teclado do Mac\" precisa estar ativo em Acessibilidade.")
            return
        }
        inputShareController.mirrorTitle = devices.first { $0.id == inputShareDeviceID }?.name ?? "Celular"
        inputShareController.startMirror()
    }

    private var pendingMirror = false

    /// One click from the device card: picks the phone, turns the input pipe
    /// on if needed, and mirrors as soon as the phone is ready.
    func mirror(_ device: PeerDevice) {
        if isMirroring && inputShareDeviceID == device.id { toggleMirror(); return }
        if inputShareDeviceID != device.id { inputShareDeviceID = device.id }
        if !inputShareEnabled { inputShareEnabled = true }
        if inputShareStatus == .ready || inputShareStatus == .controlling {
            toggleMirror()
        } else if inputShareStatus == .noPermission {
            Self.alert("Falta uma permissão no Mac",
                       "O Idroid precisa de Acessibilidade para controlar o celular. Ative-o na lista que vai abrir e tente de novo.")
            InputShareController.requestPermission()
        } else {
            pendingMirror = true
            DispatchQueue.main.asyncAfter(deadline: .now() + 20) { [weak self] in
                guard let self, self.pendingMirror else { return }
                self.pendingMirror = false
                Self.alert("O celular não respondeu",
                           "Confira no celular: app do Idroid conectado e o serviço \"Idroid: mouse e teclado do Mac\" ativo em Acessibilidade.")
            }
            statusMessage = "Conectando ao \(device.name)… (o serviço de acessibilidade do Idroid precisa estar ativo no celular)"
        }
    }

    func toggleInputShare(_ device: PeerDevice) {
        if inputShareEnabled && inputShareDeviceID == device.id {
            inputShareEnabled = false
        } else {
            inputShareDeviceID = device.id
            inputShareEnabled = true
        }
    }

    var inputShareStatusText: String {
        switch inputShareStatus {
        case .off: return "Desligado"
        case .noPermission: return "Falta a permissão de Acessibilidade no Mac"
        case .connecting: return "Esperando o celular (serviço de acessibilidade do Idroid ligado?)"
        case .ready: return "Pronto: empurre o ponteiro pela borda \(inputShareEdge == .right ? "direita" : "esquerda") ou espelhe a tela"
        case .controlling: return "Controlando o celular (⌘⎋ volta)"
        }
    }

    static func alert(_ title: String, _ text: String) {
        let alert = NSAlert()
        alert.messageText = title
        alert.informativeText = text
        NSApp.activate(ignoringOtherApps: true)
        alert.runModal()
    }
    private let inputShareController = InputShareController()

    func applyInputShare() {
        inputShareController.configure(
            enabled: inputShareEnabled, deviceID: inputShareDeviceID, edge: inputShareEdge,
            config: pairing, apiClient: apiClient
        )
    }

    @Published var notificationsEnabled: Bool {
        didSet { defaults.set(notificationsEnabled, forKey: Keys.notifications) }
    }

    let apiClient = RelayAPIClient()

    private let defaults = UserDefaults.standard
    private let pairingStore = PairingStore()
    private let saveLocationStore = SaveLocationStore()
    private let sharedFoldersStore = SharedFoldersStore()
    private let commandStore = CommandStore()
    private let syncController = RelaySyncController()
    private let clipboardSyncController = ClipboardSyncController()
    /// Inbox ids already seen, so only genuinely new arrivals notify.
    private var knownItemIDs: Set<String>?
    private var statusClearTask: Task<Void, Never>?

    private enum Keys {
        static let clipboardSync = "clipboardSync.enabled"
        static let clipboardImages = "clipboardSync.images"
        static let notifications = "notifications.enabled"
        static let inputShare = "inputShare.enabled"
        static let inputShareDevice = "inputShare.device"
        static let inputShareEdge = "inputShare.edge"
        static let inputShareSpeed = "inputShare.speed"
    }

    init() {
        saveLocation = saveLocationStore.load()
        sharedFolders = sharedFoldersStore.load()
        commandActions = commandStore.loadActions()
        terminalEnabled = commandStore.terminalEnabled
        clipboardSyncEnabled = defaults.object(forKey: Keys.clipboardSync) as? Bool ?? true
        clipboardSyncImages = defaults.object(forKey: Keys.clipboardImages) as? Bool ?? true
        notificationsEnabled = defaults.object(forKey: Keys.notifications) as? Bool ?? true
        inputShareEnabled = defaults.bool(forKey: Keys.inputShare)
        inputShareDeviceID = defaults.string(forKey: Keys.inputShareDevice)
        inputShareEdge = InputShareController.Edge(rawValue: defaults.string(forKey: Keys.inputShareEdge) ?? "") ?? .right
        inputShareSpeed = defaults.object(forKey: Keys.inputShareSpeed) as? Double ?? 1.0
        inputShareController.speed = inputShareSpeed
        inputShareController.onMirrorChange = { [weak self] on in self?.isMirroring = on }
        inputShareController.onMirrorStopped = {
            Self.alert("Espelhamento encerrado", "O celular parou a captura ou a gravação de tela foi recusada.")
        }
        inputShareController.onStatusChange = { [weak self] status in
            guard let self else { return }
            self.inputShareStatus = status
            if status == .ready, self.pendingMirror {
                self.pendingMirror = false
                self.toggleMirror()
            } else if status == .noPermission, self.pendingMirror {
                self.pendingMirror = false
                InputShareController.requestPermission()
            }
        }
        clipboardSyncController.isEnabled = clipboardSyncEnabled
        clipboardSyncController.syncImages = clipboardSyncImages

        syncController.onNewItem = { [weak self] in self?.refreshInbox() }
        syncController.onDevicesChanged = { [weak self] in self?.refreshDevices() }
        syncController.onFSRequest = { [weak self] event in
            guard let self, let pairing = self.pairing else { return }
            let folders = self.sharedFolders
            let apiClient = self.apiClient
            if ["commands", "exec", "complete"].contains(event.op ?? "") {
                let actions = self.commandActions
                let terminal = self.terminalEnabled
                let sender = event.senderID.map(self.deviceName(for:)) ?? "Unknown device"
                Task.detached {
                    await CommandResponder.handle(event, actions: actions, terminalEnabled: terminal, deviceName: sender, config: pairing, apiClient: apiClient)
                }
                return
            }
            Task.detached {
                await FileShareResponder.handle(event, folders: folders, config: pairing, apiClient: apiClient)
            }
        }
        syncController.onUsePrimary = { [weak self] in self?.failover.check() }
        failover.onSwitch = { [weak self] relay in self?.useRelay(relay) }
        syncController.onConnectionChange = { [weak self] connected in
            guard let self, self.isConnected != connected else { return }
            self.isConnected = connected
            if !connected { self.failover.check() }
            // Catch up on anything that arrived (and on online/offline
            // changes) while the connection was down.
            if connected {
                self.refreshInbox()
                self.refreshDevices()
            }
        }

        homePairing = pairingStore.load()
        pairing = homePairing
        if let pairing {
            start(pairing)
            failover.start(home: pairing.relayBaseURL, relays: pairing.relays ?? [])
        }

        NotificationCenter.default.addObserver(forName: ShareHandoff.requested, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.receiveShare() }
        }
        // Launched by the Share menu: the URL may have arrived before this observer existed.
        receiveShare()
    }

    // MARK: - Pairing and devices

    var thisDeviceName: String { me?.name ?? Host.current().localizedName ?? "Mac" }

    func savePairing(_ config: PairingConfig) {
        pairingStore.save(config)
        homePairing = config
        pairing = config
        errorMessage = nil
        start(config)
        failover.start(home: config.relayBaseURL, relays: config.relays ?? [])
    }

    /// Failover picked another relay: same token, new address (ADR-0012).
    private func useRelay(_ relay: String) {
        guard var config = homePairing else { return }
        config.relayBaseURL = relay
        pairing = config
        isOnFallbackRelay = failover.isOnFallback
        statusMessage = isOnFallbackRelay
            ? "Relay principal fora do ar — usando o reserva \(relay)"
            : "Relay principal de volta"
        start(config)
    }

    /// Keeps the saved failover list in step with the relay's GET /relays.
    private func refreshRelayList(_ config: PairingConfig) async {
        guard let list = try? await apiClient.listRelays(config), !list.isEmpty,
              var home = homePairing, home.relays != list else { return }
        home.relays = list
        homePairing = home
        pairingStore.save(home)
        failover.update(relays: list)
    }

    private func start(_ config: PairingConfig) {
        refreshInbox()
        refreshDevices()
        syncController.connect(config, apiClient: apiClient)
        clipboardSyncController.start(config, apiClient: apiClient)
        applyInputShare()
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
            // The shared-input peer was removed: stop pointing at it.
            if let id = inputShareDeviceID, !devices.contains(where: { $0.id == id }) {
                inputShareDeviceID = nil
            }
            probeControllable()
            await refreshRelayList(pairing)
        } catch RelayError.http(401) where !failover.isOnFallback {
            // This Mac was removed from another device: back to pairing.
            // (A replica may just not have synced a new pairing yet: never
            // forget on its word.)
            forgetPairing()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    /// Devices that answer remote commands (Macs running Idroid); only those
    /// get Terminal/Copilot/VS Code/SSH. The relay doesn't know device types,
    /// so each online device is asked once; a phone doesn't answer.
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
                    probedIDs.remove(device.id) // ask again next refresh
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

    /// Unpairs this Mac from every device and returns to the pairing screen.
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
        failover.stop()
        homePairing = nil
        isOnFallbackRelay = false
        syncController.disconnect()
        clipboardSyncController.stop()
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
                // Clipboard pushes (ADR-0002) are applied and deleted as
                // they arrive, not shown as inbox entries.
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
                clipboardSyncController.applyRemoteContent(data, contentType: item.contentType)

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

    /// Saves to the default location, or asks when that's "Ask each time".
    func save(_ item: ItemMeta) {
        if let dir = saveLocation.resolvedFolder {
            downloadItem(item, to: dir)
        } else {
            saveAs(item)
        }
    }

    func saveAs(_ item: ItemMeta) {
        let start = saveLocation.resolvedFolder ?? SaveLocation.downloadsURL
        NSApp.activate(ignoringOtherApps: true)
        if let dir = FolderPicker.pick(prompt: "Save Here", startingAt: start) {
            downloadItem(item, to: dir)
        }
    }

    func saveAll() {
        guard let dir = saveLocation.resolvedFolder ?? FolderPicker.pick(prompt: "Save Here", startingAt: SaveLocation.downloadsURL) else { return }
        for item in inbox { downloadItem(item, to: dir) }
    }

    /// Downloads to a temporary folder and opens it with the default app.
    func open(_ item: ItemMeta) {
        guard let pairing else { return }
        Task {
            do {
                let result = try await apiClient.downloadItem(pairing, itemID: item.id)
                let dir = FileManager.default.temporaryDirectory.appendingPathComponent("Idroid", isDirectory: true)
                try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
                let destination = dir.appendingPathComponent(result.filename ?? item.filename ?? "idroid-\(item.id)")
                try? FileManager.default.removeItem(at: destination)
                try FileManager.default.moveItem(at: result.fileURL, to: destination)
                NSWorkspace.shared.open(destination)
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    /// Puts a received text item (or image) on this Mac's clipboard.
    func copyToClipboard(_ item: ItemMeta) {
        guard let pairing else { return }
        Task {
            do {
                let result = try await apiClient.downloadItem(pairing, itemID: item.id)
                let data = try Data(contentsOf: result.fileURL)
                try? FileManager.default.removeItem(at: result.fileURL)
                clipboardSyncController.applyRemoteContent(data, contentType: item.contentType)
                showStatus("Copied to clipboard")
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    var lastCustomSaveFolder: URL? { saveLocationStore.lastCustomFolder }

    func setSaveLocation(_ location: SaveLocation) {
        saveLocationStore.save(location)
        saveLocation = location
    }

    func downloadItem(_ item: ItemMeta, to destinationDir: URL) {
        guard let pairing else { return }
        Task {
            do {
                let result = try await apiClient.downloadItem(pairing, itemID: item.id)
                let filename = result.filename ?? item.filename ?? "idroid-\(item.id)"
                try FileManager.default.createDirectory(at: destinationDir, withIntermediateDirectories: true)
                let destination = Self.uniqueDestination(for: filename, in: destinationDir)
                try FileManager.default.moveItem(at: result.fileURL, to: destination)
                showStatus("Saved to \(destinationDir.lastPathComponent)/\(destination.lastPathComponent)")
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    /// Finder-style "name 2.ext" suffixing, so saving into a shared folder
    /// like Downloads never silently replaces an existing file.
    private static func uniqueDestination(for filename: String, in dir: URL) -> URL {
        let candidate = dir.appendingPathComponent(filename)
        guard FileManager.default.fileExists(atPath: candidate.path) else { return candidate }

        let base = (filename as NSString).deletingPathExtension
        let ext = (filename as NSString).pathExtension
        var n = 2
        while true {
            let name = ext.isEmpty ? "\(base) \(n)" : "\(base) \(n).\(ext)"
            let url = dir.appendingPathComponent(name)
            if !FileManager.default.fileExists(atPath: url.path) { return url }
            n += 1
        }
    }

    // MARK: - Shared folders and remote browsing (ADR-0004)

    func addSharedFolders() {
        let panel = NSOpenPanel()
        panel.canChooseFiles = false
        panel.canChooseDirectories = true
        panel.allowsMultipleSelection = true
        panel.prompt = "Share"
        panel.message = "Your paired devices will be able to browse and download from these folders."
        NSApp.activate(ignoringOtherApps: true)
        guard panel.runModal() == .OK else { return }
        let paths = sharedFolders.map(\.url.path) + panel.urls.map(\.path).filter { path in
            !sharedFolders.contains { $0.url.path == path }
        }
        setSharedFolders(paths)
    }

    func removeSharedFolder(_ folder: SharedFolder) {
        setSharedFolders(sharedFolders.filter { $0 != folder }.map(\.url.path))
    }

    private func setSharedFolders(_ paths: [String]) {
        sharedFolders = SharedFoldersStore.named(paths: paths)
        sharedFoldersStore.save(sharedFolders)
    }

    func browse(_ device: PeerDevice) {
        browsingDeviceID = device.id
        section = .files
    }

    func listRemote(deviceID: String, path: String) async throws -> [FSEntry] {
        guard let pairing else { return [] }
        return try await apiClient.listRemote(pairing, deviceID: deviceID, path: path)
    }

    /// Downloads a remote file to a temporary folder and opens it with the default app.
    func openRemote(_ entry: FSEntry, deviceID: String) {
        guard let pairing else { return }
        Task {
            do {
                let tempURL = try await apiClient.downloadRemote(pairing, deviceID: deviceID, path: entry.path)
                // A folder per open, so two files with the same name (or one still open) aren't overwritten.
                let dir = FileManager.default.temporaryDirectory
                    .appendingPathComponent("Idroid", isDirectory: true)
                    .appendingPathComponent(UUID().uuidString, isDirectory: true)
                try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
                let destination = dir.appendingPathComponent(entry.name)
                try FileManager.default.moveItem(at: tempURL, to: destination)
                NSWorkspace.shared.open(destination)
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    /// Uploads files dropped from Finder into `folder` on another device.
    /// Doesn't touch the save location: this writes on the other side only.
    /// Returns once every file is done (or the first one failed).
    func uploadRemote(_ urls: [URL], deviceID: String, folder: String) async {
        guard let pairing, !urls.isEmpty else { return }
        var uploaded = 0
        var skippedFolders = 0
        for url in urls {
            if (try? url.resourceValues(forKeys: [.isDirectoryKey]))?.isDirectory == true {
                skippedFolders += 1
                continue
            }
            let target = (folder == "/" ? "" : folder) + "/" + url.lastPathComponent
            do {
                _ = try await apiClient.uploadRemote(pairing, deviceID: deviceID, path: target, fileURL: url)
                uploaded += 1
            } catch {
                errorMessage = "Couldn't copy \(url.lastPathComponent): \(error.localizedDescription)"
                return
            }
        }
        if skippedFolders > 0 {
            errorMessage = skippedFolders == 1 ? "Folders can't be copied yet; drop the files inside it instead." : "\(skippedFolders) folders skipped: folders can't be copied yet."
        }
        if uploaded > 0 {
            let what = uploaded == 1 ? urls.first { !$0.hasDirectoryPath }?.lastPathComponent ?? "1 file" : "\(uploaded) files"
            let folderName = folder.split(separator: "/").last.map(String.init) ?? folder
            showStatus("Copied \(what) to \(folderName) on \(deviceName(for: deviceID))")
        }
    }

    /// Saves remote files to the default save location (asking when that's "Ask each time").
    func saveRemote(_ entries: [FSEntry], deviceID: String, askForFolder: Bool = false) {
        guard let pairing, !entries.isEmpty else { return }
        let folder: URL?
        if askForFolder || saveLocation.resolvedFolder == nil {
            NSApp.activate(ignoringOtherApps: true)
            folder = FolderPicker.pick(prompt: "Save Here", startingAt: saveLocation.resolvedFolder ?? SaveLocation.downloadsURL)
        } else {
            folder = saveLocation.resolvedFolder
        }
        guard let folder else { return }
        Task {
            do {
                for entry in entries {
                    let tempURL = try await apiClient.downloadRemote(pairing, deviceID: deviceID, path: entry.path)
                    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                    let destination = Self.uniqueDestination(for: entry.name, in: folder)
                    try FileManager.default.moveItem(at: tempURL, to: destination)
                }
                let what = entries.count == 1 ? entries[0].name : "\(entries.count) files"
                showStatus("Saved \(what) to \(folder.lastPathComponent)")
            } catch {
                errorMessage = error.localizedDescription
            }
        }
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

    /// `notify` also reports the outcome as a system notification, for sends
    /// started outside the main window (the Share menu).
    func sendText(_ text: String, to target: SendTarget, notify: Bool = false) {
        guard let pairing, !text.isEmpty else { return }
        let peers = recipients(target)
        guard !peers.isEmpty else { errorMessage = "No device to send to — add one first"; return }
        Task {
            do {
                for peer in peers {
                    _ = try await apiClient.uploadText(pairing, to: peer.id, kind: ItemKind.text, text: text)
                }
                showStatus("Sent to \(targetName(target))", notify: notify)
            } catch {
                showError(error.localizedDescription, notify: notify)
            }
        }
    }

    func sendFiles(_ urls: [URL], to target: SendTarget, notify: Bool = false) {
        guard let pairing, !urls.isEmpty else { return }
        let peers = recipients(target)
        guard !peers.isEmpty else { errorMessage = "No device to send to — add one first"; return }
        Task {
            do {
                for url in urls {
                    for peer in peers {
                        _ = try await apiClient.uploadFile(pairing, to: peer.id, fileURL: url)
                    }
                }
                let what = urls.count == 1 ? urls[0].lastPathComponent : "\(urls.count) files"
                showStatus("Sent \(what) to \(targetName(target))", notify: notify)
            } catch {
                showError(error.localizedDescription, notify: notify)
            }
        }
    }

    /// Something was sent to Idroid from another app's Share menu. With one
    /// device it goes straight there; with more, a menu at the pointer asks where.
    func receiveShare() {
        guard let payload = ShareHandoff.take() else { return }
        guard pairing != nil else {
            showError("Pair a device before sharing to Idroid", notify: true)
            return
        }
        Task {
            if devices.isEmpty { await loadDevices() }
            guard !devices.isEmpty else {
                showError("No device to send to — add one first", notify: true)
                return
            }
            guard let target = devices.count == 1 ? .device(devices[0].id) : chooseShareTarget() else { return }
            sendFiles(payload.files, to: target, notify: true)
            for text in payload.texts { sendText(text, to: target, notify: true) }
        }
    }

    private func chooseShareTarget() -> SendTarget? {
        let menu = NSMenu()
        menu.addItem(withTitle: "Send with Idroid to", action: nil, keyEquivalent: "").isEnabled = false
        var choice: SendTarget?
        func add(_ title: String, _ target: SendTarget) {
            let item = ClosureMenuItem(title: title) { choice = target }
            menu.addItem(item)
        }
        for device in devices { add(device.name, .device(device.id)) }
        menu.addItem(.separator())
        add("All Devices", .all)
        NSApp.activate(ignoringOtherApps: true)
        menu.popUp(positioning: nil, at: NSEvent.mouseLocation, in: nil)
        return choice
    }

    func pickAndSendFiles(to target: SendTarget) {
        let panel = NSOpenPanel()
        panel.allowsMultipleSelection = true
        panel.canChooseDirectories = false
        panel.prompt = "Send"
        NSApp.activate(ignoringOtherApps: true)
        if panel.runModal() == .OK {
            sendFiles(panel.urls, to: target)
        }
    }

    /// Sends whatever is on this Mac's clipboard right now, on demand —
    /// useful while automatic sync is paused.
    func sendClipboard(to target: SendTarget) {
        guard let pairing else { return }
        guard let (data, contentType) = clipboardSyncController.currentPayload() else {
            errorMessage = "Nothing on the clipboard that can be sent"
            return
        }
        let peers = recipients(target)
        Task {
            do {
                for peer in peers {
                    _ = try await ClipboardSyncController.upload(data, contentType: contentType, to: peer.id, config: pairing, apiClient: apiClient)
                }
                showStatus("Clipboard sent to \(targetName(target))")
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    // MARK: - Window, status, notifications, login item

    func showMainWindow(_ section: AppSection? = nil, openWindow: () -> Void) {
        if let section { self.section = section }
        openWindow()
        NSApp.activate(ignoringOtherApps: true)
    }

    func showStatus(_ message: String, notify: Bool = false) {
        if notify { postNotification(title: "Idroid", body: message) }
        errorMessage = nil
        statusMessage = message
        statusClearTask?.cancel()
        statusClearTask = Task {
            try? await Task.sleep(nanoseconds: 4_000_000_000)
            if !Task.isCancelled { statusMessage = nil }
        }
    }

    private func showError(_ message: String, notify: Bool) {
        errorMessage = message
        if notify { postNotification(title: "Idroid couldn't send", body: message) }
    }

    private func postNotification(title: String, body: String) {
        guard Bundle.main.bundleIdentifier != nil else { return }
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        UNUserNotificationCenter.current().add(
            UNNotificationRequest(identifier: UUID().uuidString, content: content, trigger: nil)
        )
    }

    private func notifyArrivals(_ items: [ItemMeta]) {
        let ids = Set(items.map(\.id))
        defer { knownItemIDs = ids }
        // The first fetch after launch is a backlog, not new arrivals.
        guard let known = knownItemIDs, notificationsEnabled, Bundle.main.bundleIdentifier != nil else { return }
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

    var launchAtLogin: Bool {
        get { SMAppService.mainApp.status == .enabled }
        set {
            do {
                if newValue { try SMAppService.mainApp.register() } else { try SMAppService.mainApp.unregister() }
            } catch {
                errorMessage = "Couldn't change Open at Login: \(error.localizedDescription)"
            }
            objectWillChange.send()
        }
    }
}

/// An NSMenuItem that runs a closure, for menus built in code.
private final class ClosureMenuItem: NSMenuItem {
    private let handler: () -> Void

    init(title: String, handler: @escaping () -> Void) {
        self.handler = handler
        super.init(title: title, action: #selector(run), keyEquivalent: "")
        target = self
    }

    required init(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }

    @objc private func run() { handler() }
}
