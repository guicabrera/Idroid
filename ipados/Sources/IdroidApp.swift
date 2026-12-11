import SwiftUI
import UserNotifications

@main
struct IdroidApp: App {
    @StateObject private var appState = AppState()
    @Environment(\.scenePhase) private var scenePhase

    init() {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(appState)
                .tint(.idroidIndigo)
                .onOpenURL { appState.handle($0) }
        }
        // iOS freezes the websocket in the background: catch up when back.
        .onChange(of: scenePhase) { appState.scenePhaseChanged(to: scenePhase) }
    }
}
