import Foundation
import Combine
import AVFoundation
import FaderCore

struct FolderDescriptor: Identifiable, Hashable, Sendable {
    let id: UUID
    let name: String
    let url: URL
}

struct ImportProgress {
    var completed: Int
    var total: Int
    var fraction: Double { total > 0 ? Double(completed) / Double(total) : 0 }
}

struct RefreshSummary {
    var unchanged = 0
    var updated = 0
    var added = 0
    var total = 0
    var elapsed: TimeInterval = 0
}

struct RescanOutcome {
    var tracks: [Track]
    var previousCount: Int
    var needsConfirmation: Bool
    var missing: Int
}

enum LibraryError: LocalizedError {
    case unavailable
    case inventoryIncomplete(Int)
    case emptyInventory
    case inconsistentInventory
    case cacheUnavailable

    var errorDescription: String? {
        switch self {
        case .unavailable: return "Music folder is unavailable."
        case .inventoryIncomplete(let count):
            return "Refresh stopped: \(count) song(s) are missing from the folder. Nothing was removed."
        case .emptyInventory: return "Full Rescan stopped: the folder appears empty. Cache preserved."
        case .inconsistentInventory: return "Full Rescan stopped: the inventory changed while scanning. Cache preserved."
        case .cacheUnavailable: return "Smart Refresh requires an existing folder cache."
        }
    }
}

@MainActor
final class LibraryManager: ObservableObject {
    /// Extensions decodable by AVFoundation on iPhone. OGG/WMA/Opus are not
    /// included: iOS has no native decoder for them, so they are not indexed
    /// instead of appearing as broken rows.
    nonisolated static let audioExtensions: Set<String> = [
        "mp3", "m4a", "aac", "flac", "wav", "aiff", "aif", "mp4", "caf",
    ]

    @Published private(set) var tracksByFolder: [UUID: [Track]] = [:]
    @Published private(set) var progress: [UUID: ImportProgress] = [:]
    @Published private(set) var errors: [UUID: String] = [:]
    @Published private(set) var index: [Track] = []
    @Published private(set) var externalMetadata: [String: Track] = [:]

    private let access: FolderAccessStore
    private let artwork: ArtworkStore
    private let cacheDirectory: URL
    private var inFlight: Set<UUID> = []
    private var cacheMemory: [UUID: [Track]] = [:]

    init(access: FolderAccessStore, artwork: ArtworkStore = .shared) {
        self.access = access
        self.artwork = artwork
        self.cacheDirectory = FaderStorage.folderCacheDirectory
        try? FileManager.default.createDirectory(at: cacheDirectory, withIntermediateDirectories: true)
    }

    var folders: [FolderDescriptor] {
        access.records.compactMap { record in
            guard let url = access.url(for: record.id) else { return nil }
            return FolderDescriptor(id: record.id, name: record.name, url: url)
        }
    }

    func folder(for id: UUID) -> FolderDescriptor? { folders.first { $0.id == id } }

    func tracks(for folderID: UUID) -> [Track] { tracksByFolder[folderID] ?? [] }

    func totalTrackCount() -> Int { index.count }

    // MARK: - Caches

    private func cacheFile(for folderURL: URL) -> URL {
        let digest = FaderFiles.sha256Hex(Data(folderURL.standardizedFileURL.path.utf8))
        return cacheDirectory.appendingPathComponent(digest + ".json")
    }

    private struct CacheRecord: Codable {
        let folderID: UUID
        let folderPath: String
        let tracks: [Track]
    }

    private func loadCache(for folder: FolderDescriptor) -> [Track]? {
        if let memory = cacheMemory[folder.id] { return memory }
        guard let record = FaderFiles.readJSON(CacheRecord.self, from: cacheFile(for: folder.url)),
              record.folderPath == folder.url.path else { return nil }
        cacheMemory[folder.id] = record.tracks
        return record.tracks
    }

    private func saveCache(_ tracks: [Track], for folder: FolderDescriptor) {
        let record = CacheRecord(folderID: folder.id, folderPath: folder.url.path, tracks: tracks)
        try? FaderFiles.atomicWriteJSON(record, to: cacheFile(for: folder.url))
        cacheMemory[folder.id] = tracks
    }

    func removeCache(for folderID: UUID, url: URL? = nil) {
        if let folder = folder(for: folderID) {
            try? FileManager.default.removeItem(at: cacheFile(for: folder.url))
        } else if let url {
            try? FileManager.default.removeItem(at: cacheFile(for: url))
        }
        cacheMemory[folderID] = nil
        tracksByFolder[folderID] = nil
        rebuildIndex()
    }

    func loadCaches() async {
        for folder in folders {
            if let cached = loadCache(for: folder) {
                tracksByFolder[folder.id] = cached
            }
        }
        rebuildIndex()
    }

    // MARK: - Folder opening

    @discardableResult
    func openFolder(_ id: UUID, forceScan: Bool = false) async -> [Track] {
        guard let folder = folder(for: id) else { return [] }
        if !forceScan, let cached = loadCache(for: folder), !cached.isEmpty {
            tracksByFolder[id] = cached
            rebuildIndex()
            return cached
        }
        if inFlight.contains(id) {
            return tracksByFolder[id] ?? loadCache(for: folder) ?? []
        }
        inFlight.insert(id)
        errors[id] = nil
        progress[id] = ImportProgress(completed: 0, total: 0)
        defer {
            inFlight.remove(id)
            progress[id] = nil
        }
        do {
            let tracks = try await scan(folder: folder)
            tracksByFolder[id] = tracks
            saveCache(tracks, for: folder)
            rebuildIndex()
            return tracks
        } catch {
            errors[id] = error.localizedDescription
            if let cached = loadCache(for: folder) {
                tracksByFolder[id] = cached
            }
            rebuildIndex()
            return tracksByFolder[id] ?? []
        }
    }

    // MARK: - Scanning

    private nonisolated static func enumerate(_ folder: URL) throws -> [URL] {
        var isDirectory: ObjCBool = false
        guard FileManager.default.fileExists(atPath: folder.path, isDirectory: &isDirectory),
              isDirectory.boolValue else { throw LibraryError.unavailable }
        guard let enumerator = FileManager.default.enumerator(
            at: folder,
            includingPropertiesForKeys: [.isRegularFileKey],
            options: [.skipsHiddenFiles]
        ) else { throw LibraryError.unavailable }
        var files: [URL] = []
        var seen = Set<String>()
        for case let url as URL in enumerator {
            guard audioExtensions.contains(url.pathExtension.lowercased()) else { continue }
            let path = url.standardizedFileURL.path
            guard seen.insert(path).inserted else { continue }
            files.append(url)
        }
        return files
    }

    private func scan(folder: FolderDescriptor) async throws -> [Track] {
        _ = access.ensureAccess(to: folder.url)
        let files = try await Task.detached(priority: .userInitiated) {
            try Self.enumerate(folder.url)
        }.value
        var results = Array<Track?>(repeating: nil, count: files.count)
        var completed = 0
        progress[folder.id] = ImportProgress(completed: 0, total: files.count)

        await withTaskGroup(of: (Int, Track).self) { group in
            var next = 0
            for _ in 0..<min(2, files.count) {
                let index = next
                let file = files[index]
                group.addTask { [weak self] in
                    guard let self else {
                        return (index, Track(path: file.path,
                                             title: file.lastPathComponent,
                                             artist: "Unknown"))
                    }
                    return (index, await self.makeTrack(url: file))
                }
                next += 1
            }
            for await (index, track) in group {
                results[index] = track
                completed += 1
                progress[folder.id] = ImportProgress(completed: completed, total: files.count)
                if next < files.count {
                    let index = next
                    let file = files[index]
                    group.addTask { [weak self] in
                        guard let self else {
                            return (index, Track(path: file.path,
                                                 title: file.lastPathComponent,
                                                 artist: "Unknown"))
                        }
                        return (index, await self.makeTrack(url: file))
                    }
                    next += 1
                }
            }
        }
        let tracks = results.compactMap { $0 }.sorted {
            let a = $0.artist + " " + $0.title
            let b = $1.artist + " " + $1.title
            let result = a.localizedCaseInsensitiveCompare(b)
            return result == .orderedSame ? $0.path < $1.path : result == .orderedAscending
        }
        return tracks
    }

    func makeTrack(url: URL) async -> Track {
        _ = access.ensureAccess(to: url)
        let base = url.deletingPathExtension().lastPathComponent
        let split = Self.splitName(base)
        let ext = url.pathExtension.uppercased()
        var track = Track(url: url, title: split.title, artist: split.artist, album: "")
        track.format = ext
        let values = try? url.resourceValues(forKeys: [.fileSizeKey, .contentModificationDateKey])
        track.fileSize = Int64(values?.fileSize ?? 0)
        track.modified = values?.contentModificationDate?.timeIntervalSince1970 ?? 0

        let asset = AVURLAsset(url: url)
        if let duration = try? await asset.load(.duration) {
            let seconds = CMTimeGetSeconds(duration)
            if seconds.isFinite, seconds > 0 { track.duration = seconds }
        }
        var metadata = (try? await asset.load(.commonMetadata)) ?? []
        if metadata.isEmpty, ext == "FLAC" {
            metadata = (try? await asset.load(.metadata)) ?? []
        }
        for item in metadata {
            guard let common = item.commonKey?.rawValue else { continue }
            if common == "artwork" {
                if let data = try? await item.load(.dataValue),
                   let key = artwork.store(data) {
                    track.artworkKey = key
                }
                continue
            }
            guard ["title", "artist", "albumName"].contains(common),
                  let value = try? await item.load(.stringValue) else { continue }
            let text = value.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !text.isEmpty else { continue }
            switch common {
            case "title": track.title = text
            case "artist": track.artist = text
            case "albumName": track.album = text
            default: break
            }
        }
        if track.artworkKey == nil {
            let embedded = ID3ArtworkReader.extractArtwork(from: url)
                ?? (ext == "FLAC" ? FLACArtworkReader.extractArtwork(from: url) : nil)
            if let embedded, let key = artwork.store(embedded) {
                track.artworkKey = key
            }
        }
        if track.duration <= 0 {
            if let file = try? AVAudioFile(forReading: url) {
                let rate = file.processingFormat.sampleRate
                if rate > 0 { track.duration = Double(file.length) / rate }
            }
        }
        return track
    }

    func trackInfo(for paths: [String]) async -> [Track] {
        var known = Dictionary(uniqueKeysWithValues: index.map { ($0.normalizedPath, $0) })
        for (key, value) in externalMetadata { known[key] = value }
        var result: [Track] = []
        for path in paths {
            let resolved = URL(fileURLWithPath: path).standardizedFileURL
            if let track = known[resolved.path] {
                result.append(track)
                continue
            }
            guard Self.audioExtensions.contains(resolved.pathExtension.lowercased()) else { continue }
            _ = access.ensureAccess(to: resolved)
            guard FileManager.default.fileExists(atPath: resolved.path) else { continue }
            let track = await makeTrack(url: resolved)
            externalMetadata[resolved.path] = track
            result.append(track)
        }
        rebuildIndex()
        return result
    }

    // MARK: - Smart Refresh / Full Rescan

    private struct InventoryEntry: Sendable {
        let url: URL
        let size: Int64
        let modified: Double
    }

    private nonisolated static func inventory(_ folder: URL) throws -> [String: InventoryEntry] {
        var isDirectory: ObjCBool = false
        guard FileManager.default.fileExists(atPath: folder.path, isDirectory: &isDirectory),
              isDirectory.boolValue else { throw LibraryError.unavailable }
        guard let enumerator = FileManager.default.enumerator(
            at: folder,
            includingPropertiesForKeys: [.isRegularFileKey, .fileSizeKey, .contentModificationDateKey],
            options: [.skipsHiddenFiles]
        ) else { throw LibraryError.unavailable }
        var result: [String: InventoryEntry] = [:]
        for case let url as URL in enumerator {
            guard audioExtensions.contains(url.pathExtension.lowercased()) else { continue }
            let values = try url.resourceValues(forKeys: [.isRegularFileKey, .fileSizeKey, .contentModificationDateKey])
            guard values.isRegularFile == true,
                  let size = values.fileSize,
                  let modified = values.contentModificationDate else { continue }
            let path = url.standardizedFileURL.path
            result[path] = InventoryEntry(url: url, size: Int64(size), modified: modified.timeIntervalSince1970)
        }
        return result
    }

    @discardableResult
    func smartRefresh(_ id: UUID) async throws -> RefreshSummary {
        guard let folder = folder(for: id), let cached = loadCache(for: folder) else {
            throw LibraryError.cacheUnavailable
        }
        let started = Date()
        let inventory = try await Task.detached { try Self.inventory(folder.url) }.value
        var missing = 0
        for track in cached where inventory[track.normalizedPath] == nil { missing += 1 }
        guard missing == 0 else { throw LibraryError.inventoryIncomplete(missing) }
        var summary = RefreshSummary()
        summary.total = inventory.count
        var tracks: [Track] = []
        for (path, entry) in inventory {
            if let previous = cached.first(where: { $0.normalizedPath == path }),
               previous.fileSize == entry.size,
               abs(previous.modified - entry.modified) < 1 {
                tracks.append(previous)
                summary.unchanged += 1
            } else if cached.contains(where: { $0.normalizedPath == path }) {
                tracks.append(await makeTrack(url: entry.url))
                summary.updated += 1
            } else {
                tracks.append(await makeTrack(url: entry.url))
                summary.added += 1
            }
        }
        tracks.sort { ($0.artist + $0.title).localizedCaseInsensitiveCompare($1.artist + $1.title) == .orderedAscending }
        tracksByFolder[id] = tracks
        saveCache(tracks, for: folder)
        errors[id] = nil
        summary.elapsed = Date().timeIntervalSince(started)
        rebuildIndex()
        return summary
    }

    func fullRescan(_ id: UUID, confirmReduction: Bool = false) async throws -> RescanOutcome {
        guard let folder = folder(for: id) else { throw LibraryError.unavailable }
        let before = try await Task.detached { try Self.inventory(folder.url) }.value
        guard !before.isEmpty else { throw LibraryError.emptyInventory }
        let tracks = try await scan(folder: folder)
        let after = try await Task.detached { try Self.inventory(folder.url) }.value
        guard Set(before.keys) == Set(after.keys), after.count == tracks.count else {
            throw LibraryError.inconsistentInventory
        }
        let previous = tracksByFolder[id]?.count ?? loadCache(for: folder)?.count ?? 0
        if !confirmReduction, previous > 0, tracks.count < previous {
            return RescanOutcome(tracks: tracks, previousCount: previous,
                                 needsConfirmation: true, missing: previous - tracks.count)
        }
        tracksByFolder[id] = tracks
        saveCache(tracks, for: folder)
        errors[id] = nil
        rebuildIndex()
        return RescanOutcome(tracks: tracks, previousCount: previous,
                             needsConfirmation: false, missing: 0)
    }

    // MARK: - Index

    func rebuildIndex() {
        var map: [String: Track] = [:]
        for tracks in tracksByFolder.values {
            for track in tracks where map[track.normalizedPath] == nil {
                map[track.normalizedPath] = track
            }
        }
        for (path, track) in externalMetadata where map[path] == nil {
            map[path] = track
        }
        index = map.values.sorted {
            let a = $0.artist + " " + $0.title
            let b = $1.artist + " " + $1.title
            let result = a.localizedCaseInsensitiveCompare(b)
            return result == .orderedSame ? $0.path < $1.path : result == .orderedAscending
        }
    }

    nonisolated static func splitName(_ name: String) -> (title: String, artist: String) {
        if let range = name.range(of: " - ") {
            let artist = String(name[..<range.lowerBound]).trimmingCharacters(in: .whitespaces)
            let title = String(name[range.upperBound...]).trimmingCharacters(in: .whitespaces)
            if !artist.isEmpty && !title.isEmpty { return (title: title, artist: artist) }
        }
        return (title: name, artist: "Unknown")
    }
}

extension Array {
    func chunked(into size: Int) -> [[Element]] {
        guard size > 0 else { return [] }
        return stride(from: 0, to: count, by: size).map {
            Array(self[$0..<Swift.min($0 + size, count)])
        }
    }
}
