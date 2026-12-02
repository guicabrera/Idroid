import SwiftUI

/// Settings → Relay: run the relay on this Mac (ADR-0011), as the primary
/// or as a backup of another Mac (ADR-0012).
struct RelayHostSettings: View {
    @EnvironmentObject var appState: AppState

    private enum RoleChoice: String, CaseIterable, Identifiable {
        case primary, replica
        var id: String { rawValue }
        var label: String { self == .primary ? "Principal" : "Reserva" }
    }

    @State private var state: RelayHost.State = .off
    @State private var step: String?
    @State private var confirmOff = false
    @State private var role: RoleChoice = .primary
    @State private var backups = ""
    @State private var primaryURL = ""
    @State private var primarySecret = ""
    @State private var savedRole: RelayHost.Role?
    private let recheck = Timer.publish(every: 5, on: .main, in: .common).autoconnect()

    private var isOn: Bool { if case .running = state { return true } else { return false } }

    private var chosenRole: RelayHost.Role {
        switch role {
        case .primary:
            let list = backups.split(whereSeparator: { $0 == "," || $0 == "\n" || $0 == " " }).map(String.init)
            return .primary(backups: RelayFailover.normalized(list))
        case .replica:
            return .replica(primaryURL: primaryURL, adminSecret: primarySecret.trimmingCharacters(in: .whitespacesAndNewlines))
        }
    }

    var body: some View {
        Form {
            Section {
                Toggle("Este Mac é um relay", isOn: Binding(
                    get: { isOn },
                    set: { $0 ? apply() : (confirmOff = true) }
                ))
                .disabled(step != nil)
                if let step {
                    HStack(spacing: 8) {
                        ProgressView().controlSize(.small)
                        Text(step).foregroundStyle(.secondary)
                    }
                }
                switch state {
                case .off:
                    LabeledContent("Status", value: "Desligado")
                case let .running(address, healthy):
                    LabeledContent("Endereço", value: "http://\(address)")
                    LabeledContent("Status", value: healthy ? "Respondendo" : "Não responde (iniciando ou Tailscale fora?)")
                    Button("Mostrar log") { NSWorkspace.shared.open(RelayHost.logURL) }
                }
            } footer: {
                Text("Roda o relay embutido no app como serviço do macOS: continua no ar com o app fechado e volta sozinho no login. Escuta só no IP do Tailscale. Os dados ficam em ~/Library/Application Support/idroid-relay e não são apagados ao desligar.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }

            Section {
                Picker("Papel", selection: $role) {
                    ForEach(RoleChoice.allCases) { Text($0.label).tag($0) }
                }
                .pickerStyle(.segmented)
                switch role {
                case .primary:
                    TextField("Reservas (URLs, em ordem)", text: $backups, prompt: Text("http://100.x.y.z:8443"))
                    if let secret = RelayHost.installedAdminSecret, isOn {
                        LabeledContent("Admin secret") {
                            Button("Copiar") {
                                NSPasteboard.general.clearContents()
                                NSPasteboard.general.setString(secret, forType: .string)
                                appState.statusMessage = "Admin secret copiado: cole no Mac reserva"
                            }
                        }
                    }
                case .replica:
                    TextField("Relay principal", text: $primaryURL, prompt: Text("http://100.93.43.51:8443"))
                    SecureField("Admin secret do principal", text: $primarySecret)
                }
                if isOn, savedRole != chosenRole {
                    Button("Aplicar") { apply() }.disabled(step != nil)
                }
            } header: {
                Text("Redundância")
            } footer: {
                Text(role == .primary
                     ? "Os aparelhos usam o primeiro relay da lista que responder: este Mac e depois as reservas. Cada reserva copia daqui os aparelhos pareados; parear e desparear só funcionam com o principal no ar."
                     : "Este Mac copia do principal os aparelhos pareados a cada 30 s e assume quando ele cair. O que for enviado aqui volta para o principal quando ele retornar. No principal: Settings → Relay → Copiar admin secret, e adicionar este Mac na lista de reservas.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .formStyle(.grouped)
        .task { await reload(fillForm: true) }
        .onReceive(recheck) { _ in
            guard step == nil else { return }
            Task { await reload(fillForm: false) }
        }
        .confirmationDialog("Desligar o relay deste Mac?", isPresented: $confirmOff) {
            Button("Desligar", role: .destructive) { turnOff() }
        } message: {
            Text("Os aparelhos que dependem dele passam para outro relay da lista, se houver (os dados são mantidos).")
        }
    }

    private func reload(fillForm: Bool) async {
        state = await RelayHost.currentState()
        savedRole = RelayHost.installedRole
        guard fillForm, let savedRole else { return }
        switch savedRole {
        case .primary(let list):
            role = .primary
            backups = list.joined(separator: ", ")
        case .replica(let url, let secret):
            role = .replica
            primaryURL = url
            primarySecret = secret
        }
    }

    private func apply() {
        step = "Começando…"
        let role = chosenRole
        Task {
            do {
                _ = try await RelayHost.enable(role: role) { step = $0 }
            } catch {
                AppState.alert("Não deu para ligar o relay", error.localizedDescription)
            }
            await reload(fillForm: false)
            step = nil
        }
    }

    private func turnOff() {
        step = "Parando o relay…"
        Task {
            do { try RelayHost.disable() } catch {
                AppState.alert("Não deu para desligar o relay", error.localizedDescription)
            }
            await reload(fillForm: false)
            step = nil
        }
    }
}
