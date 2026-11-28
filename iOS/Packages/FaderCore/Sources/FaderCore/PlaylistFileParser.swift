import Foundation

public enum PlaylistFileParser {
    public static let extensions = ["m3u", "m3u8", "pls", "xspf", "json"]

    public static func parse(url: URL) -> [URL] {
        let ext = url.pathExtension.lowercased()
        switch ext {
        case "m3u", "m3u8", "pls": return parseText(url, ext: ext)
        case "xspf": return parseXSPF(url)
        case "json": return parseJSON(url)
        default: return []
        }
    }

    private static func parseText(_ url: URL, ext: String) -> [URL] {
        guard let text = try? String(contentsOf: url, encoding: .utf8) else { return [] }
        let directory = url.deletingLastPathComponent()
        var out: [URL] = []
        for rawLine in text.split(whereSeparator: { $0.isNewline }) {
            var line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            if line.isEmpty || line.hasPrefix("#") { continue }
            if ext == "pls" {
                guard line.lowercased().hasPrefix("file"), let eq = line.firstIndex(of: "=") else { continue }
                line = String(line[line.index(after: eq)...]).trimmingCharacters(in: .whitespaces)
            }
            out.append(resolve(line, relativeTo: directory))
        }
        var seen = Set<String>()
        return out.filter { seen.insert($0.standardizedFileURL.absoluteString).inserted }
    }

    private static func resolve(_ path: String, relativeTo base: URL) -> URL {
        let trimmed = path.trimmingCharacters(in: .whitespaces)
        let unescaped = trimmed
            .replacingOccurrences(of: "%20", with: " ")
            .replacingOccurrences(of: "%3A", with: ":")
            .replacingOccurrences(of: "%2F", with: "/")
            .replacingOccurrences(of: "%3F", with: "?")
            .replacingOccurrences(of: "%23", with: "#")
        if unescaped.hasPrefix("/") || unescaped.hasPrefix("file://") {
            if unescaped.hasPrefix("file://"), let url = URL(string: unescaped) { return url }
            return URL(fileURLWithPath: unescaped)
        }
        if unescaped.count > 2, unescaped[unescaped.index(unescaped.startIndex, offsetBy: 1)] == ":" {
            return URL(fileURLWithPath: unescaped)
        }
        return base.appendingPathComponent(unescaped).standardizedFileURL
    }

    private static func parseXSPF(_ url: URL) -> [URL] {
        guard let text = try? String(contentsOf: url, encoding: .utf8) else { return [] }
        let dir = url.deletingLastPathComponent()
        var out: [URL] = []
        var search = text
        while let open = search.range(of: "<location>"), let close = search.range(of: "</location>") {
            let body = String(search[open.upperBound..<close.lowerBound])
                .trimmingCharacters(in: .whitespacesAndNewlines)
            if !body.isEmpty {
                if body.contains("://"), let parsed = URL(string: body) { out.append(parsed) }
                else { out.append(dir.appendingPathComponent(body).standardizedFileURL) }
            }
            search = String(search[close.upperBound...])
        }
        return out
    }

    private static func parseJSON(_ url: URL) -> [URL] {
        guard let data = try? Data(contentsOf: url),
              let object = try? JSONSerialization.jsonObject(with: data) else { return [] }
        let dir = url.deletingLastPathComponent()
        func resolve(_ string: String) -> URL {
            if string.contains("://"), let parsed = URL(string: string) { return parsed }
            if string.hasPrefix("/") { return URL(fileURLWithPath: string) }
            return dir.appendingPathComponent(string).standardizedFileURL
        }
        func makeURL(_ value: Any) -> URL? {
            if let string = value as? String { return resolve(string) }
            if let dictionary = value as? [String: Any] {
                for key in ["path", "file", "location", "url", "trackPath"] {
                    if let string = dictionary[key] as? String { return resolve(string) }
                }
            }
            return nil
        }
        var out: [URL] = []
        if let array = object as? [Any] {
            out = array.compactMap(makeURL)
        } else if let dictionary = object as? [String: Any], let array = dictionary["tracks"] as? [Any] {
            out = array.compactMap(makeURL)
        }
        return out
    }
}
