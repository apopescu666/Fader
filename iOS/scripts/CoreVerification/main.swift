import Foundation

struct VerificationFailure: Error, CustomStringConvertible {
    let message: String
    var description: String { message }
}

func check(_ condition: @autoclosure () -> Bool, _ message: String) throws {
    if !condition() { throw VerificationFailure(message: message) }
}

func expectThrows<T>(_ message: String, _ body: () throws -> T) throws {
    do { _ = try body(); throw VerificationFailure(message: message) } catch is VerificationFailure {
        throw VerificationFailure(message: message)
    } catch { }
}

func tempDirectory(_ name: String) throws -> URL {
    let url = FileManager.default.temporaryDirectory
        .appendingPathComponent("fader-core-\(name)-\(UUID().uuidString)", isDirectory: true)
    try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
    return url
}

func writeJSON(_ object: Any) -> Data {
    try! JSONSerialization.data(withJSONObject: object, options: [])
}

func stationJSON(_ overrides: [String: Any] = [:]) -> [String: Any] {
    var base: [String: Any] = [
        "stationuuid": "uuid-1",
        "name": "Jazz FM",
        "url": "http://jazz.example/stream",
        "url_resolved": "https://jazz.example/stream",
        "favicon": "http://jazz.example/logo.png",
        "homepage": "https://jazz.example/",
        "tags": "jazz, smooth, jazz",
        "country": "Romania",
        "countrycode": "ro",
        "language": "romanian, english",
        "codec": "AAC",
        "bitrate": "128",
        "hls": 0,
        "clickcount": "5",
        "votes": "9",
        "lastcheckok": 1,
    ]
    for (key, value) in overrides { base[key] = value }
    return base
}

func syncsafe(_ value: Int) -> [UInt8] {
    [UInt8((value >> 21) & 0x7f), UInt8((value >> 14) & 0x7f),
     UInt8((value >> 7) & 0x7f), UInt8(value & 0x7f)]
}

func id3Tag(frames: [(String, [UInt8])]) -> Data {
    var body: [UInt8] = []
    for (id, frameBody) in frames {
        body += Array(id.utf8)
        let size = frameBody.count
        body += [UInt8((size >> 24) & 0xff), UInt8((size >> 16) & 0xff),
                 UInt8((size >> 8) & 0xff), UInt8(size & 0xff)]
        body += [0, 0]
        body += frameBody
    }
    var header: [UInt8] = Array("ID3".utf8) + [3, 0, 0]
    header += syncsafe(body.count)
    return Data(header + body)
}

@main
struct CoreVerification {
    static func main() async {
        do {
            try await run()
            print("FaderCore verification: ALL CHECKS PASSED")
        } catch {
            print("FaderCore verification FAILED: \(error)")
            exit(1)
        }
    }

    static func run() async throws {
        try urlPolicy()
        try stationParsing()
        try icyAndMetadata()
        try id3()
        try artworkReaders()
        try reorderAndSearch()
        try playlistParsing()
        try stores()
        try await radioClient()
        try logoHelpers()
        try webdav()
    }

    static func urlPolicy() throws {
        try check(RadioURLPolicy.secure("https://example.com/stream.mp3") == "https://example.com/stream.mp3", "secure URL")
        try check(RadioURLPolicy.secure("http://example.com") == nil, "http rejected")
        try check(RadioURLPolicy.secure("https://user:pass@example.com/x") == nil, "credentials rejected")
        try check(RadioURLPolicy.secure("https://example.com/a b") == nil, "spaces rejected")
        try check(RadioURLPolicy.isDowngrade(original: "https://a/b", resolved: "http://a/b"), "downgrade")
        try check(RadioURLPolicy.host("https://Example.COM:8080/x") == "example.com", "host")
        try check(RadioStation.promotedSecureURL("http://example.com/live") == "https://example.com/live", "promotion")
        print("  ✓ URL policy")
    }

    static func stationParsing() throws {
        let data = writeJSON([
            stationJSON(),
            stationJSON(["stationuuid": "uuid-1", "name": "Duplicate"]),
            stationJSON(["stationuuid": "", "name": "No UUID"]),
            stationJSON(["stationuuid": "insecure", "url": "http://insecure.example/live", "url_resolved": "http://insecure.example/live"]),
        ])
        guard let stations = RadioStation.stations(from: data, requirePlayable: true) else {
            throw VerificationFailure(message: "station decode")
        }
        try check(stations.count == 2, "dedupe/playable count")
        try check(stations[0].subtitle == "Romania · jazz, smooth", "subtitle")
        try check(stations[0].qualityLabel == "AAC · 128 kbps", "quality")
        try check(stations[0].faviconURL == nil, "HTTP favicon rejected")
        try check(stations[1].id.hasPrefix("dir:"), "generated id")
        guard let all = RadioStation.stations(from: data, requirePlayable: false) else {
            throw VerificationFailure(message: "station decode all")
        }
        try check(all.count == 3 && all.last?.isPlayable == false, "non-playable alternate")

        let facetData = writeJSON([
            ["name": "Romania", "stationcount": "10", "iso_3166_1": "RO"],
            ["name": "Romania", "stationcount": 5, "iso_3166_1": "ro"],
            ["name": "Jazz", "stationcount": "7"],
        ])
        let facets = RadioStation.facets(from: facetData) ?? []
        try check(facets.count == 2, "facet count")
        try check(facets.first(where: { $0.name == "Romania" })?.count == 15, "facet merge")

        let manual = RadioStation.manual(name: " My Station ", url: "https://example.com/live",
                                         country: "", genre: "jazz, Jazz, lounge")
        try check(manual?.name == "My Station", "manual name")
        try check(manual?.tags == ["jazz", "lounge"], "manual tags")
        try check(manual?.countryName == "Custom station", "manual country")
        try check(RadioStation.manual(name: "x", url: "http://example.com") == nil, "manual HTTP rejected")
        print("  ✓ station/facet/manual parsing")
    }

    static func icyAndMetadata() throws {
        let parsed = IcyTitleParser.parse("Daft Punk - One More Time")
        try check(parsed?.artist == "Daft Punk" && parsed?.title == "One More Time", "ICY artist-title")
        let enDash = IcyTitleParser.parse("Artist – Title")
        try check(enDash?.artist == "Artist" && enDash?.title == "Title", "ICY en dash")
        try check(IcyTitleParser.parse("Only title")?.artist == nil, "ICY title only")
        try check(IcyTitleParser.parse("   ") == nil, "ICY empty")
        let fields = RadioMetadataInterpreter.interpret(items: [
            RadioMetadataItem(key: "TIT2", commonKey: "title", extraInfo: nil, value: "Title"),
            RadioMetadataItem(key: "TPE1", commonKey: "artist", extraInfo: nil, value: "Artist"),
            RadioMetadataItem(key: "TXXX", commonKey: nil, extraInfo: "StreamTitle", value: "A - T"),
        ])
        try check(fields.title == "Title" && fields.artist == "Artist" && fields.streamTitle == "A - T", "metadata interpreter")
        print("  ✓ ICY and metadata interpreter")
    }

    static func id3() throws {
        let titleBody: [UInt8] = [3] + Array("Song Title".utf8)
        let artistBody: [UInt8] = [3] + Array("The Artist".utf8)
        let txxxBody: [UInt8] = [3] + Array("StreamTitle".utf8) + [0] + Array("Artist - Title".utf8)
        let data = id3Tag(frames: [("TIT2", titleBody), ("TPE1", artistBody), ("TXXX", txxxBody)])
        let fields = ID3Parser.fields(from: data)
        try check(fields.title == "Song Title", "ID3 title")
        try check(fields.artist == "The Artist", "ID3 artist")
        try check(fields.streamTitle == "Artist - Title", "ID3 stream title")
        print("  ✓ ID3v2.3")
    }


    static func artworkReaders() throws {
        // 1x1 transparent PNG.
        let pngBase64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        let png = Data(base64Encoded: pngBase64)!
        var apic: [UInt8] = [0]
        apic += Array("image/png".utf8) + [0]
        apic += [3]
        apic += [0]
        apic += Array(png)
        var frame = Array("APIC".utf8)
        frame += [UInt8((apic.count >> 24) & 0xff), UInt8((apic.count >> 16) & 0xff),
                  UInt8((apic.count >> 8) & 0xff), UInt8(apic.count & 0xff), 0, 0]
        frame += apic
        var tag: [UInt8] = Array("ID3".utf8) + [3, 0, 0]
        tag += syncsafe(frame.count)
        tag += frame
        let dir = try tempDirectory("artwork")
        defer { try? FileManager.default.removeItem(at: dir) }
        let url = dir.appendingPathComponent("cover.mp3")
        try Data(tag).write(to: url)
        let extracted = ID3ArtworkReader.extractArtwork(from: url)
        try check(extracted?.prefix(8) == png.prefix(8), "ID3 APIC artwork")
        print("  ✓ ID3 APIC artwork")
    }

    static func reorderAndSearch() throws {
        try check(FaderReorderEngine.reorder(["a", "b", "c"], moving: "a", toInsertionSlot: 3) == ["b", "c", "a"], "reorder down")
        try check(FaderReorderEngine.reorder(["a", "b", "c"], moving: "c", toInsertionSlot: 0) == ["c", "a", "b"], "reorder up")
        try check(FaderReorderEngine.reorder(["a", "b"], moving: "a", toInsertionSlot: 99) == nil, "reorder invalid slot")
        try check(FaderReorderEngine.reorder(["a", "a"], moving: "a", toInsertionSlot: 1) == nil, "reorder duplicate")
        let track = Track(path: "/music/Știință.mp3", title: "Știință", artist: "Artist", album: "Album")
        try check(FaderSearch.matches(track, query: "stiinta"), "diacritic search")
        try check(FaderSearch.matches(track, query: "ALB"), "case search")
        try check(!FaderSearch.matches(track, query: "xyz"), "negative search")
        print("  ✓ reorder and search")
    }

    static func playlistParsing() throws {
        let dir = try tempDirectory("playlist")
        defer { try? FileManager.default.removeItem(at: dir) }
        try Data().write(to: dir.appendingPathComponent("a.mp3"))
        try Data().write(to: dir.appendingPathComponent("b.mp3"))
        let m3u = dir.appendingPathComponent("list.m3u")
        try "#EXTM3U\na.mp3\nb.mp3\na.mp3\n".write(to: m3u, atomically: true, encoding: .utf8)
        let urls = PlaylistFileParser.parse(url: m3u)
        try check(urls.count == 2, "M3U dedupe")
        try check(urls[0].lastPathComponent == "a.mp3", "M3U relative")
        print("  ✓ playlist file parser")
    }

    static func stores() throws {
        let root = try tempDirectory("stores")
        defer { try? FileManager.default.removeItem(at: root) }
        let radioPaths = RadioStorePaths(
            favorites: root.appendingPathComponent("Radio/Favorites.json"),
            custom: root.appendingPathComponent("Radio/Custom.json"),
            recent: root.appendingPathComponent("Radio/Recent.json"),
            session: root.appendingPathComponent("Radio/Session.json")
        )
        var radio = RadioStore(paths: radioPaths)
        let result = radio.addCustom(name: "Test", url: "https://example.com/live", country: "RO", genre: "jazz")
        guard case .success(let station) = result else { throw VerificationFailure(message: "custom add") }
        try check(radio.addCustom(name: "Dup", url: "https://example.com/live").isFailure, "duplicate custom")
        radio.toggleFavorite(station)
        try check(radio.isFavorite(station.id), "favorite")
        radio.recordRecent(station)
        radio.saveSession(RadioActiveList(title: "Test", origin: .custom, stations: [station], index: 0))
        let reopened = RadioStore(paths: radioPaths)
        try check(reopened.favorites.count == 1, "favorite persisted")
        try check(reopened.recent.count == 1, "recent persisted")
        try check(reopened.session?.station?.name == "Test", "radio session persisted")

        let playlistURL = root.appendingPathComponent("Playlists.json")
        let previous = root.appendingPathComponent("Playlists.previous.json")
        var playlists = PlaylistStore(fileURL: playlistURL, previousURL: previous)
        guard let created = playlists.create(name: "The Hits") else { throw VerificationFailure(message: "playlist create") }
        playlists.addPaths(created.id, paths: ["/a.mp3", "/b.mp3", "/a.mp3"])
        try check(playlists.find(created.id)?.trackPaths == ["/a.mp3", "/b.mp3"], "playlist dedupe")
        try playlists.flush()
        playlists.addPaths(created.id, paths: ["/c.mp3"])
        try playlists.flush()
        try check(FileManager.default.fileExists(atPath: previous.path), "playlist backup exists")
        try check(playlists.reorder(created.id, source: "/c.mp3", destination: "/a.mp3", after: false), "playlist reorder")
        try check(playlists.find(created.id)?.trackPaths == ["/c.mp3", "/a.mp3", "/b.mp3"], "playlist reorder result")
        _ = playlists.removeMissing(created.id, missing: ["/b.mp3"])
        try check(playlists.find(created.id)?.trackPaths == ["/c.mp3", "/a.mp3"], "playlist missing removal")

        let sessions = SessionStore(fileURL: root.appendingPathComponent("Session.json"))
        let snapshot = PlaybackSnapshot(
            queue: [Track(path: "/a.mp3", title: "A", artist: "X")],
            folderTracks: [Track(path: "/a.mp3", title: "A", artist: "X")],
            isFolderPlayback: true, currentIndex: 0, shuffle: true, repeatMode: .all
        )
        sessions.save(snapshot)
        let loaded = sessions.load()
        try check(loaded?.queue.first?.title == "A", "session title")
        try check(loaded?.shuffle == true && loaded?.repeatMode == .all, "session flags")
        try check(loaded?.queue.first?.id != nil, "session id")
        print("  ✓ radio/playlist/session stores")
    }

    static func radioClient() async throws {
        actor Counter {
            var hostCalls: [String] = []
            var calls = 0
            func add(_ value: String) { hostCalls.append(value); calls += 1 }
        }
        let counter = Counter()
        let json = writeJSON([stationJSON()])
        let loader: RadioDataLoader = { request in
            await counter.add(request.url?.host ?? "")
            if request.url?.host == "all.api.radio-browser.info" {
                throw NSError(domain: NSURLErrorDomain, code: NSURLErrorCannotConnectToHost)
            }
            return (json, HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: nil,
                                         headerFields: ["Content-Type": "application/json"])!)
        }
        let client = RadioBrowserClient(hosts: ["https://all.api.radio-browser.info", "https://de1.api.radio-browser.info"],
                                        loader: loader)
        let stations = try await client.search(RadioQuery(text: "test"))
        try check(stations.count == 1, "client search")
        let calls = await counter.calls
        _ = try await client.search(RadioQuery(text: "test"))
        let cachedCalls = await counter.calls
        try check(cachedCalls == calls, "client cache")
        print("  ✓ radio client failover/cache")
    }

    static func webdav() throws {
        let xml = """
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
            <D:resourcetype/>
            <D:getcontentlength>12345</D:getcontentlength>
          </D:prop></D:propstat></D:response>
          <D:response><D:href>/music/cover.jpg</D:href><D:propstat><D:prop>
            <D:displayname>cover.jpg</D:displayname><D:resourcetype/>
          </D:prop></D:propstat></D:response>
        </D:multistatus>
        """
        let base = URL(string: "https://nas.example/music/")!
        let entries = try WebDAVClient.parse(data: Data(xml.utf8), base: base)
        try check(entries.count == 4, "webdav count")
        let album = entries.first { $0.name == "Albums" }
        try check(album?.isDirectory == true, "webdav folder")
        try check(album?.url.absoluteString.hasSuffix("/Albums/") == true, "webdav folder URL")
        let song = entries.first { $0.name == "Artist - Song.mp3" }
        try check(song?.isAudio == true, "webdav audio")
        try check(song?.size == 12345, "webdav size")
        try check(WebDAVSupport.audioExtensions.contains("mp3"), "webdav codecs")
        try check(WebDAVSupport.normalizedBaseURL("https://nas.example/music")?.absoluteString == "https://nas.example/music/", "webdav base URL")
        try check(WebDAVSupport.normalizedBaseURL("http://nas.example/music") == nil, "webdav HTTPS only")
        let remote = Track(remoteURL: "https://nas.example/music/song.mp3", title: "Song", artist: "Artist")
        try check(remote.isRemote && remote.remoteURL != nil, "remote track")
        let encoded = try JSONEncoder().encode(remote)
        let decoded = try JSONDecoder().decode(Track.self, from: encoded)
        try check(decoded.remoteURL == remote.remoteURL, "remote Codable")
        print("  ✓ WebDAV parsing/remote track")
    }

    static func logoHelpers() throws {
        let html = """
        <link rel="icon" href="/favicon.ico">
        <link rel="apple-touch-icon" href="/apple.png?v=2">
        <link rel="icon" href="//cdn.example/icon.png">
        <meta property="og:image" content="https://cdn.example/social.jpg">
        <meta name="twitter:image" content="http://insecure.example/x.jpg">
        """
        let candidates = RadioLogoHTML.iconCandidates(html: html, baseURL: URL(string: "https://example.com/page")!)
        try check(candidates == ["https://example.com/apple.png", "https://cdn.example/icon.png", "https://cdn.example/social.jpg"], "icon candidates")
        let a = RadioStation(id: "1", name: "Radio Test (HD)", url: "https://x.example/live", countryCode: "RO")
        let b = RadioStation(id: "2", name: "radio test", url: "https://y.example/live", countryCode: "ro")
        try check(RadioIdentifiers.sameStation(a, b), "same station")
        try check(RadioIdentifiers.lautFMSlug(RadioStation(id: "x", name: "x", url: "https://mango.stream.laut.fm/mango")) == "mango", "laut slug")
        print("  ✓ logo helpers")
    }
}

extension Result {
    var isFailure: Bool {
        if case .failure = self { return true }
        return false
    }
}
