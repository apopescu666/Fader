import XCTest
@testable import Fader
import FaderCore

final class AppTests: XCTestCase {
    func testBuildIdentity() {
        XCTAssertEqual(FaderStorage.appVersion, "2.0.78")
        XCTAssertEqual(FaderStorage.build, 78)
    }

    func testAppearanceModes() {
        XCTAssertEqual(FaderAppearance.allCases.count, 3)
        XCTAssertEqual(FaderAppearance.dark.title, "Dark")
    }

    func testPlaylistResolutionShape() {
        let track = Track(path: "/tmp/song.mp3", title: "Song", artist: "Artist")
        let resolution = PlaylistResolution(tracks: [track], missing: [], missingPaths: [])
        XCTAssertEqual(resolution.tracks.count, 1)
    }

    func testStoragePathsAreSeparate() {
        XCTAssertNotEqual(FaderStorage.artworkDirectory, FaderStorage.radioArtworkDirectory)
        XCTAssertTrue(FaderStorage.radioArtworkDirectory.path.contains("Radio"))
    }
}
