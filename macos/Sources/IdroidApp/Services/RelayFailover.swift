import Foundation

/// Picks which relay to talk to (ADR-0012). Every client walks the same
/// ordered list (GET /relays, primary first) and uses the first one whose
/// /healthz answers, so all devices of a group end up on the same relay and
/// live features (terminal, files, mouse) keep working during a failover.
///
/// To avoid flapping on one lost packet, the current relay is only abandoned
/// after two failed checks in a row; moving back up the list (the primary
/// returned) happens on the first good check.
@MainActor
final class RelayFailover {

    /// Called with the relay to use whenever it changes.
    var onSwitch: ((String) -> Void)?

    private(set) var active: String?
    private var relays: [String] = []
    private var failures = 0
    private var timer: Timer?
    private var checking = false

    private let session: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 4
        return URLSession(configuration: configuration)
    }()

    /// The primary (first in the list), or nil with no list.
    var primary: String? { relays.first }
    var isOnFallback: Bool { active != nil && primary != nil && active != primary }

    func start(home: String, relays: [String]) {
        self.relays = Self.normalized(relays.isEmpty ? [home] : relays)
        if active == nil || !self.relays.contains(active!) {
            active = Self.normalized([home]).first
        }
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: 30, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.check() }
        }
        check()
    }

    func stop() {
        timer?.invalidate()
        timer = nil
        active = nil
        relays = []
    }

    /// New list from GET /relays.
    func update(relays newList: [String]) {
        let list = Self.normalized(newList)
        guard !list.isEmpty, list != relays else { return }
        relays = list
        check()
    }

    /// Re-check now: connection dropped, or the relay sent use_primary.
    func check() {
        guard !checking, !relays.isEmpty else { return }
        checking = true
        Task {
            defer { checking = false }
            for relay in relays {
                if relay == active {
                    // Reached the current one: keep it unless it keeps failing.
                    if await healthy(relay) { failures = 0; return }
                    failures += 1
                    if failures < 2 {
                        // Confirm soon instead of waiting a full round.
                        DispatchQueue.main.asyncAfter(deadline: .now() + 8) { [weak self] in self?.check() }
                        return
                    }
                    continue
                }
                if await healthy(relay) {
                    switchTo(relay)
                    return
                }
            }
            // Nothing answers: stay where we are; the socket keeps retrying.
        }
    }

    private func switchTo(_ relay: String) {
        guard relay != active else { return }
        active = relay
        failures = 0
        onSwitch?(relay)
    }

    private func healthy(_ relay: String) async -> Bool {
        guard let url = URL(string: relay + "/healthz") else { return false }
        guard let (_, response) = try? await session.data(from: url) else { return false }
        return (response as? HTTPURLResponse)?.statusCode == 200
    }

    nonisolated static func normalized(_ list: [String]) -> [String] {
        var seen = Set<String>()
        return list
            .map { $0.trimmingCharacters(in: .whitespaces).trimmingCharacters(in: CharacterSet(charactersIn: "/")) }
            .filter { !$0.isEmpty && seen.insert($0).inserted }
    }
}
