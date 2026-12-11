import CryptoKit
import UIKit
import UniformTypeIdentifiers

/// Clipboard sync on the iPad (ADR-0002), within what iOS allows: an app
/// only runs in the foreground, so copies made elsewhere are picked up when
/// Idroid becomes active (and copies made in split view, while it is).
/// `changeCount` is free to read; reading the contents of another app's
/// copy shows the "Paste from…" prompt unless Settings › Apps › Idroid ›
/// Paste from Other Apps is set to Allow, so it's only read when it changed.
/// Incoming pushes are written straight away: writing never prompts.
final class PadClipboardSync {

    static let maxPayloadBytes = 20 << 20

    var isEnabled = true
    var syncImages = true

    private var timer: Timer?
    private var lastSeenChangeCount = UIPasteboard.general.changeCount
    private var lastAppliedHash: String?
    private var lastSentHash: String?
    private var config: PairingConfig?
    private var apiClient: RelayAPIClient?

    func start(_ config: PairingConfig, apiClient: RelayAPIClient) {
        self.config = config
        self.apiClient = apiClient
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] _ in
            self?.poll()
        }
    }

    func stop() {
        timer?.invalidate()
        timer = nil
        config = nil
        apiClient = nil
    }

    func becameActive() { poll() }

    func applyRemoteContent(_ data: Data, contentType: String) {
        let hash = Self.hash(data)
        if hash == lastAppliedHash || hash == lastSentHash { return }
        let pasteboard = UIPasteboard.general
        if contentType.hasPrefix("image/") {
            guard let image = UIImage(data: data) else { return }
            pasteboard.image = image
        } else {
            pasteboard.string = String(decoding: data, as: UTF8.self)
        }
        lastAppliedHash = hash
        lastSentHash = nil
        lastSeenChangeCount = pasteboard.changeCount
    }

    private func poll() {
        let pasteboard = UIPasteboard.general
        guard pasteboard.changeCount != lastSeenChangeCount else { return }
        lastSeenChangeCount = pasteboard.changeCount
        guard isEnabled, let config, let apiClient else { return }
        // Skip images up front: reading them is what costs the prompt.
        if !syncImages && !pasteboard.hasStrings && !pasteboard.hasURLs { return }

        guard let (data, contentType) = currentPayload() else {
            lastAppliedHash = nil
            lastSentHash = nil
            return
        }
        let hash = Self.hash(data)
        guard hash != lastAppliedHash, hash != lastSentHash else { return }
        guard !(contentType.hasPrefix("image/") && !syncImages) else { return }
        lastSentHash = hash
        lastAppliedHash = nil
        Task {
            guard let peers = try? await apiClient.listDevices(config).devices else { return }
            for peer in peers {
                _ = try? await Self.upload(data, contentType: contentType, to: peer.id, config: config, apiClient: apiClient)
            }
        }
    }

    /// Text beats an image, as on the Mac (apps add image renderings of text).
    func currentPayload() -> (Data, String)? {
        let pasteboard = UIPasteboard.general
        // Password managers mark sensitive copies like this on iOS too.
        if pasteboard.types.contains("org.nspasteboard.ConcealedType") { return nil }
        let payload: (Data, String)?
        if let text = pasteboard.string, !text.isEmpty {
            payload = (Data(text.utf8), "text/plain")
        } else if let url = pasteboard.url {
            payload = (Data(url.absoluteString.utf8), "text/plain")
        } else if let png = pasteboard.data(forPasteboardType: UTType.png.identifier) {
            payload = (png, "image/png")
        } else if let png = pasteboard.image?.pngData() {
            payload = (png, "image/png")
        } else {
            payload = nil
        }
        guard let payload, payload.0.count <= Self.maxPayloadBytes else { return nil }
        return payload
    }

    static func upload(_ data: Data, contentType: String, to recipientID: String, config: PairingConfig, apiClient: RelayAPIClient) async throws -> ItemMeta {
        try await apiClient.uploadData(
            config, to: recipientID, kind: ItemKind.clipboard, data: data,
            filename: contentType.hasPrefix("image/") ? "clipboard.png" : "shared-text.txt",
            contentType: contentType
        )
    }

    private static func hash(_ data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }
}
