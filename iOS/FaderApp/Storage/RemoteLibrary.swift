import Foundation
import Combine
import AVFoundation
import FaderCore

@MainActor
final class RemoteLibrary: ObservableObject {
    @Published private(set) var isConnected = false
    @Published private(set) var isLoading = false
    @Published private(set) var isRestoring = false
    @Published private(set) var shareTitle = ""
    @Published private(set) var host = ""
    @Published private(set) var currentURL: URL?
    @Published private(set) var folders: [WebDAVEntry] = []
    @Published private(set) var tracks: [Track] = []
    @Published private(set) var path: [WebDAVEntry] = []
    @Published var errorMessage: String?
    @Published private(set) var savedURL = ""
    @Published private(set) var savedUsername = ""

    var onDisconnected: (() -> Void)?

    private let credentialStore: RemoteCredentialStore
    private let mediaCache = RemoteMediaCache()
    private var client: WebDAVClient?
    private var loadToken = UUID()
    private var coverTask: Task<Void, Never>?
    private var enrichmentToken = UUID()
    private var metadataInFlight: Set<String> = []
    private var enrichedPaths: Set<String> = []
    private var metadataScope: Set<String> = []

    init(credentialStore: RemoteCredentialStore = RemoteCredentialStore()) {
        self.credentialStore = credentialStore
        if let saved = credentialStore.load() {
            savedURL = saved.url
            savedUsername = saved.username
        }
    }

    var canGoUp: Bool { !path.isEmpty }
    var currentFolderName: String {
        path.last?.name ?? shareTitle
    }
    var authorizationHeaders: [String: String] {
        guard let client, !client.authorizationHeader.isEmpty else { return [:] }
        return ["Authorization": client.authorizationHeader]
    }

    func restore() async {
        guard !isConnected, !isRestoring, let saved = credentialStore.load() else { return }
        isRestoring = true
        defer { isRestoring = false }
        await connect(url: saved.url, username: saved.username, password: saved.password,
                      persist: false, announceError: false)
    }

    @discardableResult
    func connect(url: String, username: String, password: String,
                 persist: Bool = true, announceError: Bool = true) async -> Bool {
        guard let base = WebDAVSupport.normalizedBaseURL(url) else {
            fail(announceError, "Enter a valid HTTPS WebDAV URL (https://nas.example/music/).")
            return false
        }
        isLoading = true
        errorMessage = nil
        defer { isLoading = false }
        do {
            let client = try WebDAVClient(baseURL: base, username: username, password: password)
            let entries = try await client.listing(base)
            self.client = client
            self.shareTitle = client.displayName
            self.host = client.hostLabel
            self.currentURL = base
            self.path = []
            self.isConnected = true
            self.savedURL = base.absoluteString
            self.savedUsername = username
            self.apply(entries)
            if persist {
                let saved = RemoteCredentials(url: base.absoluteString,
                                              username: username,
                                              password: password)
                if !credentialStore.save(saved) {
                    errorMessage = "Connected, but the credentials could not be saved in Keychain."
                }
            }
            return true
        } catch {
            self.client = nil
            isConnected = false
            fail(announceError, error.localizedDescription)
            return false
        }
    }

    func disconnect() {
        loadToken = UUID()
        enrichmentToken = UUID()
        coverTask?.cancel()
        coverTask = nil
        metadataInFlight.removeAll()
        enrichedPaths.removeAll()
        credentialStore.clear()
        client = nil
        isConnected = false
        isLoading = false
        shareTitle = ""
        host = ""
        currentURL = nil
        folders = []
        tracks = []
        path = []
        errorMessage = nil
        savedURL = ""
        savedUsername = ""
        onDisconnected?()
    }

    func loadFolder(_ folder: WebDAVEntry) async {
        guard folder.isDirectory else { return }
        await load(folder.url, appending: folder)
    }

    func goUp() async {
        guard !path.isEmpty else { return }
        var nextPath = path
        nextPath.removeLast()
        let target = nextPath.last?.url ?? client?.baseURL
        guard let target else { return }
        await load(target, path: nextPath)
    }

    /// Used by the player's target button: open the folder that contains a
    /// playing NAS track instead of whichever folder the browser last showed.
    /// Resolve a saved remote playlist path from the live listing or the
    /// persistent metadata cache. This keeps NAS playlists titled/covered even
    /// when the user is not currently browsing that folder.
    func track(forRemoteURL url: String) -> Track? {
        if let track = tracks.first(where: { $0.remoteURL == url }) { return track }
        if let cached = mediaCache.track(for: url) {
            return Track(remoteURL: url,
                         title: cached.title ?? Self.filenameTitle(url),
                         artist: cached.artist ?? "Unknown",
                         album: cached.album ?? "NAS",
                         duration: cached.duration,
                         artworkKey: cached.artworkKey)
        }
        return nil
    }

    private static func filenameTitle(_ raw: String) -> String {
        let name = URL(string: raw)?.deletingPathExtension().lastPathComponent
            .removingPercentEncoding ?? "NAS Track"
        if let range = name.range(of: " - ") {
            return String(name[range.upperBound...])
        }
        return name
    }

    func openFolder(_ url: URL) async {
        guard client != nil else { return }
        let base = client?.baseURL
        if url.path == base?.path {
            await load(url, path: [])
        } else {
            let name = url.lastPathComponent.removingPercentEncoding ?? url.lastPathComponent
            let entry = WebDAVEntry(name: name, url: url, isDirectory: true)
            await load(url, path: [entry])
        }
    }

    func reload() async {
        guard let currentURL else { return }
        await load(currentURL, path: path)
    }

    func load(_ url: URL, path: [WebDAVEntry]? = nil, appending folder: WebDAVEntry? = nil) async {
        guard let client else { return }
        let token = UUID()
        loadToken = token
        isLoading = true
        errorMessage = nil
        var nextPath = path ?? self.path
        if let folder { nextPath.append(folder) }
        do {
            let entries = try await client.listing(url)
            guard loadToken == token else { return }
            self.currentURL = url
            self.path = nextPath
            apply(entries)
        } catch {
            guard loadToken == token else { return }
            errorMessage = error.localizedDescription
        }
        if loadToken == token { isLoading = false }
    }

    private func apply(_ entries: [WebDAVEntry]) {
        coverTask?.cancel()
        metadataInFlight.removeAll()
        enrichedPaths.removeAll()
        metadataScope.removeAll()
        folders = entries.filter(\.isDirectory)
            .filter { !WebDAVSupport.isSystemFolderName($0.name) }
        let album = currentFolderName
        let folderURL = currentURL?.absoluteString ?? ""
        let cachedFolderCover = mediaCache.folderCover(for: folderURL)
        let built = entries.filter(\.isAudio).map { entry -> Track in
            let raw = entry.url.deletingPathExtension().lastPathComponent
            let name = raw.removingPercentEncoding ?? raw
            let split = Self.splitName(name)
            var track = Track(remoteURL: entry.url.absoluteString,
                              title: split.title, artist: split.artist,
                              album: album)
            if let cached = mediaCache.track(for: entry.url.absoluteString) {
                if let title = cached.title, !title.isEmpty { track.title = title }
                if let artist = cached.artist, !artist.isEmpty { track.artist = artist }
                if let cachedAlbum = cached.album, !cachedAlbum.isEmpty { track.album = cachedAlbum }
                track.duration = cached.duration
                track.artworkKey = cached.artworkKey
            }
            if track.artworkKey == nil { track.artworkKey = cachedFolderCover }
            return track
        }
        tracks = built
        enrichedPaths = Set(built.compactMap { track -> String? in
            guard let raw = track.remoteURL, let cached = mediaCache.track(for: raw),
                  cached.duration > 0, cached.artworkKey != nil || cachedFolderCover != nil else { return nil }
            return track.path
        })
        metadataScope = Set(built.prefix(120).map(\.path))
        let coverEntry = entries.first { entry in
            !entry.isDirectory && Self.isCoverName(entry.name)
        }
        enrichmentToken = UUID()
        let token = enrichmentToken
        if cachedFolderCover == nil && !mediaCache.folderWasChecked(folderURL) {
            coverTask = Task { [weak self] in
                await self?.loadFolderCover(coverEntry, folderURL: folderURL, token: token)
            }
        }
    }

    func setMetadataScope(_ paths: [String]) {
        metadataScope = Set(paths)
        let visible = tracks.filter { metadataScope.contains($0.path) }
        Task { [weak self] in
            guard let self else { return }
            await withTaskGroup(of: Void.self) { group in
                var iterator = visible.makeIterator()
                for _ in 0..<min(2, visible.count) {
                    if let track = iterator.next() {
                        group.addTask { await self.ensureMetadata(for: track, force: true) }
                    }
                }
                for await _ in group {
                    if let track = iterator.next() {
                        group.addTask { await self.ensureMetadata(for: track, force: true) }
                    }
                }
            }
        }
    }

    private func loadFolderCover(_ entry: WebDAVEntry?, folderURL: String, token: UUID) async {
        if let entry, let data = await fetchData(entry.url),
           let key = ArtworkStore.shared.store(data) {
            mediaCache.setFolderCover(key, for: folderURL)
            guard enrichmentToken == token else { return }
            tracks = tracks.map { track in
                var copy = track
                if copy.artworkKey == nil { copy.artworkKey = key }
                return copy
            }
        } else {
            mediaCache.setFolderCover(nil, for: folderURL)
        }
    }

    /// Called by visible NAS rows. Metadata is fetched lazily so a large folder
    /// opens immediately and only visible songs pay for tags, artwork and
    /// duration probing.
    func ensureMetadata(for track: Track, force: Bool = false) async {
        guard let path = track.remoteURL, !metadataInFlight.contains(path),
              !enrichedPaths.contains(path) else { return }
        if !force, !metadataScope.contains(path) { return }
        metadataInFlight.insert(path)
        defer { metadataInFlight.remove(path) }
        let token = enrichmentToken
        let needsArtwork = tracks.first(where: { $0.path == track.path })?.artworkKey == nil
        let enriched = await enrichTrack(track, fetchArtwork: needsArtwork)
        guard enrichmentToken == token,
              let index = tracks.firstIndex(where: { $0.path == track.path }) else { return }
        var merged = enriched
        if merged.artworkKey == nil { merged.artworkKey = tracks[index].artworkKey }
        tracks[index] = merged
        mediaCache.update(merged)
        enrichedPaths.insert(path)
    }

    private func enrichTrack(_ track: Track, fetchArtwork: Bool = true) async -> Track {
        guard let raw = track.remoteURL, let url = URL(string: raw) else { return track }
        let headers = authorizationHeaders
        var options: [String: Any] = [:]
        if !headers.isEmpty { options["AVURLAssetHTTPHeaderFieldsKey"] = headers }
        let asset = AVURLAsset(url: url, options: options.isEmpty ? nil : options)
        var result = track
        if let duration = try? await asset.load(.duration) {
            let seconds = duration.seconds
            if seconds.isFinite, seconds > 0 { result.duration = seconds }
        }
        let metadata = fetchArtwork ? ((try? await asset.load(.commonMetadata)) ?? []) : []
        for item in metadata {
            guard let key = item.commonKey?.rawValue else { continue }
            if key == "artwork" {
                if let data = try? await item.load(.dataValue),
                   let artworkKey = ArtworkStore.shared.store(data) {
                    result.artworkKey = artworkKey
                }
                continue
            }
            guard ["title", "artist", "albumName"].contains(key),
                  let value = try? await item.load(.stringValue) else { continue }
            let text = value.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !text.isEmpty else { continue }
            switch key {
            case "title": result.title = text
            case "artist": result.artist = text
            case "albumName": result.album = text
            default: break
            }
        }
        if fetchArtwork, result.artworkKey == nil,
           let artwork = await fetchEmbeddedArtwork(url) {
            result.artworkKey = ArtworkStore.shared.store(artwork)
        }
        return result
    }

    private func fetchEmbeddedArtwork(_ url: URL) async -> Data? {
        let ext = url.pathExtension.lowercased()
        guard ["mp3", "flac"].contains(ext) else { return nil }
        var request = URLRequest(url: url)
        request.timeoutInterval = 20
        request.setValue("bytes=0-2097151", forHTTPHeaderField: "Range")
        if let header = client?.authorizationHeader, !header.isEmpty {
            request.setValue(header, forHTTPHeaderField: "Authorization")
        }
        guard let (data, response) = try? await URLSession.shared.data(for: request),
              let http = response as? HTTPURLResponse,
              (200..<300).contains(http.statusCode),
              !data.isEmpty else { return nil }
        let temp = FileManager.default.temporaryDirectory
            .appendingPathComponent("fader-art-\(UUID().uuidString).\(ext)")
        defer { try? FileManager.default.removeItem(at: temp) }
        guard (try? data.write(to: temp, options: .atomic)) != nil else { return nil }
        return ext == "flac"
            ? FLACArtworkReader.extractArtwork(from: temp)
            : ID3ArtworkReader.extractArtwork(from: temp)
    }

    private func fetchData(_ url: URL) async -> Data? {
        var request = URLRequest(url: url)
        request.timeoutInterval = 20
        if let header = client?.authorizationHeader, !header.isEmpty {
            request.setValue(header, forHTTPHeaderField: "Authorization")
        }
        guard let (data, response) = try? await URLSession.shared.data(for: request),
              let http = response as? HTTPURLResponse,
              (200..<300).contains(http.statusCode),
              data.count <= 4 * 1024 * 1024 else { return nil }
        return data
    }

    private static func isCoverName(_ name: String) -> Bool {
        let lower = name.lowercased()
        let ext = (lower as NSString).pathExtension
        guard ["jpg", "jpeg", "png", "webp", "gif"].contains(ext) else { return false }
        let stem = (lower as NSString).deletingPathExtension
        return ["cover", "folder", "front", "album", "albumart", "artwork"].contains(stem)
            || stem.hasPrefix("cover") || stem.hasPrefix("folder")
    }

    private func fail(_ announce: Bool, _ message: String) {
        errorMessage = message
        if announce { /* UI reads errorMessage; no toast dependency here */ }
    }

    private static func splitName(_ name: String) -> (title: String, artist: String) {
        if let range = name.range(of: " - ") {
            let artist = String(name[..<range.lowerBound]).trimmingCharacters(in: .whitespaces)
            let title = String(name[range.upperBound...]).trimmingCharacters(in: .whitespaces)
            if !artist.isEmpty && !title.isEmpty { return (title, artist) }
        }
        return (name, "Unknown")
    }
}
