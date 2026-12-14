import Foundation

/// A command this Mac lets paired devices run by name (ADR-0005). `command`
/// is zsh; when `takesInput` is set, the text typed on the phone arrives as
/// "$1" — never pasted into the script.
struct CommandAction: Codable, Identifiable, Hashable {
    var id: String
    var name: String
    var command: String
    var takesInput: Bool
    var group: String

    enum CodingKeys: String, CodingKey {
        case id, name, command, group
        case takesInput = "takes_input"
    }
}

/// Persists remote-command settings in UserDefaults like the other stores.
/// The free terminal starts on (ADR-0005): paired devices can run anything
/// this user can; the switch in Settings → Commands turns it off.
final class CommandStore {

    private let defaults = UserDefaults.standard
    private let actionsKey = "commands.actions"
    private let terminalKey = "commands.terminalEnabled"

    var terminalEnabled: Bool {
        get { defaults.object(forKey: terminalKey) as? Bool ?? true }
        set { defaults.set(newValue, forKey: terminalKey) }
    }

    func loadActions() -> [CommandAction] {
        guard let data = defaults.data(forKey: actionsKey),
              var actions = try? JSONDecoder().decode([CommandAction].self, from: data) else {
            defaults.set(Self.presets.map(\.id), forKey: seenPresetsKey)
            return Self.presets
        }
        // Presets added in a newer build show up once; ones the user deleted stay gone.
        let seen = Set(defaults.stringArray(forKey: seenPresetsKey) ?? Self.legacyPresetIDs)
        let have = Set(actions.map(\.id))
        let fresh = Self.presets.filter { !seen.contains($0.id) && !have.contains($0.id) }
        if !fresh.isEmpty { actions += fresh; saveActions(actions) }
        defaults.set(Self.presets.map(\.id), forKey: seenPresetsKey)
        return actions
    }

    private let seenPresetsKey = "commands.seenPresets"
    /// Presets that shipped before seenPresetsKey existed.
    private static let legacyPresetIDs = ["lock", "play-pause", "volume", "open-url", "sleep",
                                          "git-status", "git-pull", "claude", "obsidian", "ls"]

    func saveActions(_ actions: [CommandAction]) {
        defaults.set(try? JSONEncoder().encode(actions), forKey: actionsKey)
    }

    /// Starting set, editable in Settings → Commands.
    static let presets: [CommandAction] = [
        .init(id: "lock", name: "Lock screen", command: "pmset displaysleepnow", takesInput: false, group: "Mac"),
        .init(id: "play-pause", name: "Play / pause music", command: "osascript -e 'tell application \"Music\" to playpause'", takesInput: false, group: "Mac"),
        .init(id: "volume", name: "Set volume (0–100)", command: "osascript -e \"set volume output volume $1\"", takesInput: true, group: "Mac"),
        .init(id: "open-url", name: "Open URL or app", command: "open \"$1\" 2>/dev/null || open -a \"$1\"", takesInput: true, group: "Mac"),
        .init(id: "wake", name: "Wake screen", command: "caffeinate -u -t 2", takesInput: false, group: "Mac"),
        .init(id: "sleep", name: "Sleep Mac", command: "pmset sleepnow", takesInput: false, group: "Mac"),
        .init(id: "awake", name: "Keep awake (minutes)", command: "nohup caffeinate -dimsu -t $(( $1 * 60 )) >/dev/null 2>&1 &", takesInput: true, group: "Mac"),
        .init(id: "mute", name: "Mute / unmute", command: "osascript -e 'set volume output muted (not (output muted of (get volume settings)))'", takesInput: false, group: "Mac"),
        .init(id: "say", name: "Say text aloud", command: "say \"$1\"", takesInput: true, group: "Mac"),
        .init(id: "notify", name: "Show notification", command: "osascript -e 'on run a' -e 'display notification (item 1 of a) with title \"Idroid\"' -e 'end run' \"$1\"", takesInput: true, group: "Mac"),
        .init(id: "screenshot", name: "Screenshot to Desktop", command: "screencapture -x ~/Desktop/idroid-$(date +%Y%m%d-%H%M%S).png && echo saved", takesInput: false, group: "Mac"),
        .init(id: "battery", name: "Battery / power", command: "pmset -g batt", takesInput: false, group: "Mac"),
        .init(id: "status", name: "Uptime, disk, memory", command: "uptime; df -h / | tail -1; memory_pressure | tail -1", takesInput: false, group: "Mac"),
        .init(id: "ip", name: "IP addresses", command: "ipconfig getifaddr en0; ipconfig getifaddr en1; tailscale ip -4 2>/dev/null", takesInput: false, group: "Mac"),
        .init(id: "quit-app", name: "Quit app", command: "osascript -e 'on run a' -e 'tell application (item 1 of a) to quit' -e 'end run' \"$1\"", takesInput: true, group: "Mac"),
        .init(id: "containers", name: "Containers (podman)", command: "PATH=/opt/homebrew/bin:$PATH podman ps -a --format '{{.Names}}  {{.Status}}'", takesInput: false, group: "Dev"),
        .init(id: "restart-container", name: "Restart container", command: "PATH=/opt/homebrew/bin:$PATH podman restart \"$1\"", takesInput: true, group: "Dev"),
        .init(id: "git-status", name: "git status (folder)", command: "git status -sb", takesInput: false, group: "Dev"),
        .init(id: "git-pull", name: "git pull (folder)", command: "git pull --ff-only", takesInput: false, group: "Dev"),
        .init(id: "claude", name: "Ask Claude Code", command: "claude -p \"$1\"", takesInput: true, group: "Claude Code"),
        .init(id: "obsidian", name: "Obsidian CLI", command: "obsidian $1", takesInput: true, group: "Obsidian"),
        .init(id: "ls", name: "List folder", command: "ls -la", takesInput: false, group: "Files"),
    ]
}
