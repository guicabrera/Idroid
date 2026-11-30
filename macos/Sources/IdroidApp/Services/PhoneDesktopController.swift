import AppKit
import Foundation

/// Phone Desktop (ADR-0010): Samsung DeX in a Mac window, without HDMI or Miracast.
///
/// Android only runs the full desktop (window title bars, resize, drag) on
/// displays it treats as connected; the one a shell can create without root is
/// the developer "simulated secondary display" (`overlay_display_devices`).
/// Its cost is a small preview window drawn on the phone. scrcpy mirrors that
/// display and drives it with UHID mouse and keyboard (real input devices:
/// injected drags crash SystemUI's desktop mode and lock the phone).
/// Everything is undone when the window closes.
@MainActor
final class PhoneDesktopController {
    enum State: Equatable { case off, starting(String), running, stopping }

    private(set) var state: State = .off { didSet { onStateChange?(state) } }
    var onStateChange: ((State) -> Void)?
    var onError: ((String, String) -> Void)?

    /// Last network address used (ip:port), tried when no device is attached.
    var networkAddress: String? {
        get { UserDefaults.standard.string(forKey: "phoneDesktop.adbAddress") }
        set { UserDefaults.standard.set(newValue, forKey: "phoneDesktop.adbAddress") }
    }

    nonisolated private static let size = "1920x1080/160"
    private var scrcpy: Process?
    private var serial: String?

    static let adbCandidates = [
        "/opt/homebrew/share/android-commandlinetools/platform-tools/adb",
        "/opt/homebrew/bin/adb",
        "/usr/local/bin/adb",
    ]
    static let scrcpyCandidates = ["/opt/homebrew/bin/scrcpy", "/usr/local/bin/scrcpy"]

    func toggle() {
        switch state {
        case .off: start()
        case .running, .starting: stop()
        case .stopping: break
        }
    }

    func start() {
        guard state == .off else { return }
        guard let adb = Self.find(Self.adbCandidates) else {
            return fail("adb não encontrado", "Instale as ferramentas do Android (platform-tools) para usar o Phone Desktop.")
        }
        guard let scrcpyPath = Self.find(Self.scrcpyCandidates) else {
            return fail("scrcpy não encontrado", "Instale com: brew install scrcpy")
        }
        state = .starting("Procurando o celular…")
        Task.detached { [weak self] in
            do {
                let serial = try await Self.pickDevice(adb: adb, address: await self?.networkAddress)
                await self?.setState(.starting("Criando a tela do desktop…"))
                _ = try Self.run(adb, ["-s", serial, "shell", "settings", "put", "global", "overlay_display_devices", Self.size])
                // Physical keyboard present: don't also pop the on-screen one.
                _ = try? Self.run(adb, ["-s", serial, "shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "0"])
                let display = try Self.waitForOverlayDisplay(adb: adb, serial: serial)
                await self?.setState(.starting("Abrindo a janela…"))
                await self?.launch(scrcpy: scrcpyPath, adb: adb, serial: serial, display: display)
            } catch {
                await self?.fail("Phone Desktop não abriu", error.localizedDescription)
                await self?.cleanup(adb: adb)
            }
        }
    }

    func stop() {
        guard let process = scrcpy, process.isRunning else {
            if let adb = Self.find(Self.adbCandidates) { cleanup(adb: adb) }
            return
        }
        state = .stopping
        process.terminate() // termination handler cleans up
    }

    // MARK: - Steps

    private func setState(_ s: State) { state = s }

    private func fail(_ title: String, _ message: String) {
        state = .off
        onError?(title, message)
    }

    private func launch(scrcpy path: String, adb: String, serial: String, display: Int) {
        let p = Process()
        p.executableURL = URL(fileURLWithPath: path)
        p.arguments = ["-s", serial, "--display-id=\(display)", "--no-audio", "--mouse=uhid", "--keyboard=uhid",
                       "--max-fps=60", "--window-title=Phone Desktop (DeX) — ⌘ solta o mouse"]
        var env = ProcessInfo.processInfo.environment
        env["ADB"] = adb
        if let icon = Self.dockIcon() { env["SCRCPY_ICON_PATH"] = icon }
        p.environment = env
        p.standardOutput = FileHandle.nullDevice
        let errPipe = Pipe()
        p.standardError = errPipe
        p.terminationHandler = { [weak self] proc in
            let err = String(data: errPipe.fileHandleForReading.readDataToEndOfFile(), encoding: .utf8) ?? ""
            Task { @MainActor in
                guard let self else { return }
                let wasStarting: Bool = { if case .starting = self.state { return true }; return false }()
                self.scrcpy = nil
                self.cleanup(adb: adb)
                if wasStarting || (proc.terminationStatus != 0 && proc.terminationReason == .exit) {
                    let line = err.split(separator: "\n").last { $0.contains("ERROR") }.map(String.init) ?? err.suffix(300).description
                    if proc.terminationStatus != 0 { self.onError?("Phone Desktop fechou", line) }
                }
            }
        }
        do {
            try p.run()
            scrcpy = p
            self.serial = serial
            state = .running
        } catch {
            fail("Phone Desktop não abriu", error.localizedDescription)
            cleanup(adb: adb)
        }
    }

    /// Removes the simulated display (and with it the window on the phone).
    private func cleanup(adb: String) {
        let s = serial
        serial = nil
        state = .off
        Task.detached {
            var targets = [String]()
            if let s { targets = [s] } else { targets = (try? Self.devices(adb: adb)) ?? [] }
            for t in targets {
                _ = try? Self.run(adb, ["-s", t, "shell", "settings", "delete", "global", "overlay_display_devices"])
            }
        }
    }

    /// Idroid's icon with a small desktop badge, for scrcpy's window/Dock icon.
    private static func dockIcon() -> String? {
        let path = (NSTemporaryDirectory() as NSString).appendingPathComponent("idroid-phone-desktop-icon.png")
        let size = NSSize(width: 512, height: 512)
        let image = NSImage(size: size, flipped: false) { rect in
            NSApp.applicationIconImage.draw(in: rect)
            let badge = NSRect(x: rect.width * 0.56, y: rect.height * 0.04, width: rect.width * 0.40, height: rect.height * 0.40)
            NSColor.white.setFill()
            NSBezierPath(ovalIn: badge).fill()
            let config = NSImage.SymbolConfiguration(pointSize: badge.width * 0.5, weight: .semibold)
                .applying(.init(paletteColors: [NSColor(calibratedRed: 0.42, green: 0.36, blue: 0.95, alpha: 1)]))
            if let symbol = NSImage(systemSymbolName: "macwindow", accessibilityDescription: nil)?.withSymbolConfiguration(config) {
                let s = symbol.size
                symbol.draw(in: NSRect(x: badge.midX - s.width / 2, y: badge.midY - s.height / 2, width: s.width, height: s.height))
            }
            return true
        }
        guard let tiff = image.tiffRepresentation, let rep = NSBitmapImageRep(data: tiff),
              let png = rep.representation(using: .png, properties: [:]) else { return nil }
        return (try? png.write(to: URL(fileURLWithPath: path))) != nil ? path : nil
    }

    // MARK: - adb helpers

    struct Failure: LocalizedError {
        let errorDescription: String?
        init(_ s: String) { errorDescription = s }
    }

    nonisolated static func find(_ paths: [String]) -> String? {
        paths.first { FileManager.default.isExecutableFile(atPath: $0) }
    }

    @discardableResult
    nonisolated static func run(_ tool: String, _ args: [String], timeout: TimeInterval = 15) throws -> String {
        let p = Process()
        p.executableURL = URL(fileURLWithPath: tool)
        p.arguments = args
        let out = Pipe()
        p.standardOutput = out
        p.standardError = out
        try p.run()
        // Read while it runs: a big output fills the pipe and would block the tool forever.
        let timer = DispatchWorkItem { if p.isRunning { p.terminate() } }
        DispatchQueue.global().asyncAfter(deadline: .now() + timeout, execute: timer)
        let data = out.fileHandleForReading.readDataToEndOfFile()
        p.waitUntilExit()
        timer.cancel()
        if p.terminationReason == .uncaughtSignal { throw Failure("\((tool as NSString).lastPathComponent) não respondeu") }
        return String(data: data, encoding: .utf8) ?? ""
    }

    /// Serials of devices adb can use (USB first: lower latency).
    nonisolated static func devices(adb: String) throws -> [String] {
        let lines = try run(adb, ["devices"]).split(separator: "\n").dropFirst()
        let ready = lines.compactMap { l -> String? in
            let parts = l.split(whereSeparator: { $0 == "\t" || $0 == " " })
            return parts.count >= 2 && parts[1] == "device" ? String(parts[0]) : nil
        }
        return ready.sorted { !$0.contains(":") && $1.contains(":") }
    }

    /// A ready device; over USB it also turns on adb over the network (port
    /// 5555) and remembers the address, so later sessions work without the cable.
    nonisolated static func pickDevice(adb: String, address: String?) async throws -> String {
        let all = try devices(adb: adb)
        if let usb = all.first(where: { !$0.contains(":") }) {
            if let net = all.first(where: { $0.contains(":") }) {
                // Network adb already on: just remember it. (`tcpip` restarts adbd,
                // which drops USB for a few seconds — never do it needlessly.)
                await MainActor.run { UserDefaults.standard.set(net, forKey: "phoneDesktop.adbAddress") }
            } else if let ip = try? run(adb, ["-s", usb, "shell", "ip", "-4", "-o", "addr", "show", "tailscale0"])
                .split(separator: " ").first(where: { $0.contains("/") && $0.contains(".") })?.split(separator: "/").first {
                _ = try? run(adb, ["-s", usb, "tcpip", "5555"])
                let addr = "\(ip):5555"
                await MainActor.run { UserDefaults.standard.set(addr, forKey: "phoneDesktop.adbAddress") }
                // Wait for USB to come back after adbd's restart, then link the network one too.
                for _ in 0..<40 {
                    try? await Task.sleep(nanoseconds: 250_000_000)
                    if (try? devices(adb: adb))?.contains(usb) == true { break }
                }
                _ = try? run(adb, ["connect", addr])
            }
            return usb
        }
        if let net = try devices(adb: adb).first { return net }
        if let address {
            _ = try? run(adb, ["connect", address])
            if let net = try devices(adb: adb).first(where: { $0 == address }) { return net }
        }
        throw Failure("Nenhum celular com depuração ADB encontrado. Ligue o celular por cabo USB uma vez (com Depuração USB ativa) — depois o Phone Desktop funciona pela rede até o celular reiniciar.")
    }

    /// The overlay display's id once Android has created it.
    nonisolated static func waitForOverlayDisplay(adb: String, serial: String) throws -> Int {
        for _ in 0..<40 {
            let dump = (try? run(adb, ["-s", serial, "shell", "dumpsys display | grep 'type OVERLAY'"])) ?? ""
            for line in dump.split(separator: "\n") where line.contains("mBaseDisplayInfo=DisplayInfo{\"Overlay") || (line.contains("DisplayInfo{") && line.contains("type OVERLAY")) {
                if let r = line.range(of: "displayId "), let id = Int(line[r.upperBound...].prefix { $0.isNumber }) { return id }
            }
            Thread.sleep(forTimeInterval: 0.25)
        }
        throw Failure("O Android não criou a tela simulada. Confira se as Opções do desenvolvedor estão ativas no celular.")
    }
}
