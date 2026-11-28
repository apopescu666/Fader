import XCTest
import Foundation
@testable import FaderCore

final class RadioCoreTests: XCTestCase {
    func testURLPolicy() {
        XCTAssertEqual(RadioURLPolicy.secure("https://example.com/stream.mp3"), "https://example.com/stream.mp3")
        XCTAssertNil(RadioURLPolicy.secure("http://example.com"))
        XCTAssertNil(RadioURLPolicy.secure("https://user:pass@example.com/x"))
        XCTAssertNil(RadioURLPolicy.secure("https://example.com/a b"))
        XCTAssertTrue(RadioURLPolicy.isDowngrade(original: "https://a/b", resolved: "http://a/b"))
    }

    func testStationAndFacetParsing() throws {
        let object: [String: Any] = [
            "stationuuid": "uuid-1", "name": "Jazz FM",
            "url": "https://jazz.example/stream", "url_resolved": "https://jazz.example/stream",
            "tags": "jazz, smooth", "country": "Romania", "countrycode": "ro",
            "codec": "AAC", "bitrate": "128",
        ]
        let data = try JSONSerialization.data(withJSONObject: [object])
        let stations = try XCTUnwrap(RadioStation.stations(from: data))
        XCTAssertEqual(stations.count, 1)
        XCTAssertEqual(stations[0].subtitle, "Romania · jazz, smooth")
        XCTAssertEqual(stations[0].qualityLabel, "AAC · 128 kbps")
        let facetData = try JSONSerialization.data(withJSONObject: [
            ["name": "Romania", "stationcount": "10", "iso_3166_1": "RO"],
            ["name": "Romania", "stationcount": 5, "iso_3166_1": "ro"],
        ])
        XCTAssertEqual(RadioStation.facets(from: facetData)?.first?.count, 15)
    }

    func testIcyTitleParser() {
        XCTAssertEqual(IcyTitleParser.parse("A - B")?.artist, "A")
        XCTAssertEqual(IcyTitleParser.parse("A – B")?.title, "B")
        XCTAssertNil(IcyTitleParser.parse("null"))
    }

    func testID3() {
        let body: [UInt8] = [3] + Array("Song".utf8)
        var frame = Array("TIT2".utf8)
        frame += [0, 0, 0, UInt8(body.count), 0, 0]
        frame += body
        var tag: [UInt8] = Array("ID3".utf8) + [3, 0, 0]
        let size = frame.count
        tag += [UInt8((size >> 21) & 0x7f), UInt8((size >> 14) & 0x7f),
                UInt8((size >> 7) & 0x7f), UInt8(size & 0x7f)]
        tag += frame
        XCTAssertEqual(ID3Parser.fields(from: Data(tag)).title, "Song")
    }

    func testReorderAndSearch() {
        XCTAssertEqual(FaderReorderEngine.reorder(["a", "b", "c"], moving: "a", toInsertionSlot: 3), ["b", "c", "a"])
        let track = Track(path: "/x/Știință.mp3", title: "Știință", artist: "Artist")
        XCTAssertTrue(FaderSearch.matches(track, query: "stiinta"))
    }
}
