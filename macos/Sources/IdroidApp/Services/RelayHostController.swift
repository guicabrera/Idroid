import Foundation

/// Runs the relay on this Mac (ADR-0011): the Go binary ships inside the app
/// at Contents/Helpers/idroid-relay and runs as a per-user LaunchAgent, so it
/// keeps serving the phone even with the app closed and comes back at login.
///
/// The agent plist is the same one relay/README.md describes installing by
/// hand; this just writes and loads it. Data stays in the relay's default
/// data dir, so an existing install (or one migrated from podman) is reused
/// as is — tokens in devices.json keep every paired device connected.
enum RelayHost {
    static let label = "com.idroid.relay"
    static let port = 8443

    static var plistURL: URL {
        FileManager.default.homeDirectoryForCurrentUser
            .appendingPathComponent("Library/LaunchAgents/\(label).plist")
    }
    static var dataDir: URL {
        FileManager.default.homeDirectoryForCurrentUser
            .appendingPathComponent("Library/Application Support/idroid-relay")
    }
    static var logURL: URL {
        FileManager.default.homeDirectoryForCurrentUser
            .appendingPathComponent("Library/Logs/Idroid/relay.log")
    }
    /// Stable path, not Bundle.main: the agent must survive app reinstalls.
    static let helperPath = "/Applications/Idroid.app/Contents/Helpers/idroid-relay"

    enum State: Equatable {
        case off
        /// Agent installed; `healthy` says whether /healthz answered.
        case running(address: String, healthy: Bool)
    }

    /// ADR-0012: the primary owns pairings and lists the backups; a replica
    /// copies them from the primary (needs its admin secret).
    enum Role: Equatable {
        case primary(backups: [String])
        case replica(primaryURL: String, adminSecret: String)
    }

    /// Role written in the installed plist (primary when absent).
    static var installedRole: Role? {
        guard let env = installedEnvironment else { return nil }
        if env["IDROID_ROLE"] == "replica" {
            return .replica(primaryURL: env["IDROID_PRIMARY_URL"] ?? "", adminSecret: env["IDROID_ADMIN_SECRET"] ?? "")
        }
        let own = env["IDROID_LISTEN_ADDR"].map { "http://\($0)" }
        let backups = (env["IDROID_RELAYS"] ?? "").split(separator: ",").map(String.init).filter { $0 != own }
        return .primary(backups: backups)
    }

    /// Shown on the primary so it can be pasted into a replica's settings.
    static var installedAdminSecret: String? { installedEnvironment?["IDROID_ADMIN_SECRET"] }

    struct Failure: LocalizedError {
        let errorDescription: String?
        init(_ text: String) { errorDescription = text }
    }

    static var isInstalled: Bool { FileManager.default.fileExists(atPath: plistURL.path) }

    /// The listen address written in the installed plist, e.g. 100.93.43.51:8443.
    static var installedAddress: String? {
        guard let env = installedEnvironment else { return nil }
        return env["IDROID_LISTEN_ADDR"]
    }

    private static var installedEnvironment: [String: String]? {
        guard let data = try? Data(contentsOf: plistURL),
              let plist = try? PropertyListSerialization.propertyList(from: data, format: nil) as? [String: Any]
        else { return nil }
        return plist["EnvironmentVariables"] as? [String: String]
    }

    static func currentState() async -> State {
        guard isInstalled, let address = installedAddress else { return .off }
        return .running(address: address, healthy: await isHealthy(address: address))
    }

    static func isHealthy(address: String) async -> Bool {
        guard let url = URL(string: "http://\(address)/healthz") else { return false }
        var request = URLRequest(url: url)
        request.timeoutInterval = 3
        guard let (_, response) = try? await URLSession.shared.data(for: request) else { return false }
        return (response as? HTTPURLResponse)?.statusCode == 200
    }

    /// Installs and starts the agent. `progress` gets each step for the UI.
    /// Reuses the admin secret of an existing plist so nothing changes for
    /// scripts that mint tokens with it.
    static func enable(role: Role = .primary(backups: []), progress: @escaping @MainActor (String) -> Void) async throws -> String {
        guard FileManager.default.isExecutableFile(atPath: helperPath) else {
            throw Failure("O binário do relay não está em \(helperPath). Instale o app com scripts/bundle.sh --install.")
        }

        await progress("Procurando o IP do Tailscale…")
        let ip = try tailscaleIPv4()
        let address = "\(ip):\(port)"

        await progress("Verificando se a porta \(port) está livre…")
        if !isInstalled, await isHealthy(address: address) {
            throw Failure("Já existe um relay respondendo em \(address) (o container do podman?). Pare-o antes — os dados dele podem ser migrados com scripts/migrate-relay-from-podman.sh.")
        }

        await progress("Gravando o LaunchAgent…")
        var secret = installedEnvironment?["IDROID_ADMIN_SECRET"] ?? randomSecret()
        let retention = installedEnvironment?["IDROID_RETENTION_DAYS"] ?? "7"
        var roleEnv: [String: String] = [:]
        switch role {
        case .primary(let backups):
            let list = RelayFailover.normalized(["http://\(address)"] + backups)
            roleEnv["IDROID_ROLE"] = "primary"
            if list.count > 1 { roleEnv["IDROID_RELAYS"] = list.joined(separator: ",") }
        case .replica(let primaryURL, let adminSecret):
            guard let url = RelayFailover.normalized([primaryURL]).first, URL(string: url) != nil, !adminSecret.isEmpty else {
                throw Failure("Informe o endereço do relay principal e o admin secret dele.")
            }
            await progress("Testando o acesso ao principal…")
            try await checkPrimary(url, secret: adminSecret)
            roleEnv["IDROID_ROLE"] = "replica"
            roleEnv["IDROID_PRIMARY_URL"] = url
            secret = adminSecret
        }
        try FileManager.default.createDirectory(at: dataDir, withIntermediateDirectories: true)
        try FileManager.default.createDirectory(at: logURL.deletingLastPathComponent(), withIntermediateDirectories: true)
        try FileManager.default.createDirectory(at: plistURL.deletingLastPathComponent(), withIntermediateDirectories: true)
        let plist: [String: Any] = [
            "Label": label,
            "ProgramArguments": [helperPath],
            "EnvironmentVariables": [
                "IDROID_ADMIN_SECRET": secret,
                "IDROID_LISTEN_ADDR": address,
                "IDROID_DATA_DIR": dataDir.path,
                "IDROID_RETENTION_DAYS": retention,
            ].merging(roleEnv) { _, new in new },
            "RunAtLoad": true,
            "KeepAlive": true,
            // Tailscale may not be up yet at login: retry the bind every 10 s.
            "ThrottleInterval": 10,
            "StandardOutPath": logURL.path,
            "StandardErrorPath": logURL.path,
        ]
        let data = try PropertyListSerialization.data(fromPropertyList: plist, format: .xml, options: 0)
        try data.write(to: plistURL, options: .atomic)
        // The plist holds the admin secret.
        try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: plistURL.path)

        await progress("Iniciando o relay…")
        let domain = "gui/\(getuid())"
        _ = try? run("/bin/launchctl", ["bootout", "\(domain)/\(label)"])
        // bootout returns before the job is gone; bootstrap meanwhile fails
        // with "5: Input/output error", so retry for a few seconds.
        var attempt = 0
        while true {
            do {
                try run("/bin/launchctl", ["bootstrap", domain, plistURL.path])
                break
            } catch {
                attempt += 1
                if attempt >= 10 { throw error }
                try await Task.sleep(nanoseconds: 500_000_000)
            }
        }

        await progress("Esperando o relay responder…")
        for _ in 0..<20 {
            if await isHealthy(address: address) { return address }
            try await Task.sleep(nanoseconds: 500_000_000)
        }
        throw Failure("O relay foi iniciado mas não respondeu em \(address). Veja \(logURL.path).")
    }

    /// Stops and removes the agent. Never touches the data dir.
    static func disable() throws {
        _ = try? run("/bin/launchctl", ["bootout", "gui/\(getuid())/\(label)"])
        if isInstalled { try FileManager.default.removeItem(at: plistURL) }
    }

    /// A replica must be able to read the primary's snapshot with this secret.
    private static func checkPrimary(_ url: String, secret: String) async throws {
        var request = URLRequest(url: URL(string: url + "/admin/replica")!)
        request.timeoutInterval = 8
        request.setValue(secret, forHTTPHeaderField: "X-Admin-Secret")
        let response: URLResponse
        do { (_, response) = try await URLSession.shared.data(for: request) } catch {
            throw Failure("Não alcancei o principal em \(url): \(error.localizedDescription)")
        }
        switch (response as? HTTPURLResponse)?.statusCode {
        case 200: return
        case 403: throw Failure("O principal recusou o admin secret.")
        case 404: throw Failure("O relay em \(url) é antigo e não tem réplica: atualize o app nele.")
        case 409: throw Failure("\(url) também é um reserva. Aponte para o principal.")
        case let code: throw Failure("O principal respondeu \(code.map(String.init) ?? "?").")
        }
    }

    private static func tailscaleIPv4() throws -> String {
        let candidates = ["/Applications/Tailscale.app/Contents/MacOS/Tailscale",
                          "/opt/homebrew/bin/tailscale", "/usr/local/bin/tailscale"]
        guard let cli = candidates.first(where: FileManager.default.isExecutableFile) else {
            throw Failure("Tailscale não encontrado. O relay só escuta no IP da tailnet.")
        }
        let out = try run(cli, ["ip", "-4"])
        guard let ip = out.split(separator: "\n").first.map(String.init), ip.hasPrefix("100.") else {
            throw Failure("O Tailscale não devolveu um IP (está conectado?). Saída: \(out)")
        }
        return ip
    }

    private static func randomSecret() -> String {
        (0..<32).map { _ in String(format: "%02x", UInt8.random(in: 0...255)) }.joined()
    }

    @discardableResult
    private static func run(_ path: String, _ args: [String]) throws -> String {
        let process = Process()
        process.executableURL = URL(fileURLWithPath: path)
        process.arguments = args
        let pipe = Pipe()
        process.standardOutput = pipe
        process.standardError = pipe
        try process.run()
        let data = pipe.fileHandleForReading.readDataToEndOfFile()
        process.waitUntilExit()
        let out = String(decoding: data, as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
        guard process.terminationStatus == 0 else {
            throw Failure("\((path as NSString).lastPathComponent) \(args.joined(separator: " ")) falhou: \(out)")
        }
        return out
    }
}
