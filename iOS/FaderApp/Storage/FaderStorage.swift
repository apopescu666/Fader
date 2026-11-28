import Foundation
import FaderCore

enum FaderStorage {
    static let appVersion = "2.0.78"
    static let build = 78
    static let defaults = UserDefaults.standard

    static let directory: URL = {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return base.appendingPathComponent("FaderPlayer", isDirectory: true)
    }()
    static let foldersURL = directory.appendingPathComponent("Folders.json")
    static let playlistsURL = directory.appendingPathComponent("Playlists.json")
    static let playlistsPreviousURL = directory.appendingPathComponent("Playlists.previous.json")
    static let sessionURL = directory.appendingPathComponent("PlaybackSession.json")
    static let folderCacheDirectory = directory.appendingPathComponent("FolderCache", isDirectory: true)
    static let artworkDirectory = directory.appendingPathComponent("Artwork", isDirectory: true)
    static let radioDirectory = directory.appendingPathComponent("Radio", isDirectory: true)
    static let radioArtworkDirectory = directory.appendingPathComponent("Radio/Artwork", isDirectory: true)
    static let radioPaths = RadioStorePaths(
        favorites: radioDirectory.appendingPathComponent("Favorites.json"),
        custom: radioDirectory.appendingPathComponent("CustomStations.json"),
        recent: radioDirectory.appendingPathComponent("RecentlyPlayed.json"),
        session: radioDirectory.appendingPathComponent("Session.json")
    )

    enum Key {
        static let appearance = "Fader.appearance.mode"
        static let lastSource = "Fader.lastSource"
        static let playerMode = "Fader.playerMode"
        static let lastPosition = "Fader.lastPlaybackPosition"
        static let volume = "Fader.savedVolume"
        static let crossfade = "Fader.savedCrossfade"
        static let radioVolume = "Fader.radio.volume"
        static let liveMetadata = "Fader.radio.liveMetadata"
        static let sourceKind = "Fader.playingSourceKind"
        static let sourceName = "Fader.playingSourceName"
        static let sourceID = "Fader.playingSourceID"
        static let musicKind = "Fader.music.lastKind"
        static let musicFolder = "Fader.music.lastFolder"
        static let musicPlaylist = "Fader.music.lastPlaylist"
        static let radioRoute = "Fader.radio.lastRoute"
        static let radioStation = "Fader.radio.lastStation"
    }

    static func prepare() {
        for directory in [directory, folderCacheDirectory, artworkDirectory,
                          radioDirectory, radioArtworkDirectory] {
            try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        }
    }
}

enum FaderAppearance: String, CaseIterable, Identifiable {
    case system, light, dark
    var id: String { rawValue }
    var title: String {
        switch self {
        case .system: return "System"
        case .light: return "Light"
        case .dark: return "Dark"
        }
    }
    var subtitle: String {
        switch self {
        case .system: return "Follow iPhone"
        case .light: return "Bright & clean"
        case .dark: return "Easy on the eyes"
        }
    }
    var symbol: String {
        switch self {
        case .system: return "iphone"
        case .light: return "sun.max"
        case .dark: return "moon"
        }
    }
}
