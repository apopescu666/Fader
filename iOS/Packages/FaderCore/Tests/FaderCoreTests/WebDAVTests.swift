import XCTest
import Foundation
@testable import FaderCore

final class WebDAVTests: XCTestCase {
    private let xml = """
    <?xml version="1.0" encoding="utf-8"?>
    <D:multistatus xmlns:D="DAV:">
      <D:response><D:href>/music/</D:href><D:propstat><D:prop>
        <D:displayname>Music</D:displayname>
        <D:resourcetype><D:collection/></D:resourcetype>
      </D:prop></D:propstat></D:response>
      <D:response><D:href>/music/Albums/</D:href><D:propstat><D:prop>
        <D:displayname>Albums</D:displayname>
        <D:resourcetype><D:collection/></D:resourcetype>
      </D:prop></D:propstat></D:response>
      <D:response><D:href>/music/Albums/Artist%20-%20Song.mp3</D:href><D:propstat><D:prop>
        <D:displayname>Artist - Song.mp3</D:displayname>
        <D:resourcetype/><D:getcontentlength>12345</D:getcontentlength>
      </D:prop></D:propstat></D:response>
    </D:multistatus>
    """

    func testParsing() throws {
        let entries = try WebDAVClient.parse(
            data: Data(xml.utf8),
            base: URL(string: "https://nas.example/music/")!
        )
        XCTAssertEqual(entries.count, 3)
        XCTAssertEqual(entries.first(where: { $0.name == "Albums" })?.isDirectory, true)
        let song = try XCTUnwrap(entries.first(where: { $0.isAudio }))
        XCTAssertEqual(song.name, "Artist - Song.mp3")
        XCTAssertEqual(song.size, 12345)
        XCTAssertTrue(song.url.absoluteString.contains("Artist%20-%20Song.mp3"))
    }

    func testSystemFoldersAreHidden() {
        for name in ["#recycle", "@eaDir", ".hidden", "Recycler"] {
            XCTAssertTrue(WebDAVSupport.isSystemFolderName(name), name)
        }
        for name in ["Music", "Albums", "Podcasts"] {
            XCTAssertFalse(WebDAVSupport.isSystemFolderName(name), name)
        }
    }

    func testURLAndRemoteTrack() throws {
        XCTAssertEqual(WebDAVSupport.normalizedBaseURL("https://nas.example/music")?.absoluteString,
                       "https://nas.example/music/")
        XCTAssertNil(WebDAVSupport.normalizedBaseURL("http://nas.example/music"))
        let track = Track(remoteURL: "https://nas.example/music/a.mp3", title: "A", artist: "B")
        XCTAssertTrue(track.isRemote)
        let data = try JSONEncoder().encode(track)
        XCTAssertEqual(try JSONDecoder().decode(Track.self, from: data).remoteURL,
                       "https://nas.example/music/a.mp3")
    }
}
