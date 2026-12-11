import SwiftUI

/// Everything other devices sent to this iPad that's still on the relay.
struct InboxView: View {
    @EnvironmentObject var appState: AppState
    @State private var confirmClear = false

    var body: some View {
        Group {
            if appState.inbox.isEmpty {
                ContentUnavailableView {
                    Label("Nothing received", systemImage: "tray")
                } description: {
                    Text("Files and text sent from your other devices show up here.")
                } actions: {
                    Button("Send Something") { appState.section = .send }
                }
            } else {
                List {
                    ForEach(appState.inbox) { item in
                        InboxRow(item: item)
                    }
                    Section {
                    } footer: {
                        Text("Items are kept on the relay for 7 days.")
                    }
                }
            }
        }
        .navigationTitle("Inbox")
        .refreshable { appState.refreshInbox() }
        .toolbar {
            ToolbarItemGroup(placement: .primaryAction) {
                Button { appState.refreshInbox() } label: {
                    Label("Refresh", systemImage: "arrow.clockwise")
                }
                Button { appState.save(appState.inbox) } label: {
                    Label("Save All", systemImage: "square.and.arrow.down.on.square")
                }
                .disabled(appState.inbox.isEmpty)
                Button { confirmClear = true } label: {
                    Label("Clear", systemImage: "trash")
                }
                .disabled(appState.inbox.isEmpty)
            }
        }
        .confirmationDialog("Delete all \(appState.inbox.count) items from the inbox?", isPresented: $confirmClear, titleVisibility: .visible) {
            Button("Delete All", role: .destructive) { appState.clearInbox() }
        }
    }
}

private struct InboxRow: View {
    @EnvironmentObject var appState: AppState
    let item: ItemMeta

    var body: some View {
        Button { appState.open(item) } label: {
            HStack(spacing: 12) {
                Image(systemName: item.symbolName)
                    .font(.title3)
                    .foregroundStyle(Color.idroidIndigo)
                    .frame(width: 40, height: 40)
                    .background(Color.idroidIndigo.opacity(0.12), in: RoundedRectangle(cornerRadius: 9))

                VStack(alignment: .leading, spacing: 2) {
                    Text(item.displayTitle)
                        .font(.body.weight(.medium))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                        .truncationMode(.middle)
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }

                Spacer()

                if item.isCopyable {
                    Button { appState.copyToClipboard(item) } label: {
                        Image(systemName: "doc.on.doc").frame(width: 32, height: 32)
                    }
                    .buttonStyle(.borderless)
                }
                Button { appState.save([item]) } label: {
                    Image(systemName: "square.and.arrow.up").frame(width: 32, height: 32)
                }
                .buttonStyle(.borderless)
            }
            .padding(.vertical, 4)
        }
        .contextMenu {
            Button { appState.open(item) } label: { Label("Open", systemImage: "eye") }
            Button { appState.save([item]) } label: { Label("Save or Share…", systemImage: "square.and.arrow.up") }
            if item.isCopyable {
                Button { appState.copyToClipboard(item) } label: { Label("Copy", systemImage: "doc.on.doc") }
            }
            Divider()
            Button(role: .destructive) { appState.deleteItem(item) } label: { Label("Delete", systemImage: "trash") }
        }
        .swipeActions {
            Button(role: .destructive) { appState.deleteItem(item) } label: { Label("Delete", systemImage: "trash") }
        }
    }

    private var subtitle: String {
        var parts = ["from \(appState.deviceName(for: item.senderID))"]
        if item.kind != ItemKind.text {
            parts.append(ByteCountFormatter.string(fromByteCount: item.size, countStyle: .file))
        }
        if let date = item.createdDate {
            parts.append(date.formatted(.relative(presentation: .named)))
        }
        return parts.joined(separator: " · ")
    }
}
