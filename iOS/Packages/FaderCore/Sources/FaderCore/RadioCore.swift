import Foundation
import CryptoKit

public enum RadioURLPolicy {
    public static let maxLength = 2048

    public static func secure(_ raw: String?) -> String? {
        guard let raw else { return nil }
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, trimmed.count <= maxLength,
              !trimmed.contains(where: { $0.isWhitespace }),
              let components = URLComponents(string: trimmed),
              components.scheme?.lowercased() == "https",
              let host = components.host, !host.isEmpty,
              components.user == nil, components.password == nil else {
            return nil
        }
        if let port = components.port, port < 1 || port > 65535 { return nil }
        return trimmed
    }

    public static func isSecure(_ raw: String?) -> Bool { secure(raw) != nil }

    public static func isDowngrade(original: String, resolved: String) -> Bool {
        guard let from = URLComponents(string: original),
              let to = URLComponents(string: resolved) else { return false }
        return from.scheme?.lowercased() == "https" && to.scheme?.lowercased() == "http"
    }

    public static func host(_ raw: String?) -> String? {
        guard let raw, let host = URLComponents(string: raw)?.host?.lowercased(),
              !host.isEmpty else { return nil }
        return host
    }
}

public enum RadioOrigin: String, Codable, Sendable {
    case favorites, recent, custom, popular, country, genre, search, other

    public var title: String {
        switch self {
        case .favorites: return "Favorites"
        case .recent: return "Recently Played"
        case .custom: return "My Stations"
        case .popular: return "Popular Stations"
        case .country, .genre, .search: return "Stations"
        case .other: return "Radio"
        }
    }
}

public struct RadioFacet: Identifiable, Hashable, Sendable {
    public let name: String
    public let count: Int
    public let code: String

    public var id: String { code.isEmpty ? name.lowercased() : code + "|" + name.lowercased() }

    public init(name: String, count: Int, code: String) {
        self.name = name
        self.count = count
        self.code = code
    }
}

public enum RadioSort: String, CaseIterable, Identifiable, Sendable {
    case popularity, name, bitrate

    public var id: String { rawValue }
    public var title: String {
        switch self {
        case .popularity: return "Popularity"
        case .name: return "Name"
        case .bitrate: return "Bitrate"
        }
    }
    public var order: String {
        switch self {
        case .popularity: return "clickcount"
        case .name: return "name"
        case .bitrate: return "bitrate"
        }
    }
    public var reverse: Bool { self != .name }

    public func sorted(_ stations: [RadioStation]) -> [RadioStation] {
        switch self {
        case .popularity: return stations
        case .name:
            return stations.sorted {
                $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending
            }
        case .bitrate:
            return stations.sorted { $0.bitrateKbps > $1.bitrateKbps }
        }
    }
}

public struct RadioQuery: Sendable {
    public var text: String
    public var countryCode: String
    public var tag: String
    public var language: String
    public var page: Int
    public var pageSize: Int
    public var sort: RadioSort

    public init(text: String = "", countryCode: String = "", tag: String = "",
                language: String = "", page: Int = 0, pageSize: Int = 50,
                sort: RadioSort = .popularity) {
        self.text = text
        self.countryCode = countryCode
        self.tag = tag
        self.language = language
        self.page = page
        self.pageSize = pageSize
        self.sort = sort
    }

    public var safePage: Int { max(0, page) }
    public var safePageSize: Int { min(200, max(1, pageSize)) }
}

public enum RadioFailure: String, Error, Equatable, Sendable {
    case offline, timeout, server, client, parse, insecure, unavailable, canceled, unsupported, tooLarge

    public var message: String {
        switch self {
        case .offline: return "No internet connection."
        case .timeout: return "The station or directory timed out."
        case .server: return "The radio server is not responding right now."
        case .client: return "The station rejected the request."
        case .parse: return "The stream could not be decoded."
        case .insecure: return "Only secure HTTPS streams are supported."
        case .unavailable: return "The radio directory is unreachable."
        case .canceled: return "Stopped."
        case .unsupported: return "This station's audio format is not supported."
        case .tooLarge: return "The image is too large."
        }
    }

    public var playbackMessage: String {
        switch self {
        case .offline: return "No internet connection."
        case .timeout: return "The station timed out."
        case .server: return "The station server is unavailable."
        case .client: return "The station refused the stream request."
        case .parse: return "The stream could not be read."
        case .insecure: return "Insecure stream blocked."
        case .unavailable: return "Station unavailable."
        case .canceled: return "Stopped."
        case .unsupported: return "This station's audio format is not supported."
        case .tooLarge: return "Image too large."
        }
    }
}

public struct RadioError: Error, Equatable, Sendable {
    public let failure: RadioFailure
    public var detail: String?
    public var message: String {
        guard let detail, !detail.isEmpty else { return failure.message }
        return failure.message + " (" + detail + ")"
    }
    public init(failure: RadioFailure, detail: String? = nil) {
        self.failure = failure
        self.detail = detail
    }
}

public struct RadioStation: Identifiable, Codable, Hashable, Sendable {
    public var id: String
    public var name: String
    public var url: String
    public var faviconURL: String?
    public var homepage: String?
    public var tags: [String]
    public var countryCode: String
    public var countryName: String
    public var languages: [String]
    public var codec: String
    public var bitrateKbps: Int
    public var hls: Bool
    public var lastCheckOk: Bool
    public var clickCount: Int
    public var votes: Int
    public var manual: Bool
    public var description: String

    public var isPlayable: Bool {
        RadioURLPolicy.isSecure(url) && !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
    public var isHLSStream: Bool { hls || url.lowercased().hasSuffix(".m3u8") }
    public var genreLabel: String { tags.prefix(2).joined(separator: ", ") }
    public var qualityLabel: String {
        var parts: [String] = []
        if !codec.isEmpty { parts.append(codec) }
        if bitrateKbps > 0 { parts.append("\(bitrateKbps) kbps") }
        if hls { parts.append("HLS") }
        return parts.joined(separator: " · ")
    }
    public var subtitle: String {
        [countryName, genreLabel]
            .filter { !$0.trimmingCharacters(in: .whitespaces).isEmpty }
            .joined(separator: " · ")
    }
    public var hostLabel: String { RadioURLPolicy.host(url) ?? "Radio" }

    public init(id: String, name: String, url: String, faviconURL: String? = nil,
                homepage: String? = nil, tags: [String] = [], countryCode: String = "",
                countryName: String = "", languages: [String] = [], codec: String = "",
                bitrateKbps: Int = 0, hls: Bool = false, lastCheckOk: Bool = true,
                clickCount: Int = 0, votes: Int = 0, manual: Bool = false,
                description: String = "") {
        self.id = id
        self.name = name
        self.url = url
        self.faviconURL = faviconURL
        self.homepage = homepage
        self.tags = tags
        self.countryCode = countryCode
        self.countryName = countryName
        self.languages = languages
        self.codec = codec
        self.bitrateKbps = bitrateKbps
        self.hls = hls
        self.lastCheckOk = lastCheckOk
        self.clickCount = clickCount
        self.votes = votes
        self.manual = manual
        self.description = description
    }

    public static func fromAPI(_ json: [String: Any]) -> RadioStation? {
        let candidates = [text(json, "url_resolved"), text(json, "url")].filter { !$0.isEmpty }
        guard let url = candidates.first(where: { RadioURLPolicy.isSecure($0) }) ?? candidates.first else {
            return nil
        }
        let name = text(json, "name")
        let resolvedName = name.isEmpty ? (RadioURLPolicy.host(url) ?? "") : name
        guard !resolvedName.isEmpty else { return nil }
        let uuid = text(json, "stationuuid")
        return RadioStation(
            id: uuid.isEmpty ? "dir:" + faderShortHash(url) : uuid,
            name: resolvedName,
            url: url,
            faviconURL: RadioURLPolicy.secure(text(json, "favicon")),
            homepage: RadioURLPolicy.secure(text(json, "homepage")),
            tags: splitList(text(json, "tags"), limit: 12),
            countryCode: text(json, "countrycode").uppercased(),
            countryName: text(json, "country"),
            languages: splitList(text(json, "language"), limit: 12),
            codec: text(json, "codec"),
            bitrateKbps: int(json, "bitrate"),
            hls: int(json, "hls") == 1,
            lastCheckOk: int(json, "lastcheckok", fallback: 1) == 1,
            clickCount: int(json, "clickcount"),
            votes: int(json, "votes"),
            manual: false,
            description: ""
        )
    }

    public static func manual(name: String, url: String, faviconURL: String? = nil,
                              country: String = "", genre: String = "",
                              description: String = "") -> RadioStation? {
        guard let secure = RadioURLPolicy.secure(url) else { return nil }
        let label = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !label.isEmpty else { return nil }
        var tags: [String] = []
        var seen = Set<String>()
        for raw in genre.split(separator: ",") {
            let tag = raw.trimmingCharacters(in: .whitespaces)
            guard !tag.isEmpty, seen.insert(tag.lowercased()).inserted else { continue }
            tags.append(tag)
            if tags.count == 12 { break }
        }
        return RadioStation(
            id: "manual:" + faderShortHash(secure),
            name: label,
            url: secure,
            faviconURL: RadioURLPolicy.secure(faviconURL),
            homepage: nil,
            tags: tags,
            countryCode: "",
            countryName: country.isEmpty ? "Custom station" : country,
            languages: [],
            codec: "",
            bitrateKbps: 0,
            hls: secure.lowercased().hasSuffix(".m3u8"),
            lastCheckOk: true,
            manual: true,
            description: description
        )
    }

    public static func stations(from data: Data, requirePlayable: Bool = true) -> [RadioStation]? {
        guard let raw = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
            return nil
        }
        var seen = Set<String>()
        var result: [RadioStation] = []
        for object in raw {
            guard let station = fromAPI(object) else { continue }
            if requirePlayable && !station.isPlayable { continue }
            guard seen.insert(station.id).inserted else { continue }
            result.append(station)
        }
        return result
    }

    public static func facets(from data: Data) -> [RadioFacet]? {
        guard let raw = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
            return nil
        }
        var merged: [String: RadioFacet] = [:]
        for object in raw {
            let name = text(object, "name")
            guard !name.isEmpty else { continue }
            let count = Int(text(object, "stationcount")) ?? 0
            let code = (text(object, "iso_3166_1").isEmpty ? text(object, "iso_639") : text(object, "iso_3166_1")).uppercased()
            let id = code.isEmpty ? name.lowercased() : code + "|" + name.lowercased()
            if let existing = merged[id] {
                merged[id] = RadioFacet(name: existing.name, count: existing.count + count, code: existing.code)
            } else {
                merged[id] = RadioFacet(name: name, count: count, code: code)
            }
        }
        return merged.values.sorted {
            $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending
        }
    }

    public static func promotedSecureURL(_ raw: String) -> String? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.lowercased().hasPrefix("http://") else { return nil }
        return RadioURLPolicy.secure("https://" + trimmed.dropFirst("http://".count))
    }
}

public struct RadioActiveList: Codable, Sendable, Equatable {
    public var title: String
    public var origin: RadioOrigin
    public var stations: [RadioStation]
    public var index: Int

    public init(title: String, origin: RadioOrigin, stations: [RadioStation], index: Int) {
        self.title = title
        self.origin = origin
        self.stations = stations
        self.index = index
    }

    public var station: RadioStation? {
        guard stations.indices.contains(index) else { return stations.first }
        return stations[index]
    }
    public var canGoNext: Bool { index + 1 < stations.count }
    public var canGoPrevious: Bool { index > 0 }
}

public enum IcyTitleParser {
    public struct Parsed: Equatable, Sendable {
        public let artist: String?
        public let title: String
        public let raw: String
    }

    private static let maxLength = 200
    private static let separators = [" - ", " – ", " — "]

    public static func parse(_ raw: String?) -> Parsed? {
        guard var text = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !text.isEmpty else {
            return nil
        }
        text = text.unicodeScalars
            .map { CharacterSet.controlCharacters.contains($0) ? " " : String($0) }
            .joined()
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty, text.caseInsensitiveCompare("null") != .orderedSame else { return nil }
        if text.count > maxLength { text = String(text.prefix(maxLength)) }
        for separator in separators {
            if let range = text.range(of: separator) {
                let artist = String(text[..<range.lowerBound]).trimmingCharacters(in: .whitespaces)
                let title = String(text[range.upperBound...]).trimmingCharacters(in: .whitespaces)
                if !artist.isEmpty && !title.isEmpty {
                    return Parsed(artist: artist, title: title, raw: text)
                }
            }
        }
        return Parsed(artist: nil, title: text, raw: text)
    }
}

public struct RadioMetadataItem: Sendable {
    public let key: String
    public let commonKey: String?
    public let extraInfo: String?
    public let value: String

    public init(key: String, commonKey: String?, extraInfo: String?, value: String) {
        self.key = key
        self.commonKey = commonKey
        self.extraInfo = extraInfo
        self.value = value
    }
}

public struct RadioMetadataFields: Sendable {
    public var artist: String?
    public var title: String?
    public var streamTitle: String?

    public var isEmpty: Bool { artist == nil && title == nil && streamTitle == nil }
}

public enum RadioMetadataInterpreter {
    public static func interpret(items: [RadioMetadataItem]) -> RadioMetadataFields {
        var fields = RadioMetadataFields()
        for item in items {
            let value = item.value.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !value.isEmpty else { continue }
            let key = (item.commonKey ?? item.key).lowercased()
            let rawKey = item.key.lowercased()
            let info = (item.extraInfo ?? "").lowercased()
            if info.contains("streamtitle") || key.contains("streamtitle") || key.contains("icy") {
                fields.streamTitle = value
            } else if rawKey == "tit2" || key == "title" || key.contains("title") {
                fields.title = value
            } else if rawKey == "tpe1" || key == "artist" || key.contains("artist") {
                fields.artist = value
            }
        }
        return fields
    }
}

public struct RadioLogoHTML {
    public static func iconCandidates(html: String, baseURL: URL) -> [String] {
        var apple: [String] = []
        var icons: [String] = []
        var social: [String] = []
        let pattern = #"<link\b[^>]*>|<meta\b[^>]*>"#
        guard let regex = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive]) else {
            return []
        }
        let range = NSRange(html.startIndex..<html.endIndex, in: html)
        for match in regex.matches(in: html, range: range) {
            guard let tagRange = Range(match.range, in: html) else { continue }
            let tag = String(html[tagRange])
            let attributes = attributes(tag)
            if tag.lowercased().hasPrefix("<link") {
                let rel = (attributes["rel"] ?? "").lowercased()
                guard let href = attributes["href"], let absolute = absolute(href, baseURL) else { continue }
                if rel.contains("apple-touch-icon") { apple.append(absolute) }
                else if rel.split(whereSeparator: { $0 == " " || $0 == "\t" }).contains(where: { $0 == "icon" || $0 == "shortcut" }) {
                    icons.append(absolute)
                }
            } else {
                let property = (attributes["property"] ?? attributes["name"] ?? "").lowercased()
                guard property == "og:image" || property == "twitter:image",
                      let content = attributes["content"],
                      let absolute = absolute(content, baseURL) else { continue }
                social.append(absolute)
            }
        }
        var seen = Set<String>()
        var out: [String] = []
        for candidate in apple + icons + social {
            let cleaned = String(candidate.split(separator: "?").first ?? "")
            guard !cleaned.isEmpty, seen.insert(cleaned).inserted,
                  !cleaned.lowercased().hasSuffix(".ico"),
                  !cleaned.lowercased().hasSuffix(".svg") else { continue }
            out.append(cleaned)
            if out.count == 12 { break }
        }
        return out
    }

    private static func attributes(_ tag: String) -> [String: String] {
        guard let regex = try? NSRegularExpression(
            pattern: #"([a-zA-Z_:][-a-zA-Z0-9_:.]*)\s*=\s*(?:"([^"]*)"|'([^']*)')"#
        ) else { return [:] }
        var out: [String: String] = [:]
        let range = NSRange(tag.startIndex..<tag.endIndex, in: tag)
        for match in regex.matches(in: tag, range: range) {
            guard let keyRange = Range(match.range(at: 1), in: tag),
                  let valueRange = Range(match.range(at: 2), in: tag)
                    ?? Range(match.range(at: 3), in: tag) else { continue }
            out[String(tag[keyRange]).lowercased()] = String(tag[valueRange])
        }
        return out
    }

    private static func absolute(_ raw: String, _ base: URL) -> String? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let resolved = URL(string: trimmed, relativeTo: base),
              resolved.scheme?.lowercased() == "https" else { return nil }
        return resolved.absoluteString
    }
}

public enum RadioIdentifiers {
    public static func shortHash(_ value: String) -> String { faderShortHash(value) }
    public static func sameStation(_ a: RadioStation, _ b: RadioStation) -> Bool {
        if !a.countryCode.isEmpty, !b.countryCode.isEmpty,
           a.countryCode.lowercased() != b.countryCode.lowercased() { return false }
        return normalizedName(a.name) == normalizedName(b.name)
    }
    public static func normalizedName(_ name: String) -> String {
        var text = name.lowercased()
        if let open = text.firstIndex(of: "(") { text = String(text[..<open]) }
        return text.filter { $0.isLetter || $0.isNumber }
    }
    public static func homepage(_ station: RadioStation) -> URL? {
        if let homepage = RadioURLPolicy.secure(station.homepage) {
            return URL(string: homepage)
        }
        guard let url = URL(string: station.url), let scheme = url.scheme, let host = url.host else {
            return nil
        }
        return URL(string: "\(scheme)://\(host)/")
    }
    public static func homepages(_ station: RadioStation) -> [URL] {
        var result: [URL] = []
        if let primary = homepage(station) { result.append(primary) }
        if let favicon = URL(string: station.faviconURL ?? ""),
           let scheme = favicon.scheme, let host = favicon.host,
           let root = URL(string: "\(scheme)://\(host)/"),
           !result.contains(root) { result.append(root) }
        return result
    }
    public static func lautFMSlug(_ station: RadioStation) -> String? {
        for raw in [station.url, station.homepage ?? ""] {
            guard let url = URL(string: raw) else { continue }
            let host = (url.host ?? "").lowercased()
            guard host == "laut.fm" || host == "www.laut.fm" || host == "stream.laut.fm"
                    || host.hasSuffix(".stream.laut.fm") else { continue }
            let first = url.path.split(separator: "/").first.map(String.init)
            if let first, !first.isEmpty { return first }
            if host.hasSuffix(".stream.laut.fm") {
                return String(host.dropLast(".stream.laut.fm".count))
            }
        }
        return nil
    }
}

// MARK: - helpers

public func faderShortHash(_ value: String) -> String {
    let digest = SHA256.hash(data: Data(value.utf8))
    return digest.map { String(format: "%02x", $0) }.joined()
}

private func text(_ json: [String: Any], _ key: String) -> String {
    if let string = json[key] as? String {
        let trimmed = string.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.lowercased() == "null" ? "" : trimmed
    }
    if let number = json[key] as? NSNumber { return number.stringValue }
    return ""
}

private func int(_ json: [String: Any], _ key: String, fallback: Int = 0) -> Int {
    if let number = json[key] as? NSNumber { return number.intValue }
    if let string = json[key] as? String, let value = Int(string) { return value }
    return fallback
}

private func splitList(_ raw: String, limit: Int = 12) -> [String] {
    var seen = Set<String>()
    var out: [String] = []
    for piece in raw.split(separator: ",") {
        let value = piece.trimmingCharacters(in: .whitespaces)
        guard !value.isEmpty, seen.insert(value.lowercased()).inserted else { continue }
        out.append(value)
        if out.count == limit { break }
    }
    return out
}
