import Foundation

/// One playable item. Track identity is regenerated on session restore, while
/// the file path is the persistent identity used by queues and playlists.
public struct Track: Identifiable, Codable, Hashable, Sendable {
    public var id: UUID
    public var path: String
    public var title: String
    public var artist: String
    public var album: String
    public var duration: Double
    public var format: String
    public var artworkKey: String?
    public var fileSize: Int64
    public var modified: Double
    /// Present for WebDAV/remote tracks. Local tracks leave this nil and keep
    /// their file URL in `path`.
    public var remoteURL: String?

    public var isRemote: Bool { remoteURL != nil }

    public var url: URL {
        if let remoteURL, let remote = URL(string: remoteURL) { return remote }
        return URL(fileURLWithPath: path)
    }

    public var normalizedPath: String {
        if isRemote { return path }
        return url.standardizedFileURL.path
    }

    public var fileName: String { url.lastPathComponent }

    public init(
        id: UUID = UUID(),
        path: String,
        title: String,
        artist: String,
        album: String = "",
        duration: Double = 0,
        format: String = "",
        artworkKey: String? = nil,
        fileSize: Int64 = 0,
        modified: Double = 0,
        remoteURL: String? = nil
    ) {
        self.id = id
        self.path = path
        self.title = title
        self.artist = artist
        self.album = album
        self.duration = duration
        self.format = format
        self.artworkKey = artworkKey
        self.fileSize = fileSize
        self.modified = modified
        self.remoteURL = remoteURL
    }

    public init(url: URL, title: String, artist: String, album: String = "") {
        self.init(path: url.standardizedFileURL.path, title: title, artist: artist, album: album,
                  format: url.pathExtension.uppercased())
    }

    public init(remoteURL: String, title: String, artist: String, album: String = "",
                duration: Double = 0, artworkKey: String? = nil) {
        let clean = URL(string: remoteURL)?.pathExtension.uppercased() ?? ""
        self.init(path: remoteURL, title: title, artist: artist, album: album,
                  duration: duration, format: clean, artworkKey: artworkKey,
                  remoteURL: remoteURL)
    }

    private enum CodingKeys: String, CodingKey {
        case id, path, title, artist, album, duration, format, artworkKey, fileSize, modified, remoteURL
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = (try? c.decode(UUID.self, forKey: .id)) ?? UUID()
        path = try c.decode(String.self, forKey: .path)
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        artist = try c.decodeIfPresent(String.self, forKey: .artist) ?? "Unknown"
        album = try c.decodeIfPresent(String.self, forKey: .album) ?? ""
        duration = try c.decodeIfPresent(Double.self, forKey: .duration) ?? 0
        format = try c.decodeIfPresent(String.self, forKey: .format) ?? ""
        artworkKey = try c.decodeIfPresent(String.self, forKey: .artworkKey)
        fileSize = try c.decodeIfPresent(Int64.self, forKey: .fileSize) ?? 0
        modified = try c.decodeIfPresent(Double.self, forKey: .modified) ?? 0
        remoteURL = try c.decodeIfPresent(String.self, forKey: .remoteURL)
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .id)
        try c.encode(path, forKey: .path)
        try c.encode(title, forKey: .title)
        try c.encode(artist, forKey: .artist)
        try c.encode(album, forKey: .album)
        try c.encode(duration, forKey: .duration)
        try c.encode(format, forKey: .format)
        try c.encodeIfPresent(artworkKey, forKey: .artworkKey)
        try c.encode(fileSize, forKey: .fileSize)
        try c.encode(modified, forKey: .modified)
        try c.encodeIfPresent(remoteURL, forKey: .remoteURL)
    }

    public func with(id: UUID = UUID()) -> Track {
        var copy = self
        copy.id = id
        return copy
    }
}

public enum RepeatMode: String, Codable, CaseIterable, Identifiable, Sendable {
    case off
    case all
    case one

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .off: return "Repeat off"
        case .all: return "Repeat all"
        case .one: return "Repeat one"
        }
    }

    public var symbol: String {
        self == .one ? "repeat.1" : "repeat"
    }
}

public struct FaderPlaylist: Identifiable, Codable, Hashable, Sendable {
    public var id: UUID
    public var name: String
    public var trackPaths: [String]

    public init(id: UUID = UUID(), name: String, trackPaths: [String] = []) {
        self.id = id
        self.name = name
        self.trackPaths = trackPaths
    }
}

public struct PlaybackSnapshot: Codable, Sendable {
    public var queue: [Track]
    public var folderTracks: [Track]
    public var isFolderPlayback: Bool
    public var currentIndex: Int
    public var shuffle: Bool
    public var repeatMode: RepeatMode

    public init(queue: [Track], folderTracks: [Track], isFolderPlayback: Bool,
                currentIndex: Int, shuffle: Bool, repeatMode: RepeatMode) {
        self.queue = queue
        self.folderTracks = folderTracks
        self.isFolderPlayback = isFolderPlayback
        self.currentIndex = currentIndex
        self.shuffle = shuffle
        self.repeatMode = repeatMode
    }
}

public enum PlaybackSourceKind: String, Codable, Sendable {
    case queue
    case folder
    case playlist
    case files
    case remote
    case radio
    case none
}

public struct PlaybackSource: Equatable, Sendable {
    public var kind: PlaybackSourceKind
    public var name: String
    public var identifier: String

    public init(kind: PlaybackSourceKind = .none, name: String = "", identifier: String = "") {
        self.kind = kind
        self.name = name
        self.identifier = identifier
    }
}

public struct AudioFolderRecord: Identifiable, Codable, Hashable, Sendable {
    public var id: UUID
    public var name: String
    public var pathHint: String
    public var bookmark: Data
    public var addedAt: Date

    public init(id: UUID = UUID(), name: String, pathHint: String, bookmark: Data, addedAt: Date = Date()) {
        self.id = id
        self.name = name
        self.pathHint = pathHint
        self.bookmark = bookmark
        self.addedAt = addedAt
    }
}
