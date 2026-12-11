import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

/// Files picked in Files, Photos or dragged in from another app are only
/// readable briefly (security scope, or a temp file the system deletes when
/// the callback returns). Uploads take longer, so each one is copied into
/// tmp/Idroid/outgoing/<uuid>/<name> first.
enum LocalCopies {

    /// From `fileImporter`: security-scoped URLs.
    static func make(_ urls: [URL]) -> [URL] {
        urls.compactMap { url in
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            return try? copy(url, named: url.lastPathComponent)
        }
    }

    /// From a drop: whatever file each provider can hand over.
    static func make(_ providers: [NSItemProvider]) async -> [URL] {
        var urls: [URL] = []
        for provider in providers {
            if let url = await load(provider) { urls.append(url) }
        }
        return urls
    }

    /// From `PhotosPicker`.
    static func make(_ items: [PhotosPickerItem]) async -> [URL] {
        var urls: [URL] = []
        for item in items {
            if let file = try? await item.loadTransferable(type: PickedFile.self) { urls.append(file.url) }
        }
        return urls
    }

    private static func load(_ provider: NSItemProvider) async -> URL? {
        // Prefer a concrete file type over generic ones like public.data.
        let types = provider.registeredTypeIdentifiers
        guard let type = types.first(where: { UTType($0)?.conforms(to: .data) == true || UTType($0)?.conforms(to: .package) == true }) ?? types.first else {
            return nil
        }
        let suggestedName = provider.suggestedName
        return await withCheckedContinuation { continuation in
            _ = provider.loadFileRepresentation(forTypeIdentifier: type) { url, _ in
                guard let url else { return continuation.resume(returning: nil) }
                var name = url.lastPathComponent
                if let suggested = suggestedName, !suggested.isEmpty {
                    let ext = UTType(type)?.preferredFilenameExtension ?? url.pathExtension
                    name = suggested.hasSuffix(".\(ext)") || ext.isEmpty ? suggested : "\(suggested).\(ext)"
                }
                continuation.resume(returning: try? copy(url, named: name))
            }
        }
    }

    static func copy(_ url: URL, named name: String) throws -> URL {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("Idroid/outgoing", isDirectory: true)
            .appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let destination = dir.appendingPathComponent(name)
        try FileManager.default.copyItem(at: url, to: destination)
        return destination
    }
}

/// A photo or video from the library, as a file with its original name.
private struct PickedFile: Transferable {
    let url: URL

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(importedContentType: .movie) { try PickedFile(url: LocalCopies.copy($0.file, named: $0.file.lastPathComponent)) }
        FileRepresentation(importedContentType: .image) { try PickedFile(url: LocalCopies.copy($0.file, named: $0.file.lastPathComponent)) }
        FileRepresentation(importedContentType: .data) { try PickedFile(url: LocalCopies.copy($0.file, named: $0.file.lastPathComponent)) }
    }
}
