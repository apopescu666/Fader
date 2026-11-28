import Foundation
import SwiftUI

// iOS-only platform types used by AppState, replaced for macOS type-checking.
final class UIImage {
    var size: CGSize = .zero
    init?(data: Data) {}
}

final class MPMediaItemArtwork {
    init(boundsSize: CGSize, requestHandler: @escaping (CGSize) -> UIImage) {}
}

let MPMediaItemPropertyTitle = "title"
let MPMediaItemPropertyArtist = "artist"
let MPMediaItemPropertyAlbumTitle = "album"
let MPMediaItemPropertyPlaybackDuration = "duration"
let MPMediaItemPropertyArtwork = "artwork"
let MPNowPlayingInfoPropertyPlaybackRate = "rate"
let MPNowPlayingInfoPropertyElapsedPlaybackTime = "elapsed"
let MPNowPlayingInfoPropertyIsLiveStream = "live"
let MPNowPlayingInfoPropertyMediaType = "mediaType"

enum MPNowPlayingInfoMediaType: UInt { case audio }

final class MPNowPlayingInfoCenter {
    static let shared = MPNowPlayingInfoCenter()
    static func `default`() -> MPNowPlayingInfoCenter { shared }
    var nowPlayingInfo: [String: Any]?
}

class MPRemoteCommandEvent {}
final class MPChangePlaybackPositionCommandEvent: MPRemoteCommandEvent {
    var positionTime: Double = 0
}
enum MPRemoteCommandHandlerStatus { case success, commandFailed }

final class MPRemoteCommand {
    @discardableResult
    func addTarget(handler: @escaping (MPRemoteCommandEvent) -> MPRemoteCommandHandlerStatus) -> Any { self }
}
final class MPChangePlaybackPositionCommand {
    @discardableResult
    func addTarget(handler: @escaping (MPChangePlaybackPositionCommandEvent) -> MPRemoteCommandHandlerStatus) -> Any { self }
}
final class MPRemoteCommandCenter {
    static let sharedInstance = MPRemoteCommandCenter()
    static func shared() -> MPRemoteCommandCenter { sharedInstance }
    let playCommand = MPRemoteCommand()
    let pauseCommand = MPRemoteCommand()
    let togglePlayPauseCommand = MPRemoteCommand()
    let nextTrackCommand = MPRemoteCommand()
    let previousTrackCommand = MPRemoteCommand()
    let stopCommand = MPRemoteCommand()
    let changePlaybackPositionCommand = MPChangePlaybackPositionCommand()
}

final class UIApplication {
    static let shared = UIApplication()
    func beginReceivingRemoteControlEvents() {}
}
