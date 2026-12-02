import SwiftUI

/// Settings → Relay: run the relay on this Mac (ADR-0011).
struct RelayHostSettings: View {
    @State private var state: RelayHost.State = .off
    @State private var step: String?
    @State private var confirmOff = false
    private let recheck = Timer.publish(every: 5, on: .main, in: .common).autoconnect()

    private var isOn: Bool { if case .running = state { return true } else { return false } }

    var body: some View {
        Form {
            Section {
                Toggle("Este Mac é o relay", isOn: Binding(
                    get: { isOn },
                    set: { $0 ? turnOn() : (confirmOff = true) }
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
                Text("Roda o relay embutido no app como serviço do macOS: continua no ar com o app fechado e volta sozinho no login. Escuta só no IP do Tailscale. Os dados (aparelhos pareados e itens) ficam em ~/Library/Application Support/idroid-relay e não são apagados ao desligar.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .formStyle(.grouped)
        .task { state = await RelayHost.currentState() }
        .onReceive(recheck) { _ in
            guard step == nil else { return }
            Task { state = await RelayHost.currentState() }
        }
        .confirmationDialog("Desligar o relay deste Mac?", isPresented: $confirmOff) {
            Button("Desligar", role: .destructive) { turnOff() }
        } message: {
            Text("Os aparelhos ficam sem relay até você religar (os dados são mantidos).")
        }
    }

    private func turnOn() {
        step = "Começando…"
        Task {
            do {
                _ = try await RelayHost.enable { step = $0 }
            } catch {
                AppState.alert("Não deu para ligar o relay", error.localizedDescription)
            }
            state = await RelayHost.currentState()
            step = nil
        }
    }

    private func turnOff() {
        step = "Parando o relay…"
        Task {
            do { try RelayHost.disable() } catch {
                AppState.alert("Não deu para desligar o relay", error.localizedDescription)
            }
            state = await RelayHost.currentState()
            step = nil
        }
    }
}
