import AppKit
import SwiftUI

/// What differs per platform in views shared with the iPad app
/// (ipados/Sources/Platform.swift is the counterpart).
enum Platform {
    static let deviceNoun = "Mac"
    static let textBackground = Color(nsColor: .textBackgroundColor)
    static var deviceName: String { Host.current().localizedName ?? "Mac" }
    static var appIcon: some View {
        Image(nsImage: NSApp.applicationIconImage).resizable()
    }
}

extension View {
    /// Text fields for URLs, tokens and codes: no autocorrection.
    func plainInput() -> some View { autocorrectionDisabled() }
}
