import XCTest
import Foundation
@testable import FaderCore

final class StoreTests: XCTestCase {
    func testPlaylistAndSession() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }
        var store = PlaylistStore(fileURL: root.appendingPathComponent("Playlists.json"),
                                  previousURL: root.appendingPathComponent("Playlists.previous.json"))
        let playlist = try XCTUnwrap(store.create(name: "Hits"))
        store.addPaths(playlist.id, paths: ["/a.mp3", "/b.mp3", "/a.mp3"])
        XCTAssertEqual(store.find(playlist.id)?.trackPaths, ["/a.mp3", "/b.mp3"])
        try store.flush()
        store.addPaths(playlist.id, paths: ["/c.mp3"])
        try store.flush()
        XCTAssertTrue(FileManager.default.fileExists(atPath: store.previousURL.path))
        XCTAssertTrue(store.reorder(playlist.id, source: "/c.mp3", destination: "/a.mp3", after: false))
        XCTAssertEqual(store.find(playlist.id)?.trackPaths, ["/c.mp3", "/a.mp3", "/b.mp3"])
        let session = SessionStore(fileURL: root.appendingPathComponent("Session.json"))
        session.save(PlaybackSnapshot(queue: [Track(path: "/a.mp3", title: "A", artist: "X")],
                                      folderTracks: [], isFolderPlayback: false,
                                      currentIndex: 0, shuffle: true, repeatMode: .all))
        XCTAssertEqual(session.load()?.repeatMode, .all)
    }


    func testRadioClientFailoverAndCache() async throws {
        final class Counter: @unchecked Sendable {
            var hosts: [String] = []
            let lock = NSLock()
            func add(_ host: String) { lock.lock(); hosts.append(host); lock.unlock() }
        }
        let counter = Counter()
        let json = try JSONSerialization.data(withJSONObject: [[
            "stationuuid": "1", "name": "Jazz", "url": "https://jazz.example/live",
            "url_resolved": "https://jazz.example/live"
        ]])
        let client = RadioBrowserClient(
            hosts: ["https://all.api.radio-browser.info", "https://de1.api.radio-browser.info"],
            loader: { request in
                counter.add(request.url?.host ?? "")
                if request.url?.host == "all.api.radio-browser.info" {
                    throw NSError(domain: NSURLErrorDomain, code: NSURLErrorCannotConnectToHost)
                }
                return (json, HTTPURLResponse(url: request.url!, statusCode: 200,
                                              httpVersion: nil, headerFields: nil)!)
            }
        )
        let first = try await client.search(RadioQuery(text: "jazz"))
        XCTAssertEqual(first.count, 1)
        let calls = counter.hosts.count
        _ = try await client.search(RadioQuery(text: "jazz"))
        XCTAssertEqual(counter.hosts.count, calls)
    }

    func testRadioStore() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }
        let paths = RadioStorePaths(
            favorites: root.appendingPathComponent("f.json"),
            custom: root.appendingPathComponent("c.json"),
            recent: root.appendingPathComponent("r.json"),
            session: root.appendingPathComponent("s.json")
        )
        var store = RadioStore(paths: paths)
        guard case .success(let station) = store.addCustom(name: "Test", url: "https://example.com/live") else {
            return XCTFail("custom station")
        }
        store.toggleFavorite(station)
        store.recordRecent(station)
        store.saveSession(RadioActiveList(title: "Test", origin: .custom, stations: [station], index: 0))
        let reopened = RadioStore(paths: paths)
        XCTAssertEqual(reopened.favorites.count, 1)
        XCTAssertEqual(reopened.recent.count, 1)
        XCTAssertEqual(reopened.session?.station?.id, station.id)
    }
}
