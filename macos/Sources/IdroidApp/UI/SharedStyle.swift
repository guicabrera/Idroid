import SwiftUI

// Look shared by the macOS and iPad apps.

extension Color {
    /// The brand indigo from the app icon (and the Android app's primary color).
    static let idroidIndigo = Color(red: 0x4F / 255, green: 0x46 / 255, blue: 0xE5 / 255)
}

struct OnlineDot: View {
    let online: Bool

    var body: some View {
        Circle()
            .fill(online ? Color.green : Color.secondary.opacity(0.4))
            .frame(width: 8, height: 8)
            .help(online ? "Online" : "Offline")
    }
}

extension PeerDevice {
    /// Best guess from the name; the relay doesn't know device types.
    var symbolName: String {
        let lower = name.lowercased()
        if lower.contains("ipad") { return "ipad" }
        if lower.contains("mini") { return "macmini" }
        if lower.contains("mac") || lower.contains("book") { return "laptopcomputer" }
        return "iphone"
    }
}

extension ItemMeta {
    var displayTitle: String {
        if kind == ItemKind.text { return "Text" }
        return filename ?? "File"
    }

    var isImage: Bool { contentType.hasPrefix("image/") }
    var isCopyable: Bool { kind == ItemKind.text || isImage }

    var symbolName: String {
        if kind == ItemKind.text { return "text.alignleft" }
        if contentType.hasPrefix("image/") { return "photo" }
        if contentType.hasPrefix("video/") { return "film" }
        if contentType.hasPrefix("audio/") { return "waveform" }
        if contentType == "application/pdf" { return "doc.richtext" }
        if contentType.contains("zip") || contentType.contains("compressed") { return "doc.zipper" }
        return "doc"
    }

    var createdDate: Date? {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return formatter.date(from: createdAt) ?? ISO8601DateFormatter().date(from: createdAt)
    }
}

extension FSEntry {
    var symbolName: String {
        if isDir { return "folder.fill" }
        let type = mime ?? ""
        if type.hasPrefix("image/") { return "photo" }
        if type.hasPrefix("video/") { return "film" }
        if type.hasPrefix("audio/") { return "waveform" }
        if type == "application/pdf" { return "doc.richtext" }
        if type.contains("zip") || type.contains("compressed") { return "doc.zipper" }
        if type.hasPrefix("text/") { return "doc.text" }
        return "doc"
    }

    /// For sorting by the Modified column; undated entries sort first.
    var sortDate: Date { modifiedDate ?? .distantPast }

    var modifiedDate: Date? {
        guard let modified else { return nil }
        return ISO8601DateFormatter.relay.date(from: modified) ?? ISO8601DateFormatter().date(from: modified)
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
