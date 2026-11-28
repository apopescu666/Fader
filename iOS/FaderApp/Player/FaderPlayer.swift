import Foundation
import Combine
import SwiftUI
import AVFoundation
import FaderCore

/// Two-AVAudioPlayer crossfade engine, ported from the macOS Player.
/// The iPhone edition keeps the same timing, index and source rules; the only
/// platform additions are the audio session and "Opened from Files" source.
@MainActor
final class FaderPlayer: NSObject, ObservableObject {
    @Published private(set) var queue: [Track] = []
    @Published private(set) var folderTracks: [Track] = []
    @Published private(set) var openedTracks: [Track] = []
    @Published private(set) var isFolderPlayback = false
    @Published private(set) var isOpenedFromFiles = false
    @Published private(set) var currentIndex = -1
    @Published private(set) var isPlaying = false
    @Published private(set) var isCrossfading = false
    @Published private(set) var elapsed: Double = 0
    @Published private(set) var progress: Double = 0
    @Published private(set) var status = "Ready. Add a folder or playlist to begin."
    @Published var volume: Double
    @Published var crossfade: Double
    @Published var shuffle = false
    @Published var repeatMode: RepeatMode = .off
    @Published private(set) var source = PlaybackSource()
    @Published private(set) var isMuted = false
    @Published private(set) var isRemotePlayback = false
    @Published private(set) var remoteBuffering = false

    private var lastVolume: Double
    private var players: [AVAudioPlayer?] = [nil, nil]
    private var active = 0
    private var startWall: [TimeInterval] = [0, 0]
    private var pausedAccum: [TimeInterval] = [0, 0]
    private var pauseStart: TimeInterval?
    private var timer: Timer?
    private var lastUIUpdate: TimeInterval = 0
    private var lastPositionSave: TimeInterval = 0
    private var preRoll = false
    private var crossfadeState: Crossfade?
    private var fadeIn: FadeIn?
    private var fadeOut: FadeOut?
    private var pendingRestorePosition: Double = 0
    private var openedResumeIndex = -1
    private var openedResumePath: String?
    private var remotePlayer: AVPlayer?
    private var remoteItem: AVPlayerItem?
    private var remoteStatusObservation: NSKeyValueObservation?
    private var remoteTimeControlObservation: NSKeyValueObservation?
    private var remoteEndObserver: NSObjectProtocol?
    private var remoteFailed = false

    var onSessionChanged: ((PlaybackSnapshot) -> Void)?
    var onPositionChanged: ((Double) -> Void)?
    var onNowPlayingChanged: (() -> Void)?
    var onPlaybackStarted: (() -> Void)?
    var onPlaybackPaused: (() -> Void)?
    var accessURL: ((URL) -> Bool)?
    /// Returns HTTP headers (including WebDAV Basic auth) for a remote track.
    var remoteHeadersProvider: ((URL) -> [String: String]?)?

    private struct Crossfade {
        let start: TimeInterval
        let duration: TimeInterval
        let outgoing: AVAudioPlayer
        let outgoingStart: Float
        let outgoingSlot: Int
        let incomingSlot: Int
    }

    private struct FadeIn {
        let start: TimeInterval
        let duration: TimeInterval
        let slot: Int
    }

    private struct FadeOut {
        let start: TimeInterval
        let duration: TimeInterval
        let slot: Int
        let startVolume: Float
    }

    override init() {
        let defaults = FaderStorage.defaults
        let savedVolume = defaults.object(forKey: FaderStorage.Key.volume) as? Double ?? 1
        volume = savedVolume
        lastVolume = savedVolume > 0 ? savedVolume : 1
        crossfade = defaults.object(forKey: FaderStorage.Key.crossfade) as? Double ?? 3
        super.init()
        timer = Timer.scheduledTimer(withTimeInterval: 0.03, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.tick() }
        }
        if let timer { RunLoop.main.add(timer, forMode: .common) }
    }

    deinit {
        timer?.invalidate()
    }

    // MARK: - Derived state

    var playbackTracks: [Track] {
        if isOpenedFromFiles { return openedTracks }
        return isFolderPlayback ? folderTracks : queue
    }

    var currentTrack: Track? {
        guard playbackTracks.indices.contains(currentIndex) else { return nil }
        return playbackTracks[currentIndex]
    }

    var currentDuration: Double {
        if isRemotePlayback, let remoteItem {
            let seconds = remoteItem.duration.seconds
            if seconds.isFinite, seconds > 0 { return seconds }
        }
        if let track = currentTrack, track.duration > 0 { return track.duration }
        if let player = players[active] { return player.duration }
        return 0
    }

    var canGoNext: Bool { nextIndex(currentIndex) != nil }
    var canGoPrevious: Bool { previousIndex(currentIndex) != currentIndex }

    var snapshot: PlaybackSnapshot {
        PlaybackSnapshot(
            queue: queue,
            folderTracks: folderTracks,
            isFolderPlayback: isFolderPlayback,
            currentIndex: isOpenedFromFiles ? max(0, openedResumeIndex) : currentIndex,
            shuffle: shuffle,
            repeatMode: repeatMode
        )
    }

    // MARK: - Session

    func restore(snapshot: PlaybackSnapshot, savedPosition: Double) {
        stopPlayers()
        queue = snapshot.queue
        folderTracks = snapshot.folderTracks
        isFolderPlayback = snapshot.isFolderPlayback
        shuffle = snapshot.shuffle
        repeatMode = snapshot.repeatMode
        if let raw = FaderStorage.defaults.string(forKey: FaderStorage.Key.sourceKind),
           let kind = PlaybackSourceKind(rawValue: raw),
           kind != .files, kind != .radio {
            source = PlaybackSource(kind: kind,
                                    name: FaderStorage.defaults.string(forKey: FaderStorage.Key.sourceName) ?? "",
                                    identifier: FaderStorage.defaults.string(forKey: FaderStorage.Key.sourceID) ?? "")
        }
        isOpenedFromFiles = false
        openedTracks = []
        let tracks = playbackTracks
        if tracks.isEmpty {
            currentIndex = -1
            status = "Ready. Add a folder or playlist to begin."
            return
        }
        currentIndex = min(max(0, snapshot.currentIndex), tracks.count - 1)
        pendingRestorePosition = max(0, savedPosition)
        elapsed = pendingRestorePosition
        progress = tracks[currentIndex].duration > 0
            ? min(1, pendingRestorePosition / tracks[currentIndex].duration) : 0
        status = "Previous playback restored. Press Play to continue."
        notify()
    }

    func saveNow() {
        onSessionChanged?(snapshot)
        onPositionChanged?(max(0, elapsed))
    }

    // MARK: - Playback

    func play() {
        if isPlaying { resume(); return }
        if isRemotePlayback, remotePlayer != nil { resume(); return }
        if let player = players[active], player.currentTime > 0, currentTrack != nil {
            resume()
            return
        }
        guard !playbackTracks.isEmpty else { return }
        let index = currentIndex >= 0 ? currentIndex : 0
        let restorePosition = pendingRestorePosition
        pendingRestorePosition = 0
        playIndex(index, startAt: restorePosition)
    }

    func playIndex(_ index: Int, startAt: Double = 0) {
        pendingRestorePosition = 0
        let tracks = playbackTracks
        guard tracks.indices.contains(index) else { return }
        if tracks[index].isRemote {
            startRemote(index, startAt: startAt)
        } else {
            playLocalIndex(index, startAt: startAt)
        }
    }

    private func playLocalIndex(_ index: Int, startAt: Double = 0) {
        let tracks = playbackTracks
        guard tracks.indices.contains(index) else { return }
        activateAudioSession()
        stopPlayers()
        active = 0
        let track = tracks[index]
        guard let player = makePlayer(track) else { return }
        players[0] = player
        player.delegate = self
        player.volume = 0
        player.prepareToPlay()
        let target = startAt > 0 ? min(startAt, max(0, player.duration - 0.1)) : 0
        player.currentTime = target
        guard player.play() else {
            fail(track: track, message: "Couldn't play this song.")
            return
        }
        currentIndex = index
        startWall[0] = Date().timeIntervalSinceReferenceDate
        pausedAccum[0] = 0
        pauseStart = nil
        elapsed = target
        progress = player.duration > 0 ? min(1, target / player.duration) : 0
        preRoll = false
        isPlaying = true
        isCrossfading = false
        crossfadeState = nil
        fadeOut = nil
        fadeIn = FadeIn(start: Date().timeIntervalSinceReferenceDate, duration: 1, slot: 0)
        status = "Now playing: \(track.title)"
        if track.duration <= 0, player.duration > 0 {
            updateDuration(for: index, duration: player.duration)
        }
        onPlaybackStarted?()
        notify()
    }

    private func startRemote(_ index: Int, startAt: Double = 0) {
        let tracks = playbackTracks
        guard tracks.indices.contains(index) else { return }
        let track = tracks[index]
        guard let raw = track.remoteURL, let url = URL(string: raw),
              url.scheme?.lowercased() == "https" else {
            fail(track: track, message: "This NAS track does not have a secure HTTPS URL.")
            return
        }
        activateAudioSession()
        stopPlayers()
        let headers = remoteHeadersProvider?(url) ?? [:]
        var options: [String: Any] = [:]
        if !headers.isEmpty {
            options["AVURLAssetHTTPHeaderFieldsKey"] = headers
        }
        let asset = AVURLAsset(url: url, options: options.isEmpty ? nil : options)
        let item = AVPlayerItem(asset: asset)
        let player = AVPlayer(playerItem: item)
        player.volume = Float(volume)
        player.automaticallyWaitsToMinimizeStalling = true
        remoteItem = item
        remotePlayer = player
        currentIndex = index
        isRemotePlayback = true
        remoteFailed = false
        remoteBuffering = true
        isPlaying = true
        isCrossfading = false
        preRoll = false
        elapsed = startAt
        progress = 0
        status = "Connecting to NAS…"
        remoteStatusObservation = item.observe(\.status, options: [.initial, .new]) { [weak self] item, _ in
            DispatchQueue.main.async { self?.handleRemoteStatus(item) }
        }
        remoteTimeControlObservation = player.observe(\.timeControlStatus, options: [.new]) { [weak self] player, _ in
            DispatchQueue.main.async { self?.handleRemoteTimeControl(player) }
        }
        remoteEndObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main
        ) { [weak self] _ in
            Task { @MainActor in self?.handleRemoteEnded() }
        }
        if startAt > 0 {
            player.seek(to: CMTime(seconds: startAt, preferredTimescale: 600),
                        toleranceBefore: .zero, toleranceAfter: .zero)
        }
        player.play()
        status = "Now playing: \(track.title)"
        onPlaybackStarted?()
        onSessionChanged?(snapshot)
        notify()
    }

    private func handleRemoteStatus(_ item: AVPlayerItem) {
        guard item === remoteItem else { return }
        switch item.status {
        case .readyToPlay:
            let seconds = item.duration.seconds
            if seconds.isFinite, seconds > 0 {
                updateDuration(for: currentIndex, duration: seconds)
            }
            remoteBuffering = false
            if isPlaying { remotePlayer?.play() }
            notify()
        case .failed:
            remoteFailed = true
            isPlaying = false
            remoteBuffering = false
            status = "NAS playback failed. Check the share and network."
            onNowPlayingChanged?()
            notify()
        default:
            break
        }
    }

    private func handleRemoteTimeControl(_ player: AVPlayer) {
        guard player === remotePlayer, isRemotePlayback else { return }
        switch player.timeControlStatus {
        case .playing:
            remoteBuffering = false
            isPlaying = true
        case .waitingToPlayAtSpecifiedRate:
            remoteBuffering = true
        default:
            break
        }
        notify()
    }

    private func tickRemote(_ now: TimeInterval) {
        guard isPlaying, let player = remotePlayer, currentTrack != nil else { return }
        let seconds = player.currentTime().seconds
        if seconds.isFinite { elapsed = max(0, seconds) }
        let duration = currentDuration
        progress = duration > 0 ? min(max(0, elapsed / duration), 1) : 0
        if now - lastUIUpdate >= 0.09 {
            lastUIUpdate = now
            onNowPlayingChanged?()
        }
        if now - lastPositionSave >= 2 {
            lastPositionSave = now
            onPositionChanged?(elapsed)
        }
        guard !preRoll, duration > 0, seconds.isFinite else { return }
        if seconds >= duration - 0.15 {
            preRoll = true
            if let next = nextIndex(currentIndex) {
                playIndex(next)
            } else {
                finishRemote()
            }
        }
    }

    private func handleRemoteEnded() {
        guard isRemotePlayback, !preRoll else { return }
        preRoll = true
        if let next = nextIndex(currentIndex) {
            playIndex(next)
        } else {
            finishRemote()
        }
    }

    private func finishRemote() {
        stopPlayers()
        isPlaying = false
        status = "Finished."
        elapsed = 0
        progress = 0
        savePosition(force: true)
        notify()
    }

    private func stopRemotePlayback() {
        remoteEndObserver.map { NotificationCenter.default.removeObserver($0) }
        remoteEndObserver = nil
        remoteStatusObservation?.invalidate()
        remoteStatusObservation = nil
        remoteTimeControlObservation?.invalidate()
        remoteTimeControlObservation = nil
        remotePlayer?.pause()
        remotePlayer?.replaceCurrentItem(with: nil)
        remotePlayer = nil
        remoteItem = nil
        isRemotePlayback = false
        remoteBuffering = false
        remoteFailed = false
    }

    func pause() {
        if isRemotePlayback {
            remotePlayer?.pause()
            isPlaying = false
            status = "Paused."
            savePosition(force: true)
            notify()
            onPlaybackPaused?()
            return
        }
        for player in players.compactMap({ $0 }) { player.pause() }
        pauseStart = Date().timeIntervalSinceReferenceDate
        isPlaying = false
        status = "Paused."
        savePosition(force: true)
        notify()
        onPlaybackPaused?()
    }

    func resume() {
        if isRemotePlayback, let remotePlayer {
            activateAudioSession()
            remotePlayer.play()
            isPlaying = true
            status = "Playing."
            notify()
            onPlaybackStarted?()
            return
        }
        guard let player = players[active] else { play(); return }
        let now = Date().timeIntervalSinceReferenceDate
        if let pauseStart {
            pausedAccum[active] += now - pauseStart
            self.pauseStart = nil
        }
        activateAudioSession()
        player.play()
        isPlaying = true
        status = "Playing."
        notify()
        onPlaybackStarted?()
    }

    func togglePlay() {
        isPlaying ? pause() : play()
    }

    func stop() {
        stopPlayers()
        isPlaying = false
        isCrossfading = false
        elapsed = 0
        progress = 0
        pendingRestorePosition = 0
        status = "Stopped."
        savePosition(force: true)
        notify()
    }

    func next(manual: Bool = false) {
        _ = manual
        guard let index = nextIndex(currentIndex) else {
            fadeOutAndStop()
            return
        }
        let targetIsRemote = playbackTracks.indices.contains(index) && playbackTracks[index].isRemote
        if isPlaying, !isRemotePlayback, !targetIsRemote {
            crossfadeTo(index)
        } else {
            playIndex(index)
        }
    }

    func previous() {
        guard !playbackTracks.isEmpty else { return }
        if elapsed > 3 {
            playIndex(currentIndex)
            return
        }
        let index = previousIndex(currentIndex)
        let targetIsRemote = playbackTracks.indices.contains(index) && playbackTracks[index].isRemote
        if isPlaying, index != currentIndex, !isRemotePlayback, !targetIsRemote {
            crossfadeTo(index)
        } else {
            playIndex(index)
        }
    }

    func seek(to seconds: Double) {
        if isRemotePlayback, let remotePlayer, let track = currentTrack {
            let duration = max(track.duration, currentDuration)
            let target = max(0, min(seconds, max(0, duration - 0.05)))
            remotePlayer.seek(to: CMTime(seconds: target, preferredTimescale: 600),
                              toleranceBefore: .zero, toleranceAfter: .zero)
            elapsed = target
            progress = duration > 0 ? target / duration : 0
            preRoll = false
            savePosition(force: true)
            notify()
            return
        }
        guard let player = players[active], let track = currentTrack else { return }
        let duration = max(track.duration, player.duration)
        let target = max(0, min(seconds, max(0, duration - 0.05)))
        let wasPlaying = isPlaying
        if wasPlaying { player.pause() }
        player.currentTime = target
        let reference = pauseStart ?? Date().timeIntervalSinceReferenceDate
        startWall[active] = reference - target
        pausedAccum[active] = 0
        elapsed = target
        progress = duration > 0 ? target / duration : 0
        preRoll = false
        if wasPlaying { player.play() }
        savePosition(force: true)
        notify()
    }

    // MARK: - Sources and queue

    func playQueue(index: Int) {
        guard queue.indices.contains(index) else { return }
        leaveOpenedFiles()
        isFolderPlayback = false
        currentIndex = index
        setSource(PlaybackSource(kind: .queue, name: "Current Queue"))
        playIndex(index)
    }

    func playFolder(tracks: [Track], index: Int, source: PlaybackSource) {
        guard tracks.indices.contains(index) else { return }
        stopPlayers()
        isOpenedFromFiles = false
        openedTracks = []
        folderTracks = tracks
        isFolderPlayback = true
        currentIndex = index
        self.source = source
        pendingRestorePosition = 0
        playIndex(index)
        onSessionChanged?(snapshot)
    }

    func playPlaylist(tracks: [Track], index: Int, name: String, id: UUID) {
        playFolder(tracks: tracks, index: index,
                   source: PlaybackSource(kind: .playlist, name: name, identifier: id.uuidString))
    }

    func openFiles(_ tracks: [Track]) {
        guard !tracks.isEmpty else { return }
        if !isOpenedFromFiles {
            openedResumeIndex = currentIndex
            openedResumePath = currentTrack?.path
            savePosition(force: true)
        }
        stopPlayers()
        isOpenedFromFiles = true
        isFolderPlayback = false
        openedTracks = tracks
        currentIndex = 0
        source = PlaybackSource(kind: .files, name: "Opened from Files")
        playIndex(0)
        onSessionChanged?(snapshot)
    }

    func leaveOpenedFiles() {
        guard isOpenedFromFiles else { return }
        stopPlayers()
        isOpenedFromFiles = false
        openedTracks = []
        let base = isFolderPlayback ? folderTracks : queue
        if base.isEmpty {
            currentIndex = -1
        } else if let openedResumePath, let index = base.firstIndex(where: { $0.path == openedResumePath }) {
            currentIndex = index
        } else {
            currentIndex = min(max(0, openedResumeIndex), base.count - 1)
        }
        isPlaying = false
        elapsed = 0
        progress = 0
    }

    func setSource(_ source: PlaybackSource) {
        self.source = source
        FaderStorage.defaults.set(source.kind.rawValue, forKey: FaderStorage.Key.sourceKind)
        FaderStorage.defaults.set(source.name, forKey: FaderStorage.Key.sourceName)
        FaderStorage.defaults.set(source.identifier, forKey: FaderStorage.Key.sourceID)
    }

    func appendToQueue(_ tracks: [Track]) {
        var paths = Set(queue.map(\.normalizedPath))
        for track in tracks where paths.insert(track.normalizedPath).inserted {
            queue.append(track)
        }
        onSessionChanged?(snapshot)
        notify()
    }

    func insertIntoQueue(_ tracks: [Track], at slot: Int) {
        var paths = Set(queue.map(\.normalizedPath))
        let unique = tracks.filter { paths.insert($0.normalizedPath).inserted }
        guard !unique.isEmpty else { return }
        let insertion = min(max(0, slot), queue.count)
        if !isFolderPlayback, !isOpenedFromFiles, currentIndex >= insertion {
            currentIndex += unique.count
        }
        queue.insert(contentsOf: unique, at: insertion)
        onSessionChanged?(snapshot)
        notify()
    }

    func removeQueue(at indexes: Set<Int>) {
        guard !indexes.isEmpty else { return }
        let wasCurrent = !isFolderPlayback && !isOpenedFromFiles && indexes.contains(currentIndex)
        if wasCurrent { stop() }
        let oldIndex = currentIndex
        queue = queue.enumerated().filter { !indexes.contains($0.offset) }.map(\.element)
        if !isFolderPlayback, !isOpenedFromFiles {
            if wasCurrent {
                currentIndex = -1
            } else {
                currentIndex = oldIndex - indexes.filter { $0 < oldIndex }.count
            }
        }
        onSessionChanged?(snapshot)
        notify()
    }

    func clearQueue() {
        if !isFolderPlayback && !isOpenedFromFiles { stop() }
        queue.removeAll()
        currentIndex = isFolderPlayback ? currentIndex : -1
        onSessionChanged?(snapshot)
        notify()
    }

    func reorderQueue(sourcePath: String, destinationPath: String, after: Bool) {
        guard queue.contains(where: { $0.path == sourcePath }),
              let destination = queue.firstIndex(where: { $0.path == destinationPath }) else { return }
        let slot = destination + (after ? 1 : 0)
        guard let reordered = FaderReorderEngine.reorder(queue.map(\.path), moving: sourcePath,
                                                        toInsertionSlot: slot) else { return }
        let byPath = Dictionary(uniqueKeysWithValues: queue.map { ($0.path, $0) })
        let currentPath = currentTrack?.path
        queue = reordered.compactMap { byPath[$0] }
        if let currentPath, let index = queue.firstIndex(where: { $0.path == currentPath }),
           !isFolderPlayback, !isOpenedFromFiles {
            currentIndex = index
        }
        onSessionChanged?(snapshot)
        notify()
    }

    func moveQueue(from source: IndexSet, to destination: Int) {
        guard !isFolderPlayback, !isOpenedFromFiles else { return }
        let currentPath = currentTrack?.path
        queue.move(fromOffsets: source, toOffset: destination)
        if let currentPath, let index = queue.firstIndex(where: { $0.path == currentPath }) {
            currentIndex = index
        }
        onSessionChanged?(snapshot)
        notify()
    }

    // MARK: - Volume / modes

    func setVolume(_ value: Double, persist: Bool = true) {
        let clamped = max(0, min(1, value))
        volume = clamped
        if clamped > 0 { lastVolume = clamped; isMuted = false }
        if isRemotePlayback {
            remotePlayer?.volume = Float(clamped)
        } else if crossfadeState == nil, fadeOut == nil {
            players[active]?.volume = Float(clamped)
        }
        if persist {
            FaderStorage.defaults.set(clamped, forKey: FaderStorage.Key.volume)
        }
        notify()
    }

    func toggleMute() {
        if isMuted {
            setVolume(lastVolume, persist: false)
        } else {
            lastVolume = max(0.05, volume)
            isMuted = true
            volume = 0
            players[active]?.volume = 0
            remotePlayer?.volume = 0
            notify()
        }
    }

    func setCrossfade(_ value: Double) {
        crossfade = max(0, min(10, value))
        FaderStorage.defaults.set(crossfade, forKey: FaderStorage.Key.crossfade)
        notify()
    }

    func toggleShuffle() {
        shuffle.toggle()
        onSessionChanged?(snapshot)
        notify()
    }

    func cycleRepeat() {
        switch repeatMode {
        case .off: repeatMode = .all
        case .all: repeatMode = .one
        case .one: repeatMode = .off
        }
        onSessionChanged?(snapshot)
        notify()
    }

    // MARK: - Indexing

    private func nextIndex(_ from: Int) -> Int? {
        let count = playbackTracks.count
        guard count > 0 else { return nil }
        if repeatMode == .one { return from }
        if isOpenedFromFiles, count == 1 { return nil }
        if shuffle {
            guard count > 1 else { return from }
            var index = from
            while index == from { index = Int.random(in: 0..<count) }
            return index
        }
        if from + 1 < count { return from + 1 }
        return repeatMode == .all ? 0 : nil
    }

    private func previousIndex(_ from: Int) -> Int {
        let count = playbackTracks.count
        guard count > 0 else { return 0 }
        if shuffle, count > 1 { return Int.random(in: 0..<count) }
        if from - 1 >= 0 { return from - 1 }
        return repeatMode == .all ? count - 1 : 0
    }

    // MARK: - Tick

    private func tick() {
        let now = Date().timeIntervalSinceReferenceDate
        if isRemotePlayback {
            tickRemote(now)
            return
        }
        guard isPlaying, let player = players[active], let track = currentTrack else { return }
        applyFades(now)
        let value = now - startWall[active] - pausedAccum[active]
        elapsed = max(0, value)
        let duration = max(track.duration, player.duration)
        progress = duration > 0 ? min(max(0, value / duration), 1) : 0
        if now - lastUIUpdate >= 0.09 {
            lastUIUpdate = now
            onNowPlayingChanged?()
        }
        if now - lastPositionSave >= 2 {
            lastPositionSave = now
            onPositionChanged?(elapsed)
        }
        guard !preRoll else { return }
        let remaining = duration - value
        if crossfade > 0.05, remaining <= crossfade, remaining > 0 {
            preRoll = true
            if let next = nextIndex(currentIndex) { crossfadeTo(next) } else { fadeOutAndStop() }
        } else if crossfade <= 0.05, duration > 0, value >= duration {
            preRoll = true
            if let next = nextIndex(currentIndex) { crossfadeTo(next) } else { fadeOutAndStop() }
        }
    }

    private func crossfadeTo(_ index: Int) {
        let tracks = playbackTracks
        guard tracks.indices.contains(index) else { return }
        if isRemotePlayback || tracks[index].isRemote {
            playIndex(index)
            return
        }
        activateAudioSession()
        let track = tracks[index]
        guard let incoming = makePlayer(track) else { return }
        incoming.delegate = self
        incoming.volume = 0
        incoming.prepareToPlay()
        let outgoingSlot = active
        guard let outgoing = players[outgoingSlot] else { return }
        let incomingSlot = 1 - outgoingSlot
        players[incomingSlot]?.stop()
        players[incomingSlot] = incoming
        guard incoming.play() else {
            fail(track: track, message: "Couldn't play the next song.")
            return
        }
        active = incomingSlot
        currentIndex = index
        startWall[incomingSlot] = Date().timeIntervalSinceReferenceDate
        pausedAccum[incomingSlot] = 0
        elapsed = 0
        progress = 0
        preRoll = false
        fadeOut = nil
        fadeIn = nil
        let now = Date().timeIntervalSinceReferenceDate
        if crossfade <= 0.05 {
            incoming.volume = Float(volume)
            outgoing.stop()
            players[outgoingSlot] = nil
            isCrossfading = false
        } else {
            isCrossfading = true
            crossfadeState = Crossfade(start: now, duration: crossfade,
                                       outgoing: outgoing, outgoingStart: outgoing.volume,
                                       outgoingSlot: outgoingSlot, incomingSlot: incomingSlot)
        }
        if track.duration <= 0, incoming.duration > 0 {
            updateDuration(for: index, duration: incoming.duration)
        }
        status = "Now playing: \(track.title)"
        onSessionChanged?(snapshot)
        notify()
    }

    private func applyFades(_ now: TimeInterval) {
        if let fade = fadeIn {
            let t = min(1, max(0, (now - fade.start) / fade.duration))
            players[fade.slot]?.volume = Float(volume * t)
            if t >= 1 { fadeIn = nil }
        }
        if let cross = crossfadeState {
            let t = min(1, max(0, (now - cross.start) / cross.duration))
            cross.outgoing.volume = cross.outgoingStart * Float(1 - t)
            players[cross.incomingSlot]?.volume = Float(volume * t)
            if t >= 1 {
                cross.outgoing.stop()
                players[cross.outgoingSlot] = nil
                crossfadeState = nil
                isCrossfading = false
                onNowPlayingChanged?()
            }
        }
        if let fade = fadeOut {
            let t = min(1, max(0, (now - fade.start) / fade.duration))
            players[fade.slot]?.volume = fade.startVolume * Float(1 - t)
            if t >= 1 {
                fadeOut = nil
                finishFadeOut()
            }
        }
    }

    private func fadeOutAndStop() {
        guard let player = players[active] else { stop(); return }
        let now = Date().timeIntervalSinceReferenceDate
        fadeOut = FadeOut(start: now, duration: max(crossfade, 1),
                          slot: active, startVolume: player.volume)
    }

    private func finishFadeOut() {
        stopPlayers()
        isPlaying = false
        isCrossfading = false
        elapsed = 0
        progress = 0
        status = "Finished."
        savePosition(force: true)
        notify()
    }

    // MARK: - Player helpers

    private func makePlayer(_ track: Track) -> AVAudioPlayer? {
        guard !track.isRemote else { return nil }
        _ = accessURL?(track.url)
        guard FileManager.default.fileExists(atPath: track.url.path) else {
            fail(track: track, message: "The file is missing. It may be unavailable in Files.")
            return nil
        }
        do {
            let player = try AVAudioPlayer(contentsOf: track.url)
            player.volume = 0
            return player
        } catch {
            fail(track: track, message: "Couldn't play \(track.title). The audio format may be unsupported.")
            return nil
        }
    }

    private func stopPlayers() {
        stopRemotePlayback()
        for index in players.indices {
            players[index]?.stop()
            players[index]?.delegate = nil
            players[index] = nil
        }
        fadeIn = nil
        crossfadeState = nil
        fadeOut = nil
        active = 0
        isCrossfading = false
        pauseStart = nil
        preRoll = false
    }

    private func fail(track: Track, message: String) {
        _ = track
        isPlaying = false
        status = message
        onNowPlayingChanged?()
        notify()
    }

    private func updateDuration(for index: Int, duration: Double) {
        let tracks = playbackTracks
        guard tracks.indices.contains(index) else { return }
        if isOpenedFromFiles {
            openedTracks[index].duration = duration
        } else if isFolderPlayback {
            folderTracks[index].duration = duration
        } else {
            queue[index].duration = duration
        }
        onSessionChanged?(snapshot)
    }

    private func activateAudioSession() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .default, options: [.allowAirPlay, .allowBluetoothA2DP])
        try? session.setActive(true)
    }

    private func savePosition(force: Bool) {
        let now = Date().timeIntervalSinceReferenceDate
        guard force || now - lastPositionSave >= 2 else { return }
        lastPositionSave = now
        onPositionChanged?(max(0, elapsed))
    }

    private func notify() {
        onNowPlayingChanged?()
        objectWillChange.send()
    }

    func handleFinished(_ player: AVAudioPlayer) {
        guard player === players[active], isPlaying else { return }
        if preRoll { return }
        preRoll = true
        if let next = nextIndex(currentIndex) {
            crossfadeTo(next)
        } else {
            fadeOutAndStop()
        }
    }
}

extension FaderPlayer: AVAudioPlayerDelegate {
    nonisolated func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
        Task { @MainActor [weak self] in self?.handleFinished(player) }
    }

    nonisolated func audioPlayerDecodeErrorDidOccur(_ player: AVAudioPlayer, error: Error?) {
        Task { @MainActor [weak self] in
            guard let self, player === self.players[self.active] else { return }
            self.isPlaying = false
            self.status = "The audio file could not be decoded."
            self.notify()
        }
    }
}

extension Array where Element == Track {
    var totalDuration: Double { reduce(0) { $0 + $1.duration } }
}
