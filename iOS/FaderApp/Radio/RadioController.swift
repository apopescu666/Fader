import Foundation
import Combine
import AVFoundation
import FaderCore

enum RadioPlaybackState: String {
    case idle, connecting, buffering, playing, paused, reconnecting, error

    var isBusy: Bool {
        switch self {
        case .connecting, .buffering, .reconnecting: return true
        default: return false
        }
    }

    var label: String {
        switch self {
        case .idle: return "Ready"
        case .connecting: return "Connecting"
        case .buffering: return "Buffering"
        case .playing: return "Live"
        case .paused: return "Paused"
        case .reconnecting: return "Reconnecting"
        case .error: return "Unavailable"
        }
    }
}

struct StreamTestResult {
    var ok: Bool
    var detail: String
    var contentType: String?
}

@MainActor
final class RadioController: NSObject, ObservableObject {
    @Published private(set) var state: RadioPlaybackState = .idle
    @Published private(set) var station: RadioStation?
    @Published private(set) var activeList: RadioActiveList?
    @Published private(set) var artist: String?
    @Published private(set) var trackTitle: String?
    @Published private(set) var streamTitle: String?
    @Published private(set) var errorMessage: String?
    @Published private(set) var favorites: [RadioStation] = []
    @Published private(set) var recent: [RadioStation] = []
    @Published private(set) var custom: [RadioStation] = []
    @Published private(set) var isReconnecting = false
    @Published var volume: Double = 0.85 {
        didSet {
            let clamped = max(0, min(1, volume))
            if clamped != volume { volume = clamped; return }
            player?.volume = Float(clamped)
            FaderStorage.defaults.set(clamped, forKey: FaderStorage.Key.radioVolume)
        }
    }
    @Published var liveMetadataEnabled: Bool = true {
        didSet { FaderStorage.defaults.set(liveMetadataEnabled, forKey: FaderStorage.Key.liveMetadata) }
    }

    let client: RadioBrowserClient
    let logoService: RadioLogoService
    var onWillStart: (() -> Void)?
    var onNowPlayingChanged: (() -> Void)?
    var onRouteChanged: (() -> Void)?

    private var store: RadioStore
    private var player: AVPlayer?
    private var item: AVPlayerItem?
    private var metadataOutput: AVPlayerItemMetadataOutput?
    private var observations: [NSKeyValueObservation] = []
    private var connectTimeout: DispatchWorkItem?
    private var retryWork: DispatchWorkItem?
    private var stableWork: DispatchWorkItem?
    private var attemptsUsed = 0
    private var stoppedByUser = false
    private var startedStationID: String?
    private var recordedStationID: String?
    private let maximumRetries = 3
    private let stablePlaybackSeconds: TimeInterval = 6

    init(store: RadioStore = RadioStore(paths: FaderStorage.radioPaths),
         client: RadioBrowserClient = RadioBrowserClient(),
         logoService: RadioLogoService = .shared) {
        self.store = store
        self.client = client
        self.logoService = logoService
        self.volume = FaderStorage.defaults.object(forKey: FaderStorage.Key.radioVolume) as? Double ?? 0.85
        self.liveMetadataEnabled = FaderStorage.defaults.object(forKey: FaderStorage.Key.liveMetadata) as? Bool ?? true
        super.init()
        reloadFromStore()
        if let saved = store.session {
            station = saved.station
            activeList = saved
        }
    }

    deinit {
        connectTimeout?.cancel()
        retryWork?.cancel()
        stableWork?.cancel()
        observations.forEach { $0.invalidate() }
    }

    // MARK: - Derived

    var isActive: Bool {
        station != nil && state != .idle
    }
    var isPlaying: Bool { state == .playing || state == .buffering || state == .connecting || state == .reconnecting }
    var canGoNext: Bool { activeList?.canGoNext ?? false }
    var canGoPrevious: Bool { activeList?.canGoPrevious ?? false }
    var displayTitle: String {
        if let trackTitle, !trackTitle.isEmpty { return trackTitle }
        return station?.name ?? "Radio"
    }
    var displayArtist: String {
        if let artist, !artist.isEmpty { return artist }
        if let streamTitle, !streamTitle.isEmpty { return streamTitle }
        return station?.subtitle ?? ""
    }
    var favoritesCount: Int { favorites.count }
    var recentCount: Int { recent.count }
    var customCount: Int { custom.count }

    func isFavorite(_ station: RadioStation) -> Bool {
        favorites.contains { $0.id == station.id }
    }

    // MARK: - Playback

    func play(_ station: RadioStation, origin: RadioOrigin = .other, title: String? = nil) {
        guard station.isPlayable else {
            fail(RadioError(failure: .insecure, detail: "invalid station URL"))
            return
        }
        activateAudioSession()
        onWillStart?()
        stopPlayback(keepStation: true)
        stoppedByUser = false
        attemptsUsed = 0
        recordedStationID = nil
        startedStationID = station.id
        self.station = station
        errorMessage = nil
        artist = nil
        trackTitle = nil
        streamTitle = nil

        var list = activeList
        if list == nil || !(list?.stations.contains(where: { $0.id == station.id }) ?? false) {
            list = RadioActiveList(title: title ?? station.name, origin: origin,
                                   stations: [station], index: 0)
        } else if let index = list?.stations.firstIndex(where: { $0.id == station.id }) {
            list?.index = index
        }
        activeList = list
        if let list { store.saveSession(list) }
        state = .connecting
        startPlayer(for: station)
        onNowPlayingChanged?()
        onRouteChanged?()
    }

    func playList(_ stations: [RadioStation], index: Int, title: String, origin: RadioOrigin) {
        guard !stations.isEmpty else { return }
        let safeIndex = min(max(0, index), stations.count - 1)
        activeList = RadioActiveList(title: title, origin: origin, stations: stations, index: safeIndex)
        play(stations[safeIndex], origin: origin, title: title)
    }

    func togglePlayPause() {
        switch state {
        case .playing, .buffering, .connecting:
            player?.pause()
            state = .paused
        case .paused:
            if let player, player.currentItem != nil {
                state = .connecting
                scheduleConnectTimeout()
                player.play()
            } else if let station {
                play(station)
            }
        case .error, .idle:
            if let station { play(station) }
        case .reconnecting:
            break
        }
        onNowPlayingChanged?()
    }

    func stop() {
        stoppedByUser = true
        stopPlayback(keepStation: true)
        state = .idle
        artist = nil
        trackTitle = nil
        streamTitle = nil
        errorMessage = nil
        onNowPlayingChanged?()
    }

    func close() {
        stoppedByUser = true
        stopPlayback(keepStation: false)
        state = .idle
        station = nil
        activeList = nil
        artist = nil
        trackTitle = nil
        streamTitle = nil
        errorMessage = nil
        onRouteChanged?()
    }

    func stopForMusic() {
        guard isActive || state == .paused else { return }
        stop()
    }

    func next() {
        guard let list = activeList, list.canGoNext,
              list.stations.indices.contains(list.index + 1) else { return }
        playList(list.stations, index: list.index + 1, title: list.title, origin: list.origin)
    }

    func previous() {
        guard let list = activeList, list.canGoPrevious,
              list.stations.indices.contains(list.index - 1) else { return }
        playList(list.stations, index: list.index - 1, title: list.title, origin: list.origin)
    }

    func select(_ station: RadioStation) {
        guard !isActive else { return }
        self.station = station
        if activeList == nil || !(activeList?.stations.contains(where: { $0.id == station.id }) ?? false) {
            activeList = RadioActiveList(title: station.name, origin: .other,
                                         stations: [station], index: 0)
        }
    }

    func restore(session: RadioActiveList, autoplay: Bool) {
        guard let saved = session.station else { return }
        station = saved
        activeList = session
        if autoplay {
            play(saved, origin: session.origin, title: session.title)
        }
    }

    // MARK: - Favorites / custom

    @discardableResult
    func toggleFavorite(_ station: RadioStation) -> Bool {
        let nowFavorite = store.toggleFavorite(station)
        reloadFromStore()
        onNowPlayingChanged?()
        return nowFavorite
    }

    func addCustomStation(name: String, url: String, faviconURL: String? = nil,
                          country: String = "", genre: String = "",
                          description: String = "") -> Result<RadioStation, RadioStoreError> {
        let result = store.addCustom(name: name, url: url, faviconURL: faviconURL,
                                     country: country, genre: genre, description: description)
        reloadFromStore()
        return result
    }

    func updateCustomStation(id: String, name: String, url: String,
                             faviconURL: String? = nil, country: String = "",
                             genre: String = "", description: String = "")
        -> Result<RadioStation, RadioStoreError> {
        let result = store.updateCustom(id: id, name: name, url: url, faviconURL: faviconURL,
                                        country: country, genre: genre, description: description)
        reloadFromStore()
        if case .success(let updated) = result, station?.id == updated.id {
            station = updated
            if var list = activeList, let index = list.stations.firstIndex(where: { $0.id == updated.id }) {
                list.stations[index] = updated
                activeList = list
            }
            onNowPlayingChanged?()
        }
        return result
    }

    func removeCustomStation(_ station: RadioStation) {
        _ = store.removeCustom(station.id)
        reloadFromStore()
        clearStoredRouteIfDeleted(station.id)
        if self.station?.id == station.id {
            close()
            store.clearSession()
            return
        }
        guard var list = activeList,
              let index = list.stations.firstIndex(where: { $0.id == station.id }) else { return }
        list.stations.remove(at: index)
        if list.stations.isEmpty {
            activeList = nil
            store.clearSession()
        } else {
            list.index = min(index, list.stations.count - 1)
            activeList = list
            store.saveSession(list)
        }
    }

    func recordRecent(_ station: RadioStation) {
        store.recordRecent(station)
        reloadFromStore()
    }

    func removeRecent(_ ids: Set<String>) {
        store.removeRecent(ids)
        reloadFromStore()
    }

    func clearRecent() {
        store.clearRecent()
        reloadFromStore()
    }

    func reloadFromStore() {
        favorites = store.favorites
        recent = store.recent
        custom = store.custom
        activeList = store.session ?? activeList
    }

    private func clearStoredRouteIfDeleted(_ stationID: String) {
        let defaults = FaderStorage.defaults
        guard let data = defaults.data(forKey: FaderStorage.Key.radioStation),
              let stored = try? JSONDecoder().decode(RadioStation.self, from: data),
              stored.id == stationID else { return }
        defaults.removeObject(forKey: FaderStorage.Key.radioRoute)
        defaults.removeObject(forKey: FaderStorage.Key.radioStation)
    }

    // MARK: - AVPlayer

    private func activateAudioSession() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .default,
                                 options: [.allowAirPlay, .allowBluetoothA2DP])
        try? session.setActive(true)
    }

    private func startPlayer(for station: RadioStation) {
        activateAudioSession()
        stopPlayback(keepStation: true)
        guard let url = URL(string: station.url) else {
            fail(RadioError(failure: .insecure, detail: "invalid URL"))
            return
        }
        let item = AVPlayerItem(url: url)
        let player = AVPlayer(playerItem: item)
        player.volume = Float(volume)
        player.automaticallyWaitsToMinimizeStalling = true
        observations.append(item.observe(\.status, options: [.initial, .new]) { [weak self] item, _ in
            DispatchQueue.main.async { self?.handleItemStatus(item) }
        })
        let output = AVPlayerItemMetadataOutput(identifiers: nil)
        output.setDelegate(self, queue: .main)
        item.add(output)
        metadataOutput = output
        observations.append(item.observe(\.isPlaybackBufferEmpty, options: [.new]) { [weak self] item, _ in
            DispatchQueue.main.async {
                guard let self, item.isPlaybackBufferEmpty, self.state == .playing else { return }
                self.state = .buffering
            }
        })
        observations.append(item.observe(\.isPlaybackLikelyToKeepUp, options: [.new]) { [weak self] item, _ in
            DispatchQueue.main.async {
                guard let self, item.isPlaybackLikelyToKeepUp,
                      self.state == .buffering || self.state == .connecting else { return }
                if self.player?.timeControlStatus == .playing { self.state = .playing }
            }
        })
        observations.append(player.observe(\.timeControlStatus, options: [.initial, .new]) { [weak self] player, _ in
            DispatchQueue.main.async { self?.handleTimeControlStatus(player) }
        })
        self.item = item
        self.player = player
        player.play()
        scheduleConnectTimeout()
    }

    private func handleItemStatus(_ item: AVPlayerItem) {
        guard item === self.item else { return }
        switch item.status {
        case .readyToPlay:
            player?.play()
        case .failed:
            fail(radioError(from: item.error))
        case .unknown:
            break
        @unknown default:
            break
        }
    }

    private func handleTimeControlStatus(_ player: AVPlayer) {
        guard player === self.player, !stoppedByUser else { return }
        switch player.timeControlStatus {
        case .playing:
            connectTimeout?.cancel()
            state = .playing
            errorMessage = nil
            isReconnecting = false
            markStable()
            recordPlayIfNeeded()
            onNowPlayingChanged?()
        case .waitingToPlayAtSpecifiedRate:
            if state != .error { state = .buffering }
        case .paused:
            if state == .playing || state == .buffering || state == .connecting {
                state = .paused
            }
            onNowPlayingChanged?()
        @unknown default:
            break
        }
    }

    private func recordPlayIfNeeded() {
        guard let station, state == .playing else { return }
        guard station.id == startedStationID else { return }
        guard recordedStationID != station.id else { return }
        recordedStationID = station.id
        recordRecent(station)
        onNowPlayingChanged?()
    }

    private func scheduleConnectTimeout() {
        connectTimeout?.cancel()
        let work = DispatchWorkItem { [weak self] in
            guard let self, self.state == .connecting || self.state == .buffering else { return }
            self.fail(RadioError(failure: .timeout, detail: "No audio after 20 seconds"))
        }
        connectTimeout = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 20, execute: work)
    }

    private func markStable() {
        stableWork?.cancel()
        let work = DispatchWorkItem { [weak self] in
            self?.attemptsUsed = 0
            self?.isReconnecting = false
        }
        stableWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + stablePlaybackSeconds, execute: work)
    }

    private func fail(_ error: RadioError) {
        guard !stoppedByUser else { return }
        connectTimeout?.cancel()
        errorMessage = error.message
        state = .error
        isReconnecting = false
        onNowPlayingChanged?()
        guard error.failure != .insecure, attemptsUsed < maximumRetries,
              let station, station.isPlayable else {
            return
        }
        attemptsUsed += 1
        isReconnecting = true
        let delay = pow(2, Double(attemptsUsed - 1))
        state = .reconnecting
        let work = DispatchWorkItem { [weak self] in
            guard let self, !self.stoppedByUser, let station = self.station else { return }
            self.errorMessage = "Reconnecting…"
            self.startPlayer(for: station)
            self.state = .connecting
        }
        retryWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: work)
    }

    private func stopPlayback(keepStation: Bool) {
        connectTimeout?.cancel(); connectTimeout = nil
        retryWork?.cancel(); retryWork = nil
        stableWork?.cancel(); stableWork = nil
        observations.forEach { $0.invalidate() }
        observations.removeAll()
        metadataOutput?.setDelegate(nil, queue: nil)
        metadataOutput = nil
        player?.pause()
        player?.replaceCurrentItem(with: nil)
        player = nil
        item = nil
        if !keepStation {
            station = nil
            activeList = nil
        }
    }

    private func radioError(from error: Error?) -> RadioError {
        guard let error = error as NSError? else {
            return RadioError(failure: .unavailable)
        }
        if error.domain == NSURLErrorDomain {
            switch error.code {
            case NSURLErrorNotConnectedToInternet, NSURLErrorNetworkConnectionLost,
                 NSURLErrorCannotFindHost, NSURLErrorCannotConnectToHost:
                return RadioError(failure: .offline)
            case NSURLErrorTimedOut:
                return RadioError(failure: .timeout)
            case NSURLErrorSecureConnectionFailed, NSURLErrorServerCertificateUntrusted,
                 NSURLErrorServerCertificateHasBadDate, NSURLErrorServerCertificateHasUnknownRoot,
                 NSURLErrorServerCertificateNotYetValid:
                return RadioError(failure: .insecure)
            default:
                break
            }
        }
        let text = error.localizedDescription.lowercased()
        if text.contains("codec") || text.contains("format") || text.contains("decode") {
            return RadioError(failure: .parse)
        }
        if text.contains("403") || text.contains("401") {
            return RadioError(failure: .client)
        }
        return RadioError(failure: .unavailable)
    }
}

extension RadioController: AVPlayerItemMetadataOutputPushDelegate {
    nonisolated func metadataOutput(_ output: AVPlayerItemMetadataOutput,
                                    didOutputTimedMetadataGroups groups: [AVTimedMetadataGroup],
                                    from track: AVPlayerItemTrack?) {
        Task { @MainActor [weak self] in
            guard let self, self.liveMetadataEnabled else { return }
            var items: [RadioMetadataItem] = []
            for group in groups {
                for entry in group.items {
                    guard let loaded = try? await entry.load(.value),
                          let raw = loaded as? String else { continue }
                    let attributes = try? await entry.load(.extraAttributes)
                    let info = attributes?
                        .first(where: { $0.key.rawValue.lowercased() == "info" })?
                        .value as? String
                    items.append(RadioMetadataItem(
                        key: (entry.key as? String) ?? "",
                        commonKey: entry.commonKey?.rawValue,
                        extraInfo: info,
                        value: raw
                    ))
                }
            }
            self.applyMetadata(RadioMetadataInterpreter.interpret(items: items))
        }
    }

    private func applyMetadata(_ fields: RadioMetadataFields) {
        guard !fields.isEmpty else { return }
        if let raw = fields.streamTitle, let parsed = IcyTitleParser.parse(raw) {
            setMetadata(artist: parsed.artist, title: parsed.title, raw: parsed.raw)
            return
        }
        if let rawTitle = fields.title {
            if let value = fields.artist, !value.isEmpty, value != rawTitle {
                setMetadata(artist: value, title: rawTitle, raw: "\(value) - \(rawTitle)")
            } else if let parsed = IcyTitleParser.parse(rawTitle) {
                setMetadata(artist: parsed.artist, title: parsed.title, raw: parsed.raw)
            }
            return
        }
        if let value = fields.artist, !value.isEmpty, artist != value {
            artist = value
            onNowPlayingChanged?()
        }
    }

    private func setMetadata(artist newArtist: String?, title newTitle: String, raw: String) {
        guard streamTitle != raw || artist != newArtist || trackTitle != newTitle else { return }
        streamTitle = raw
        artist = newArtist
        trackTitle = newTitle
        onNowPlayingChanged?()
    }
}

enum RadioNetwork {
    /// HEAD-like secure probe used for HTTP-only directory results.
    static let probe: RadioStreamProbe = { url in
        var request = URLRequest(url: url)
        request.timeoutInterval = 4
        request.setValue("Fader/2.0.78 (iPhone)", forHTTPHeaderField: "User-Agent")
        request.setValue("1", forHTTPHeaderField: "Icy-MetaData")
        do {
            let (bytes, response) = try await URLSession.shared.bytes(for: request)
            guard let http = response as? HTTPURLResponse else { return false }
            let type = (http.value(forHTTPHeaderField: "Content-Type") ?? "").lowercased()
            bytes.task.cancel()
            guard (200..<400).contains(http.statusCode) else { return false }
            return type.isEmpty || type.contains("audio") || type.contains("mpegurl")
                || type.contains("ogg") || type.contains("aac")
        } catch {
            return false
        }
    }
}

enum RadioTester {
    static func test(_ raw: String) async -> StreamTestResult {
        guard let secure = RadioURLPolicy.secure(raw), let url = URL(string: secure) else {
            return StreamTestResult(ok: false, detail: "Enter a valid HTTPS stream URL.", contentType: nil)
        }
        var request = URLRequest(url: url)
        request.timeoutInterval = 12
        request.setValue("Fader/2.0.78 (iPhone)", forHTTPHeaderField: "User-Agent")
        request.setValue("1", forHTTPHeaderField: "Icy-MetaData")
        do {
            let (bytes, response) = try await URLSession.shared.bytes(for: request)
            guard let http = response as? HTTPURLResponse else {
                return StreamTestResult(ok: false, detail: "The server did not answer with HTTP.", contentType: nil)
            }
            let contentType = http.value(forHTTPHeaderField: "Content-Type")
            if (200..<400).contains(http.statusCode) {
                bytes.task.cancel()
                return StreamTestResult(ok: true, detail: "Stream answered with HTTP \(http.statusCode).", contentType: contentType)
            }
            bytes.task.cancel()
            return StreamTestResult(ok: false, detail: "The station answered with HTTP \(http.statusCode).", contentType: contentType)
        } catch {
            return StreamTestResult(ok: false, detail: error.localizedDescription, contentType: nil)
        }
    }
}
