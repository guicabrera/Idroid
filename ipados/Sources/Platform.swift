import SwiftUI
import UIKit

/// What differs per platform in views shared with the macOS app
/// (macos/Sources/IdroidApp/UI/Platform.swift is the counterpart).
enum Platform {
    static let deviceNoun = "iPad"
    /// iOS 16+ only reports the generic "iPad" without a special entitlement,
    /// so the user is asked to name it on the pairing screen.
    static let textBackground = Color(uiColor: .systemBackground)
    static var deviceName: String { UIDevice.current.name }
    static var appIcon: some View {
        Image(systemName: "arrow.left.arrow.right.square.fill")
            .resizable()
            .foregroundStyle(Color.idroidIndigo)
    }
}

extension View {
    /// Text fields for URLs, tokens and codes: no autocorrection or capitals.
    func plainInput() -> some View {
        autocorrectionDisabled().textInputAutocapitalization(.never)
    }
}
