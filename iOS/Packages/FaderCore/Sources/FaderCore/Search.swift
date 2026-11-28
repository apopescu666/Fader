import Foundation

public enum FaderSearch {
    public static func fold(_ value: String) -> String {
        value.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: .current)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    public static func matches(_ track: Track, query: String) -> Bool {
        let q = fold(query)
        guard !q.isEmpty else { return true }
        return fold(track.title + " " + track.artist + " " + track.album).contains(q)
    }

    public static func filter(_ tracks: [Track], query: String) -> [Track] {
        let q = fold(query)
        guard !q.isEmpty else { return tracks }
        return tracks.filter { matches($0, query: q) }
    }

    public static func uniqueByPath(_ tracks: [Track]) -> [Track] {
        var seen = Set<String>()
        return tracks.filter { seen.insert($0.normalizedPath).inserted }
    }

    public static func sortedByArtist(_ tracks: [Track]) -> [Track] {
        tracks.sorted {
            let a = $0.artist + " " + $0.title
            let b = $1.artist + " " + $1.title
            let result = a.localizedCaseInsensitiveCompare(b)
            return result == .orderedSame ? $0.path < $1.path : result == .orderedAscending
        }
    }
}
