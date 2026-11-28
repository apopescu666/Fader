import Foundation
import Combine
import FaderCore

struct FavoriteTrack: Identifiable, Codable, Hashable {
    var path: String
    var remoteURL: String?
    var title: String
    var artist: String
    var album: String
    var duration: Double
    var artworkKey: String?
    var folderName: String
    var folderURL: String

    var id: String { path }
    var isRemote: Bool { remoteURL != nil }

    init(track: Track, folderName: String, folderURL: String) {
        path = track.path
        remoteURL = track.remoteURL
        title = track.title
        artist = track.artist
        album = track.album
        duration = track.duration
        artworkKey = track.artworkKey
        self.folderName = folderName
        self.folderURL = folderURL
    }

    var track: Track {
        if let remoteURL {
            return Track(path: path, title: title, artist: artist, album: album,
                         duration: duration, artworkKey: artworkKey,
                         remoteURL: remoteURL)
        }
        return Track(path: path, title: title, artist: artist, album: album,
                     duration: duration, artworkKey: artworkKey)
    }
}

@MainActor
final class MusicFavorites: ObservableObject {
    @Published private(set) var items: [FavoriteTrack] = []
    private let fileURL = FaderStorage.directory.appendingPathComponent("Favorites.json")

    init() {
        items = FaderFiles.readJSON([FavoriteTrack].self, from: fileURL) ?? []
    }

    func isFavorite(_ path: String) -> Bool {
        items.contains { $0.path == path }
    }

    @discardableResult
    func toggle(_ track: Track, folderName: String, folderURL: String) -> Bool {
        if let index = items.firstIndex(where: { $0.path == track.path }) {
            items.remove(at: index)
            save()
            return false
        }
        items.append(FavoriteTrack(track: track, folderName: folderName, folderURL: folderURL))
        save()
        return true
    }

    func remove(_ path: String) {
        items.removeAll { $0.path == path }
        save()
    }

    func remove(_ paths: Set<String>) {
        items.removeAll { paths.contains($0.path) }
        save()
    }

    func clear() {
        items.removeAll()
        save()
    }

    var tracks: [Track] { items.map(\.track) }

    private func save() {
        try? FaderFiles.atomicWriteJSON(items, to: fileURL)
    }
}
