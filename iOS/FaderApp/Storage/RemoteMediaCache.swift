import Foundation
import Combine
import FaderCore

struct CachedRemoteTrack: Codable {
    var title: String?
    var artist: String?
    var album: String?
    var duration: Double = 0
    var artworkKey: String?
}

struct CachedRemoteFolder: Codable {
    var artworkKey: String?
    var checked = false
}

/// Persistent metadata/artwork cache for WebDAV shares, equivalent to Android's
/// RemoteLibrary cover/duration caches. Cover bytes live in ArtworkStore; this
/// file only keeps the cheap URL -> artwork key/duration mappings so reopening
/// a folder never downloads the same cover or probes the same track again.
@MainActor
final class RemoteMediaCache {
    private var tracks: [String: CachedRemoteTrack] = [:]
    private var folders: [String: CachedRemoteFolder] = [:]
    private let fileURL = FaderStorage.directory.appendingPathComponent("RemoteMediaCache.json")
    private var saveTask: Task<Void, Never>?

    init() {
        guard let payload = FaderFiles.readJSON(CachePayload.self, from: fileURL) else { return }
        tracks = payload.tracks
        folders = payload.folders
    }

    func track(for url: String) -> CachedRemoteTrack? {
        guard let cached = tracks[url] else { return nil }
        if let key = cached.artworkKey, !ArtworkStore.shared.exists(key) { return nil }
        return cached
    }

    func isKnown(_ url: String) -> Bool { tracks[url] != nil }

    func update(_ track: Track) {
        guard let url = track.remoteURL else { return }
        var cached = tracks[url] ?? CachedRemoteTrack()
        if !track.title.isEmpty { cached.title = track.title }
        if !track.artist.isEmpty { cached.artist = track.artist }
        if !track.album.isEmpty { cached.album = track.album }
        if track.duration > 0 { cached.duration = track.duration }
        if let key = track.artworkKey, ArtworkStore.shared.exists(key) { cached.artworkKey = key }
        tracks[url] = cached
        scheduleSave()
    }

    func folderCover(for folderURL: String) -> String? {
        guard let cached = folders[folderURL], cached.checked,
              let key = cached.artworkKey, ArtworkStore.shared.exists(key) else { return nil }
        return key
    }

    func folderWasChecked(_ folderURL: String) -> Bool {
        folders[folderURL]?.checked == true
    }

    func setFolderCover(_ key: String?, for folderURL: String) {
        var cached = folders[folderURL] ?? CachedRemoteFolder()
        cached.artworkKey = key
        cached.checked = true
        folders[folderURL] = cached
        scheduleSave()
    }

    func removeAll() {
        tracks.removeAll()
        folders.removeAll()
        saveNow()
    }

    private func scheduleSave() {
        saveTask?.cancel()
        saveTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 700_000_000)
            guard !Task.isCancelled else { return }
            self?.saveNow()
        }
    }

    private func saveNow() {
        let payload = CachePayload(tracks: tracks, folders: folders)
        try? FaderFiles.atomicWriteJSON(payload, to: fileURL)
    }

    private struct CachePayload: Codable {
        var tracks: [String: CachedRemoteTrack]
        var folders: [String: CachedRemoteFolder]
    }
}
