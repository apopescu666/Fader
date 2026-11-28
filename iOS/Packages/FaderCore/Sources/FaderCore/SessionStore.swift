import Foundation

public struct SessionStore: Sendable {
    public let fileURL: URL
    public init(fileURL: URL) { self.fileURL = fileURL }

    public func load() -> PlaybackSnapshot? {
        FaderFiles.readJSON(PlaybackSnapshot.self, from: fileURL)
    }

    public func save(_ snapshot: PlaybackSnapshot) {
        try? FaderFiles.atomicWriteJSON(snapshot, to: fileURL)
    }

    public func clear() {
        try? FileManager.default.removeItem(at: fileURL)
    }
}
