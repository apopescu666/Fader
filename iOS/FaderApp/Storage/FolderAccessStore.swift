import Foundation
import SwiftUI
import FaderCore

enum FolderAccessError: LocalizedError {
    case bookmarkFailed
    case inaccessible

    var errorDescription: String? {
        switch self {
        case .bookmarkFailed: return "Fader could not remember this folder. Choose it again from Files."
        case .inaccessible: return "This folder is no longer available. Re-add it from Files."
        }
    }
}

/// Security-scoped folders imported with the Files picker. A bookmark is the
/// iOS equivalent of the macOS saved folder URL; files stay in place.
struct FileBookmarkRecord: Identifiable, Codable, Hashable {
    var id: UUID
    var path: String
    var bookmark: Data
    var addedAt: Date

    init(id: UUID = UUID(), path: String, bookmark: Data, addedAt: Date = Date()) {
        self.id = id
        self.path = path
        self.bookmark = bookmark
        self.addedAt = addedAt
    }
}

@MainActor
final class FolderAccessStore: ObservableObject {
    @Published private(set) var records: [AudioFolderRecord] = []
    @Published private(set) var files: [FileBookmarkRecord] = []
    private var urls: [UUID: URL] = [:]
    private var fileURLs: [String: URL] = [:]
    private var temporaryURLs: [URL] = []
    private let fileURL = FaderStorage.foldersURL
    private let filesURL = FaderStorage.directory.appendingPathComponent("Files.json")

    init() {
        FaderStorage.prepare()
        load()
        loadFiles()
        resolveAll()
    }

    private func load() {
        records = FaderFiles.readJSON([AudioFolderRecord].self, from: fileURL) ?? []
    }

    private func save() {
        try? FaderFiles.atomicWriteJSON(records, to: fileURL)
    }

    private func loadFiles() {
        files = FaderFiles.readJSON([FileBookmarkRecord].self, from: filesURL) ?? []
        for record in files {
            var stale = false
            guard let url = try? URL(resolvingBookmarkData: record.bookmark,
                                     options: [.withoutUI], relativeTo: nil,
                                     bookmarkDataIsStale: &stale) else { continue }
            _ = url.startAccessingSecurityScopedResource()
            fileURLs[record.path] = url
        }
    }

    private func saveFiles() {
        try? FaderFiles.atomicWriteJSON(files, to: filesURL)
    }

    /// Persists access to a file picked in Files so queue/playlist entries keep
    /// working after relaunch. A folder bookmark grants access to its children.
    func rememberFile(_ url: URL) {
        let path = url.standardizedFileURL.path
        if fileURLs[path] != nil { return }
        _ = url.startAccessingSecurityScopedResource()
        guard let bookmark = try? url.bookmarkData(options: .minimalBookmark,
                                                   includingResourceValuesForKeys: nil,
                                                   relativeTo: nil) else {
            temporaryURLs.append(url)
            return
        }
        let record = FileBookmarkRecord(path: path, bookmark: bookmark)
        files.append(record)
        fileURLs[path] = url
        saveFiles()
    }

    private func resolveAll() {
        var resolved: [AudioFolderRecord] = []
        for record in records {
            guard let resolvedURL = resolve(record) else {
                resolved.append(record)
                continue
            }
            urls[record.id] = resolvedURL
            resolved.append(record)
        }
        records = resolved
        save()
    }

    private func resolve(_ record: AudioFolderRecord) -> URL? {
        var stale = false
        guard let url = try? URL(resolvingBookmarkData: record.bookmark,
                                 options: [.withoutUI],
                                 relativeTo: nil,
                                 bookmarkDataIsStale: &stale) else {
            return FileManager.default.fileExists(atPath: record.pathHint)
                ? URL(fileURLWithPath: record.pathHint, isDirectory: true) : nil
        }
        _ = url.startAccessingSecurityScopedResource()
        if stale, let refreshed = try? url.bookmarkData(options: .minimalBookmark,
                                                       includingResourceValuesForKeys: nil,
                                                       relativeTo: nil) {
            if let index = records.firstIndex(where: { $0.id == record.id }) {
                records[index].bookmark = refreshed
                records[index].pathHint = url.path
                save()
            }
        }
        return url
    }

    func addFolder(_ url: URL) throws -> AudioFolderRecord {
        guard url.startAccessingSecurityScopedResource() else {
            throw FolderAccessError.inaccessible
        }
        guard let bookmark = try? url.bookmarkData(options: .minimalBookmark,
                                                   includingResourceValuesForKeys: nil,
                                                   relativeTo: nil) else {
            throw FolderAccessError.bookmarkFailed
        }
        let record = AudioFolderRecord(
            name: url.lastPathComponent,
            pathHint: url.path,
            bookmark: bookmark
        )
        records.append(record)
        urls[record.id] = url
        save()
        return record
    }

    func remove(_ id: UUID) {
        records.removeAll { $0.id == id }
        urls[id] = nil
        save()
    }

    func url(for id: UUID) -> URL? { urls[id] }

    func record(for id: UUID) -> AudioFolderRecord? { records.first { $0.id == id } }

    /// Ensures a security-scoped URL remains accessible for the app lifetime.
    @discardableResult
    func ensureAccess(to url: URL) -> Bool {
        if url.startAccessingSecurityScopedResource() { return true }
        // A URL inside an already-open folder does not need its own scope.
        for folder in urls.values where url.path.hasPrefix(folder.path + "/") {
            return true
        }
        if let remembered = fileURLs[url.standardizedFileURL.path] {
            _ = remembered.startAccessingSecurityScopedResource()
            return true
        }
        return FileManager.default.isReadableFile(atPath: url.path)
    }

    func activateTemporary(_ url: URL) {
        _ = url.startAccessingSecurityScopedResource()
        if !temporaryURLs.contains(where: { $0.path == url.path }) {
            temporaryURLs.append(url)
        }
    }

    func folderURLs() -> [(UUID, URL)] {
        records.compactMap { record in urls[record.id].map { (record.id, $0) } }
    }
}
