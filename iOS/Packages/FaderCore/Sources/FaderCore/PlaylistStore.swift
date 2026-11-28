import Foundation

public struct PlaylistStore: Sendable {
    public let fileURL: URL
    public let previousURL: URL
    private var playlists: [FaderPlaylist]

    public init(fileURL: URL, previousURL: URL) {
        self.fileURL = fileURL
        self.previousURL = previousURL
        self.playlists = Self.load(fileURL: fileURL, previousURL: previousURL)
    }

    public var all: [FaderPlaylist] { playlists }

    public func find(_ id: UUID) -> FaderPlaylist? { playlists.first { $0.id == id } }

    private static func load(fileURL: URL, previousURL: URL) -> [FaderPlaylist] {
        for url in [fileURL, previousURL] {
            if let value = FaderFiles.readJSON([FaderPlaylist].self, from: url) {
                return value.map {
                    var seen = Set<String>()
                    return FaderPlaylist(id: $0.id, name: $0.name,
                                         trackPaths: $0.trackPaths.filter { seen.insert($0).inserted })
                }
            }
        }
        return []
    }

    public mutating func flush() throws {
        if let current = FaderFiles.readJSON([FaderPlaylist].self, from: fileURL) {
            try? FaderFiles.atomicWriteJSON(current, to: previousURL)
        }
        try FaderFiles.atomicWriteJSON(playlists, to: fileURL)
    }

    @discardableResult
    public mutating func create(name: String) -> FaderPlaylist? {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        let playlist = FaderPlaylist(name: trimmed)
        playlists.append(playlist)
        try? flush()
        return playlist
    }

    public mutating func rename(_ id: UUID, to name: String) -> Bool {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let index = playlists.firstIndex(where: { $0.id == id }) else { return false }
        playlists[index].name = trimmed
        try? flush()
        return true
    }

    public mutating func remove(_ id: UUID) -> Bool {
        guard let index = playlists.firstIndex(where: { $0.id == id }) else { return false }
        playlists.remove(at: index)
        try? flush()
        return true
    }

    @discardableResult
    public mutating func addPaths(_ id: UUID, paths: [String], slot: Int? = nil) -> Int {
        guard let index = playlists.firstIndex(where: { $0.id == id }) else { return 0 }
        var existing = Set(playlists[index].trackPaths)
        let start = min(max(0, slot ?? playlists[index].trackPaths.count), playlists[index].trackPaths.count)
        var insertion = start
        var added = 0
        for path in paths {
            guard existing.insert(path).inserted else { continue }
            playlists[index].trackPaths.insert(path, at: insertion)
            insertion += 1
            added += 1
        }
        if added > 0 { try? flush() }
        return added
    }

    public mutating func removeIndexes(_ id: UUID, indexes: Set<Int>) -> Int {
        guard let index = playlists.firstIndex(where: { $0.id == id }) else { return 0 }
        let sorted = indexes.filter { playlists[index].trackPaths.indices.contains($0) }.sorted(by: >)
        for item in sorted { playlists[index].trackPaths.remove(at: item) }
        if !sorted.isEmpty { try? flush() }
        return sorted.count
    }

    public mutating func removeMissing(_ id: UUID, missing: Set<String>) -> Int {
        guard let index = playlists.firstIndex(where: { $0.id == id }) else { return 0 }
        let before = playlists[index].trackPaths.count
        playlists[index].trackPaths.removeAll { missing.contains($0) }
        let removed = before - playlists[index].trackPaths.count
        if removed > 0 { try? flush() }
        return removed
    }

    public mutating func reorder(_ id: UUID, source: String, destination: String, after: Bool) -> Bool {
        guard let index = playlists.firstIndex(where: { $0.id == id }) else { return false }
        let original = playlists[index].trackPaths
        guard original.contains(source),
              let destinationIndex = original.firstIndex(of: destination) else { return false }
        let slot = destinationIndex + (after ? 1 : 0)
        guard let reordered = FaderReorderEngine.reorder(original, moving: source, toInsertionSlot: slot) else {
            return false
        }
        playlists[index].trackPaths = reordered
        try? flush()
        return true
    }

    public mutating func setPaths(_ id: UUID, paths: [String]) {
        guard let index = playlists.firstIndex(where: { $0.id == id }) else { return }
        var seen = Set<String>()
        playlists[index].trackPaths = paths.filter { seen.insert($0).inserted }
        try? flush()
    }
}
