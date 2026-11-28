import Foundation
import AVFoundation
import MediaPlayer
import Combine
import SwiftUI
import UIKit
import FaderCore

@MainActor
final class AppState: ObservableObject {
    let access: FolderAccessStore
    let library: LibraryManager
    let player: FaderPlayer
    let radio: RadioController
    let remote: RemoteLibrary
    let favorites: MusicFavorites

    @Published private(set) var playlistItems: [FaderPlaylist] = []
    @Published private(set) var playlistTracks: [UUID: [Track]] = [:]
    @Published private(set) var playlistMissing: [UUID: Int] = [:]
    @Published private(set) var isReady = false
    @Published var appearance: FaderAppearance {
        didSet {
            FaderStorage.defaults.set(appearance.rawValue, forKey: FaderStorage.Key.appearance)
        }
    }
    @Published var presentation: PresentationSource = .music
    @Published var selectedTab: FaderTab = .library
    @Published var libraryPath: [LibraryRoute] = [] {
        didSet { persistMusicRoute() }
    }
    /// Track the target button should reveal/scroll to once the source list opens.
    @Published var focusTrackPath: String?
    @Published var radioPath: [RadioRoute] = [] {
        didSet { persistRadioRoute() }
    }
    @Published var toast: ToastMessage?
    @Published private(set) var nowPlayingArtwork: MPMediaItemArtwork?

    private var playlists: PlaylistStore
    private let sessionStore: SessionStore
    private var started = false
    private var cancellables = Set<AnyCancellable>()
    private var toastTask: Task<Void, Never>?
    private var wasMusicPlayingBeforeInterruption = false
    private var wasRadioPlayingBeforeInterruption = false
    private var notificationTokens: [NSObjectProtocol] = []

    init() {
        FaderStorage.prepare()
        let access = FolderAccessStore()
        let library = LibraryManager(access: access)
        let player = FaderPlayer()
        let radio = RadioController(client: RadioBrowserClient(probe: RadioNetwork.probe))
        let remote = RemoteLibrary()
        let favorites = MusicFavorites()
        let playlists = PlaylistStore(fileURL: FaderStorage.playlistsURL,
                                      previousURL: FaderStorage.playlistsPreviousURL)
        let session = SessionStore(fileURL: FaderStorage.sessionURL)

        self.access = access
        self.library = library
        self.player = player
        self.radio = radio
        self.remote = remote
        self.favorites = favorites
        self.playlists = playlists
        self.sessionStore = session
        self.playlistItems = playlists.all
        self.appearance = FaderAppearance(rawValue: FaderStorage.defaults
            .string(forKey: FaderStorage.Key.appearance) ?? "") ?? .system
        self.presentation = FaderStorage.defaults.string(forKey: FaderStorage.Key.lastSource) == "radio"
            ? .radio : .music
        self.player.volume = FaderStorage.defaults.object(forKey: FaderStorage.Key.volume) as? Double ?? 1
        self.player.crossfade = FaderStorage.defaults.object(forKey: FaderStorage.Key.crossfade) as? Double ?? 3

        configureCallbacks()
        configureAudioSession()
        configureRemoteCommands()
        configureInterruptions()
        observeObjects()
    }

    private func configureCallbacks() {
        player.accessURL = { [weak self] url in
            self?.access.ensureAccess(to: url) ?? false
        }
        player.remoteHeadersProvider = { [weak remote] _ in
            remote?.authorizationHeaders ?? [:]
        }
        remote.onDisconnected = { [weak self] in
            guard let self else { return }
            if self.player.source.kind == .remote || self.player.currentTrack?.isRemote == true {
                self.player.stop()
            }
        }
        player.onSessionChanged = { [weak self] snapshot in
            guard let self else { return }
            self.sessionStore.save(snapshot)
            self.persistMusicRoute()
        }
        player.onPositionChanged = { position in
            FaderStorage.defaults.set(max(0, position), forKey: FaderStorage.Key.lastPosition)
        }
        player.onNowPlayingChanged = { [weak self] in self?.updateNowPlaying() }
        player.onPlaybackStarted = { [weak self] in
            guard let self else { return }
            self.radio.stopForMusic()
            self.presentation = .music
            self.setLastSource("music")
            self.updateNowPlaying()
        }
        player.onPlaybackPaused = { [weak self] in self?.updateNowPlaying() }

        radio.onWillStart = { [weak self] in
            guard let self else { return }
            self.player.pause()
            self.presentation = .radio
            self.setLastSource("radio")
            self.selectedTab = .radio
            self.updateNowPlaying()
        }
        radio.onNowPlayingChanged = { [weak self] in self?.updateNowPlaying() }
        radio.onRouteChanged = { [weak self] in self?.persistRadioRoute() }
    }

    // MARK: - Startup

    func start() async {
        guard !started else { return }
        started = true
        resetUITestStateIfNeeded()
        await library.loadCaches()

        if let snapshot = sessionStore.load() {
            player.restore(snapshot: snapshot,
                           savedPosition: FaderStorage.defaults.double(forKey: FaderStorage.Key.lastPosition))
        } else {
            player.volume = FaderStorage.defaults.object(forKey: FaderStorage.Key.volume) as? Double ?? 1
        }
        refreshPlaylistItems()
        await loadAllPlaylistTracks()
        restoreMusicRoute()
        restoreRadioRoute()

        let lastSource = FaderStorage.defaults.string(forKey: FaderStorage.Key.lastSource) ?? "music"
        if lastSource == "radio", let saved = radioSession, saved.station != nil {
            presentation = .radio
            selectedTab = .radio
            radio.restore(session: saved, autoplay: true)
        } else if lastSource == "music" {
            presentation = .music
            selectedTab = .library
            if player.currentTrack?.isRemote == true {
                await remote.restore()
            }
            if player.currentTrack != nil {
                player.play()
            }
        } else {
            presentation = .radio
            selectedTab = .radio
        }
        isReady = true
        updateNowPlaying()
        Task { await remote.restore() }
    }

    private func resetUITestStateIfNeeded() {
        #if DEBUG
        guard ProcessInfo.processInfo.arguments.contains("-FaderUITestFresh") else { return }
        try? FileManager.default.removeItem(at: FaderStorage.sessionURL)
        try? FileManager.default.removeItem(at: FaderStorage.radioPaths.session)
        for key in [
            FaderStorage.Key.lastSource, FaderStorage.Key.lastPosition,
            FaderStorage.Key.sourceKind, FaderStorage.Key.sourceName,
            FaderStorage.Key.sourceID, FaderStorage.Key.musicKind,
            FaderStorage.Key.musicFolder, FaderStorage.Key.musicPlaylist,
            FaderStorage.Key.radioRoute, FaderStorage.Key.radioStation,
        ] {
            FaderStorage.defaults.removeObject(forKey: key)
        }
        libraryPath = []
        radioPath = []
        #endif
    }

    private var radioSession: RadioActiveList? {
        FaderFiles.readJSON(RadioActiveList.self, from: FaderStorage.radioPaths.session)
    }

    private func setLastSource(_ value: String) {
        FaderStorage.defaults.set(value, forKey: FaderStorage.Key.lastSource)
        FaderStorage.defaults.set(value, forKey: FaderStorage.Key.playerMode)
    }

    // MARK: - Routes

    private func restoreMusicRoute() {
        let kind = FaderStorage.defaults.string(forKey: FaderStorage.Key.musicKind) ?? ""
        if kind == "queue" {
            libraryPath = [.queue]
        } else if kind == "folder",
                  let raw = FaderStorage.defaults.string(forKey: FaderStorage.Key.musicFolder),
                  let id = UUID(uuidString: raw), library.folder(for: id) != nil {
            libraryPath = [.folder(id)]
        } else if kind == "playlist",
                  let raw = FaderStorage.defaults.string(forKey: FaderStorage.Key.musicPlaylist),
                  let id = UUID(uuidString: raw), playlistItems.contains(where: { $0.id == id }) {
            libraryPath = [.playlist(id)]
        } else if kind == "remote" {
            libraryPath = [.remote]
        } else if kind == "favorites" {
            libraryPath = [.favorites]
        }
    }

    private func persistMusicRoute() {
        guard isReady || started else { return }
        guard let route = libraryPath.last else {
            FaderStorage.defaults.set("", forKey: FaderStorage.Key.musicKind)
            return
        }
        switch route {
        case .queue:
            FaderStorage.defaults.set("queue", forKey: FaderStorage.Key.musicKind)
            FaderStorage.defaults.removeObject(forKey: FaderStorage.Key.musicFolder)
            FaderStorage.defaults.removeObject(forKey: FaderStorage.Key.musicPlaylist)
        case .folder(let id):
            FaderStorage.defaults.set("folder", forKey: FaderStorage.Key.musicKind)
            FaderStorage.defaults.set(id.uuidString, forKey: FaderStorage.Key.musicFolder)
        case .playlist(let id):
            FaderStorage.defaults.set("playlist", forKey: FaderStorage.Key.musicKind)
            FaderStorage.defaults.set(id.uuidString, forKey: FaderStorage.Key.musicPlaylist)
        case .remote:
            FaderStorage.defaults.set("remote", forKey: FaderStorage.Key.musicKind)
            FaderStorage.defaults.removeObject(forKey: FaderStorage.Key.musicFolder)
            FaderStorage.defaults.removeObject(forKey: FaderStorage.Key.musicPlaylist)
        case .favorites:
            FaderStorage.defaults.set("favorites", forKey: FaderStorage.Key.musicKind)
            FaderStorage.defaults.removeObject(forKey: FaderStorage.Key.musicFolder)
            FaderStorage.defaults.removeObject(forKey: FaderStorage.Key.musicPlaylist)
        }
    }

    private func restoreRadioRoute() {
        let raw = FaderStorage.defaults.string(forKey: FaderStorage.Key.radioRoute) ?? ""
        if raw == "station", let data = FaderStorage.defaults.data(forKey: FaderStorage.Key.radioStation),
           let station = try? JSONDecoder().decode(RadioStation.self, from: data) {
            radioPath = [.station(station)]
        }
    }

    private func persistRadioRoute() {
        guard started else { return }
        guard case .station(let station)? = radioPath.last else { return }
        if let data = try? JSONEncoder().encode(station) {
            FaderStorage.defaults.set("station", forKey: FaderStorage.Key.radioRoute)
            FaderStorage.defaults.set(data, forKey: FaderStorage.Key.radioStation)
        }
    }

    // MARK: - Playlists

    func refreshPlaylistItems() {
        playlistItems = playlists.all
    }

    func createPlaylist(name: String) -> FaderPlaylist? {
        let created = playlists.create(name: name)
        refreshPlaylistItems()
        showToast("Playlist created.", symbol: "music.note.list")
        return created
    }

    func renamePlaylist(_ id: UUID, name: String) {
        guard playlists.rename(id, to: name) else { return }
        refreshPlaylistItems()
        showToast("Playlist renamed.", symbol: "pencil")
    }

    func deletePlaylist(_ id: UUID) {
        _ = playlists.remove(id)
        playlistTracks[id] = nil
        playlistMissing[id] = nil
        refreshPlaylistItems()
        if case .playlist(id)? = libraryPath.last { libraryPath = [] }
        showToast("Playlist deleted.", symbol: "trash")
    }

    func addToPlaylist(_ id: UUID, tracks: [Track]) -> Int {
        let added = playlists.addPaths(id, paths: tracks.map(\.normalizedPath))
        refreshPlaylistItems()
        Task { await loadPlaylistTracks(id) }
        return added
    }

    func addToPlaylist(_ id: UUID, track: Track) -> Int {
        addToPlaylist(id, tracks: [track])
    }

    func removePlaylistTracks(_ id: UUID, paths: Set<String>) {
        guard var current = playlistItems.first(where: { $0.id == id }) else { return }
        current.trackPaths.removeAll { paths.contains($0) }
        var store = playlists
        store.setPaths(id, paths: current.trackPaths)
        playlists = store
        refreshPlaylistItems()
        Task { await loadPlaylistTracks(id) }
    }

    func movePlaylistTracks(_ id: UUID, from source: IndexSet, to destination: Int) {
        guard var current = playlistItems.first(where: { $0.id == id }) else { return }
        var paths = current.trackPaths
        paths.move(fromOffsets: source, toOffset: destination)
        current.trackPaths = paths
        var store = playlists
        store.setPaths(id, paths: paths)
        playlists = store
        refreshPlaylistItems()
        Task { await loadPlaylistTracks(id) }
    }

    func playlistTracks(for id: UUID) -> [Track] {
        playlistTracks[id] ?? []
    }

    func missingCount(for id: UUID) -> Int {
        playlistMissing[id] ?? 0
    }

    func loadPlaylistTracks(_ id: UUID) async {
        guard let playlist = playlistItems.first(where: { $0.id == id }) else { return }
        let resolution = await resolvePlaylist(playlist)
        playlistTracks[id] = resolution.tracks
        playlistMissing[id] = resolution.missing.count
    }

    func loadAllPlaylistTracks() async {
        for playlist in playlistItems {
            await loadPlaylistTracks(playlist.id)
        }
    }

    func resolvePlaylist(_ playlist: FaderPlaylist) async -> PlaylistResolution {
        let normalized = playlist.trackPaths.map { raw -> String in
            if raw.lowercased().hasPrefix("https://") { return raw }
            return URL(fileURLWithPath: raw).standardizedFileURL.path
        }
        let tracks = await library.trackInfo(for: normalized.filter { !$0.lowercased().hasPrefix("https://") })
        var byPath: [String: Track] = [:]
        for path in normalized where path.lowercased().hasPrefix("https://") {
            byPath[path] = remote.track(forRemoteURL: path) ?? Self.remoteTrack(path: path)
        }
        for track in tracks { byPath[track.normalizedPath] = track }
        var ordered: [Track] = []
        var missing: [String] = []
        for path in normalized {
            if let track = byPath[path] { ordered.append(track) }
            else { missing.append(path) }
        }
        return PlaylistResolution(tracks: ordered, missing: missing, missingPaths: missing)
    }

    func isFavorite(_ track: Track) -> Bool {
        favorites.isFavorite(track.path)
    }

    @discardableResult
    func toggleFavorite(_ track: Track, folderName: String, folderURL: String) -> Bool {
        let nowFavorite = favorites.toggle(track, folderName: folderName, folderURL: folderURL)
        showToast(nowFavorite ? "Added to Favorites." : "Removed from Favorites.",
                  symbol: nowFavorite ? "heart.fill" : "heart")
        return nowFavorite
    }

    func playFavorite(at index: Int) {
        let tracks = favorites.tracks
        guard tracks.indices.contains(index) else { return }
        player.playFolder(tracks: tracks, index: index,
                          source: PlaybackSource(kind: .folder, name: "Favorites", identifier: "favorites"))
        presentation = .music
        setLastSource("music")
    }

    func playFavorites() {
        let tracks = favorites.tracks
        guard !tracks.isEmpty else {
            showToast("No favorites yet.", symbol: "heart")
            return
        }
        player.playFolder(tracks: tracks, index: 0,
                          source: PlaybackSource(kind: .folder, name: "Favorites", identifier: "favorites"))
        presentation = .music
        setLastSource("music")
    }

    func addFavoritesToQueue() {
        player.appendToQueue(favorites.tracks)
        showToast("Added favorites to Current Queue.", symbol: "text.badge.plus")
    }

    func openRadioSource() {
        selectedTab = .radio
        if let station = radio.station {
            radioPath = [.station(station)]
        } else {
            radioPath = []
        }
    }

    func openPlayingSource() {
        if player.currentTrack == nil, radio.station != nil {
            openRadioSource()
            return
        }
        guard let track = player.currentTrack else { return }
        selectedTab = .library
        focusTrackPath = track.path
        switch player.source.kind {
        case .remote:
            libraryPath = [.remote]
            if let raw = track.remoteURL, let fileURL = URL(string: raw) {
                Task { await remote.openFolder(fileURL.deletingLastPathComponent()) }
            }
        case .playlist:
            if let id = UUID(uuidString: player.source.identifier) {
                libraryPath = [.playlist(id)]
            } else {
                libraryPath = []
            }
        case .folder:
            if player.source.identifier == "favorites" {
                libraryPath = [.favorites]
            } else if track.isRemote, let raw = track.remoteURL, let fileURL = URL(string: raw) {
                libraryPath = [.remote]
                Task { await remote.openFolder(fileURL.deletingLastPathComponent()) }
            } else if let id = UUID(uuidString: player.source.identifier) {
                libraryPath = [.folder(id)]
            } else {
                libraryPath = []
            }
        case .queue, .files, .none:
            libraryPath = [.queue]
        case .radio:
            selectedTab = .radio
        }
    }

    func playRemoteFolder(tracks: [Track], index: Int, name: String, identifier: String) {
        guard tracks.indices.contains(index) else { return }
        player.playFolder(tracks: tracks, index: index,
                          source: PlaybackSource(kind: .remote, name: name, identifier: identifier))
        presentation = .music
        setLastSource("music")
    }

    func addRemoteToQueue(_ tracks: [Track]) {
        player.appendToQueue(tracks)
        showToast("Added \(tracks.count) NAS song\(tracks.count == 1 ? "" : "s") to Queue.",
                  symbol: "externaldrive.badge.plus")
    }

    private static func remoteTrack(path: String) -> Track {
        let raw = URL(string: path)?.deletingPathExtension().lastPathComponent ?? "NAS Track"
        let name = raw.removingPercentEncoding ?? raw
        if let range = name.range(of: " - ") {
            let artist = String(name[..<range.lowerBound]).trimmingCharacters(in: .whitespaces)
            let title = String(name[range.upperBound...]).trimmingCharacters(in: .whitespaces)
            if !artist.isEmpty && !title.isEmpty {
                return Track(remoteURL: path, title: title, artist: artist, album: "NAS")
            }
        }
        return Track(remoteURL: path, title: name, artist: "Unknown", album: "NAS")
    }

    func playPlaylist(_ playlist: FaderPlaylist, startAt index: Int = 0) async {
        await loadPlaylistTracks(playlist.id)
        let tracks = playlistTracks(for: playlist.id)
        guard !tracks.isEmpty else {
            showToast("This playlist has no playable songs.", symbol: "exclamationmark.triangle")
            return
        }
        let safe = min(max(0, index), tracks.count - 1)
        player.playPlaylist(tracks: tracks, index: safe, name: playlist.name, id: playlist.id)
        presentation = .music
        setLastSource("music")
    }

    // MARK: - Imports

    func addFolders(_ urls: [URL]) async -> [UUID] {
        var added: [UUID] = []
        for url in urls {
            if access.records.contains(where: { $0.pathHint == url.path }) {
                showToast("\(url.lastPathComponent) is already in your library.", symbol: "folder")
                continue
            }
            do {
                let record = try access.addFolder(url)
                added.append(record.id)
                Task {
                    await library.openFolder(record.id, forceScan: true)
                }
            } catch {
                showToast(error.localizedDescription, symbol: "exclamationmark.triangle")
            }
        }
        if let first = added.first {
            libraryPath = [.folder(first)]
            selectedTab = .library
        }
        return added
    }

    func removeFolder(_ id: UUID) {
        if let folder = library.folder(for: id) {
            library.removeCache(for: id, url: folder.url)
        }
        access.remove(id)
        if case .folder(id)? = libraryPath.last { libraryPath = [] }
        showToast("Folder removed. Files were not changed.", symbol: "folder.badge.minus")
    }

    func importAudioFiles(_ urls: [URL]) async {
        guard !urls.isEmpty else { return }
        var tracks: [Track] = []
        var skipped = 0
        for url in urls {
            guard LibraryManager.audioExtensions.contains(url.pathExtension.lowercased()) else {
                skipped += 1
                continue
            }
            access.rememberFile(url)
            let track = await library.makeTrack(url: url)
            tracks.append(track)
        }
        if skipped > 0, tracks.isEmpty {
            showToast("iOS cannot decode OGG, WMA or Opus files.", symbol: "waveform.slash")
            return
        }
        guard !tracks.isEmpty else {
            showToast("No supported audio files were found.", symbol: "waveform.slash")
            return
        }
        player.appendToQueue(tracks)
        if let first = tracks.first,
           let index = player.queue.firstIndex(where: { $0.normalizedPath == first.normalizedPath }) {
            player.playQueue(index: index)
        }
        presentation = .music
        setLastSource("music")
        selectedTab = .playing
        var message = "Added \(tracks.count) to Current Queue."
        if skipped > 0 {
            message += " Skipped \(skipped) unsupported file\(skipped == 1 ? "" : "s")."
        }
        showToast(message, symbol: "text.badge.plus")
    }

    func importPlaylistFiles(_ urls: [URL]) async {
        guard !urls.isEmpty else { return }
        for url in urls {
            access.rememberFile(url)
            let parsed = PlaylistFileParser.parse(url: url)
            guard !parsed.isEmpty else {
                showToast("No playable songs found in \(url.lastPathComponent).", symbol: "exclamationmark.triangle")
                continue
            }
            var tracks: [Track] = []
            var skipped = 0
            for entry in parsed {
                guard LibraryManager.audioExtensions.contains(entry.pathExtension.lowercased()) else {
                    skipped += 1
                    continue
                }
                access.rememberFile(entry)
                tracks.append(await library.makeTrack(url: entry))
            }
            guard !tracks.isEmpty else { continue }
            let name = url.deletingPathExtension().lastPathComponent
            if let playlist = createPlaylist(name: name) {
                _ = addToPlaylist(playlist.id, tracks: tracks)
                libraryPath = [.playlist(playlist.id)]
                selectedTab = .library
                var message = "Imported \(tracks.count) songs into \(playlist.name)."
                if skipped > 0 { message += " Skipped \(skipped) unsupported." }
                showToast(message, symbol: "music.note.list")
            }
        }
    }

    func handleOpenURL(_ url: URL) async {
        if !isReady {
            if !started { await start() }
            var waits = 0
            while !isReady, waits < 100 {
                try? await Task.sleep(nanoseconds: 50_000_000)
                waits += 1
            }
        }
        access.rememberFile(url)
        let ext = url.pathExtension.lowercased()
        if PlaylistFileParser.extensions.contains(ext) {
            await importPlaylistFiles([url])
            return
        }
        if LibraryManager.audioExtensions.contains(ext) {
            let track = await library.makeTrack(url: url)
            player.openFiles([track])
            presentation = .music
            setLastSource("music")
            selectedTab = .playing
            return
        }
        showToast("Fader cannot open .\(ext) files.", symbol: "exclamationmark.triangle")
    }

    // MARK: - Playback helpers

    func playTrack(_ track: Track) {
        if let index = player.queue.firstIndex(where: { $0.normalizedPath == track.normalizedPath }) {
            player.playQueue(index: index)
        } else {
            player.appendToQueue([track])
            if let index = player.queue.firstIndex(where: { $0.normalizedPath == track.normalizedPath }) {
                player.playQueue(index: index)
            }
        }
        presentation = .music
        setLastSource("music")
    }

    func togglePlayback() {
        if radio.isActive {
            radio.togglePlayPause()
        } else {
            player.togglePlay()
        }
    }

    func stopPlayback() {
        if radio.isActive { radio.stop() } else { player.stop() }
    }

    func nextTrack() {
        if radio.isActive { radio.next() } else { player.next(manual: true) }
    }

    func previousTrack() {
        if radio.isActive { radio.previous() } else { player.previous() }
    }

    func openFavoriteStation(_ station: RadioStation) {
        radio.play(station, origin: .favorites)
        selectedTab = .radio
    }

    // MARK: - Search and queue actions

    func search(_ query: String) -> [Track] {
        let q = FaderSearch.fold(query)
        guard !q.isEmpty else { return [] }
        var map: [String: Track] = [:]
        for track in library.index where FaderSearch.matches(track, query: q) {
            map[track.normalizedPath] = track
        }
        for track in player.queue where FaderSearch.matches(track, query: q) {
            map[track.normalizedPath] = track
        }
        for tracks in playlistTracks.values {
            for track in tracks where FaderSearch.matches(track, query: q) {
                map[track.normalizedPath] = track
            }
        }
        return FaderSearch.sortedByArtist(Array(map.values))
    }

    func addToQueue(_ tracks: [Track]) {
        player.appendToQueue(tracks)
        showToast("Added \(tracks.count) to Current Queue.", symbol: "text.badge.plus")
    }

    func addTrackToQueue(_ track: Track) {
        player.appendToQueue([track])
        showToast("Added to Current Queue.", symbol: "text.badge.plus")
    }

    // MARK: - Appearance

    func setAppearance(_ mode: FaderAppearance) {
        appearance = mode
    }

    var preferredColorScheme: ColorScheme? {
        switch appearance {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }

    func saveState() {
        player.saveNow()
        persistMusicRoute()
        persistRadioRoute()
    }

    // MARK: - Toasts

    func showToast(_ text: String, symbol: String = "info.circle") {
        toastTask?.cancel()
        toast = ToastMessage(text: text, symbol: symbol)
        toastTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 2_600_000_000)
            guard !Task.isCancelled else { return }
            self?.toast = nil
        }
    }

    // MARK: - Now Playing / remote / session

    private func observeObjects() {
        player.objectWillChange
            .sink { [weak self] _ in
                DispatchQueue.main.async { self?.updateNowPlayingSoon() }
            }
            .store(in: &cancellables)
        radio.objectWillChange
            .sink { [weak self] _ in
                DispatchQueue.main.async { self?.updateNowPlayingSoon() }
            }
            .store(in: &cancellables)
    }

    private var nowPlayingUpdateScheduled = false

    private func updateNowPlayingSoon() {
        guard !nowPlayingUpdateScheduled else { return }
        nowPlayingUpdateScheduled = true
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.12) { [weak self] in
            self?.nowPlayingUpdateScheduled = false
            self?.updateNowPlaying()
        }
    }

    private var isRadioAudible: Bool {
        radio.state == .playing || radio.state == .buffering || radio.state == .connecting
            || radio.state == .reconnecting || radio.state == .paused
    }

    private func updateNowPlaying() {
        if radio.isActive && (isRadioAudible || !player.isPlaying) {
            updateRadioNowPlaying()
        } else {
            updateMusicNowPlaying()
        }
    }

    private func updateMusicNowPlaying() {
        guard let track = player.currentTrack else {
            MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
            nowPlayingArtwork = nil
            return
        }
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: track.title,
            MPMediaItemPropertyArtist: track.artist,
            MPNowPlayingInfoPropertyPlaybackRate: player.isPlaying ? 1.0 : 0.0,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: player.elapsed,
            MPMediaItemPropertyPlaybackDuration: player.currentDuration,
            MPNowPlayingInfoPropertyMediaType: MPNowPlayingInfoMediaType.audio.rawValue,
        ]
        if !track.album.isEmpty { info[MPMediaItemPropertyAlbumTitle] = track.album }
        if let data = ArtworkStore.shared.data(forKey: track.artworkKey), let image = UIImage(data: data) {
            let artwork = MPMediaItemArtwork(boundsSize: image.size) { _ in image }
            nowPlayingArtwork = artwork
            info[MPMediaItemPropertyArtwork] = artwork
        } else {
            nowPlayingArtwork = nil
        }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }

    private func updateRadioNowPlaying() {
        guard let station = radio.station else {
            MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
            return
        }
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: radio.displayTitle,
            MPMediaItemPropertyArtist: radio.displayArtist.isEmpty ? station.name : radio.displayArtist,
            MPMediaItemPropertyAlbumTitle: station.name,
            MPNowPlayingInfoPropertyPlaybackRate: radio.state == .playing ? 1.0 : 0.0,
            MPNowPlayingInfoPropertyIsLiveStream: true,
            MPNowPlayingInfoPropertyMediaType: MPNowPlayingInfoMediaType.audio.rawValue,
        ]
        if let data = ArtworkStore.radio.data(forKey: FaderFiles.sha256Hex(Data((station.id + "|" + station.name).utf8))),
           let image = UIImage(data: data) {
            let artwork = MPMediaItemArtwork(boundsSize: image.size) { _ in image }
            nowPlayingArtwork = artwork
            info[MPMediaItemPropertyArtwork] = artwork
        }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        if radio.state == .playing, radio.trackTitle != nil {
            // Keep artwork available for the in-app cover.
        }
    }

    private func configureAudioSession() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .default,
                                 options: [.allowAirPlay, .allowBluetoothA2DP])
        try? session.setActive(true)
    }

    private func configureRemoteCommands() {
        let center = MPRemoteCommandCenter.shared()
        center.playCommand.addTarget { [weak self] _ in
            Task { @MainActor in
                guard let self else { return }
                if self.radio.isActive {
                    if self.radio.state != .playing { self.radio.togglePlayPause() }
                } else if !self.player.isPlaying {
                    self.player.play()
                }
            }
            return .success
        }
        center.pauseCommand.addTarget { [weak self] _ in
            Task { @MainActor in
                guard let self else { return }
                if self.radio.isActive {
                    if self.radio.state == .playing { self.radio.togglePlayPause() }
                } else {
                    self.player.pause()
                }
            }
            return .success
        }
        center.togglePlayPauseCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.togglePlayback() }
            return .success
        }
        center.nextTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.nextTrack() }
            return .success
        }
        center.previousTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.previousTrack() }
            return .success
        }
        center.stopCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.stopPlayback() }
            return .success
        }
        center.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let event = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            Task { @MainActor in self?.player.seek(to: event.positionTime) }
            return .success
        }
        UIApplication.shared.beginReceivingRemoteControlEvents()
    }

    private func configureInterruptions() {
        let center = NotificationCenter.default
        notificationTokens.append(center.addObserver(
            forName: AVAudioSession.interruptionNotification, object: nil, queue: .main
        ) { [weak self] note in
            Task { @MainActor in self?.handleInterruption(note) }
        })
        notificationTokens.append(center.addObserver(
            forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main
        ) { [weak self] note in
            Task { @MainActor in self?.handleRouteChange(note) }
        })
    }

    private func handleInterruption(_ note: Notification) {
        guard let raw = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
              let type = AVAudioSession.InterruptionType(rawValue: raw) else { return }
        if type == .began {
            wasMusicPlayingBeforeInterruption = player.isPlaying
            wasRadioPlayingBeforeInterruption = radio.state == .playing || radio.state == .buffering
            if player.isPlaying { player.pause() }
            if radio.state == .playing || radio.state == .buffering || radio.state == .connecting {
                radio.togglePlayPause()
            }
        } else if type == .ended {
            let optionsRaw = note.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0
            let options = AVAudioSession.InterruptionOptions(rawValue: optionsRaw)
            guard options.contains(.shouldResume) else { return }
            if wasRadioPlayingBeforeInterruption {
                if radio.state == .paused { radio.togglePlayPause() }
            } else if wasMusicPlayingBeforeInterruption {
                player.play()
            }
        }
    }

    private func handleRouteChange(_ note: Notification) {
        guard let raw = note.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt,
              let reason = AVAudioSession.RouteChangeReason(rawValue: raw),
              reason == .oldDeviceUnavailable else { return }
        if player.isPlaying { player.pause() }
        if radio.state == .playing { radio.togglePlayPause() }
    }
}
