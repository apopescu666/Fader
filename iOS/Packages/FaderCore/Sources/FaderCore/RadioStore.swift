import Foundation

public enum RadioStoreError: LocalizedError, Sendable {
    case invalidName
    case invalidURL
    case duplicate
    case missing

    public var errorDescription: String? {
        switch self {
        case .invalidName: return "Enter a station name."
        case .invalidURL: return "Enter a valid HTTPS stream URL."
        case .duplicate: return "A station with this stream URL already exists."
        case .missing: return "The station is no longer in this list."
        }
    }
}

public struct RadioStorePaths: Sendable {
    public let favorites: URL
    public let custom: URL
    public let recent: URL
    public let session: URL

    public init(favorites: URL, custom: URL, recent: URL, session: URL) {
        self.favorites = favorites
        self.custom = custom
        self.recent = recent
        self.session = session
    }
}

public struct RadioStore: Sendable {
    public let paths: RadioStorePaths
    public private(set) var favorites: [RadioStation]
    public private(set) var custom: [RadioStation]
    public private(set) var recent: [RadioStation]
    public private(set) var session: RadioActiveList?

    private let maximumRecent = 50

    public init(paths: RadioStorePaths) {
        self.paths = paths
        self.favorites = Self.load(paths.favorites)
        self.custom = Self.load(paths.custom)
        self.recent = Self.load(paths.recent)
        self.session = Self.loadSession(paths.session)
    }

    private static func load(_ url: URL) -> [RadioStation] {
        FaderFiles.readJSON([RadioStation].self, from: url)?.filter {
            !$0.id.isEmpty && !$0.name.isEmpty && !$0.url.isEmpty
        } ?? []
    }

    private static func loadSession(_ url: URL) -> RadioActiveList? {
        guard let value = FaderFiles.readJSON(RadioActiveList.self, from: url),
              !value.stations.isEmpty else { return nil }
        var clamped = value
        clamped.index = min(max(0, value.index), value.stations.count - 1)
        return clamped
    }

    public func isFavorite(_ id: String) -> Bool { favorites.contains { $0.id == id } }

    @discardableResult
    public mutating func toggleFavorite(_ station: RadioStation) -> Bool {
        if let index = favorites.firstIndex(where: { $0.id == station.id }) {
            favorites.remove(at: index)
            persist(favorites, to: paths.favorites)
            return false
        }
        favorites.append(station)
        persist(favorites, to: paths.favorites)
        return true
    }

    private mutating func replaceFavorite(_ station: RadioStation) {
        guard let index = favorites.firstIndex(where: { $0.id == station.id }) else { return }
        favorites[index] = station
        persist(favorites, to: paths.favorites)
    }

    private mutating func replaceRecent(_ station: RadioStation) {
        guard let index = recent.firstIndex(where: { $0.id == station.id }) else { return }
        recent[index] = station
        persist(recent, to: paths.recent)
    }

    public mutating func addCustom(name: String, url: String, faviconURL: String? = nil,
                                   country: String = "", genre: String = "",
                                   description: String = "") -> Result<RadioStation, RadioStoreError> {
        guard !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            return .failure(.invalidName)
        }
        guard let station = RadioStation.manual(name: name, url: url, faviconURL: faviconURL,
                                                country: country, genre: genre, description: description) else {
            return .failure(.invalidURL)
        }
        if custom.contains(where: { $0.url.lowercased() == station.url.lowercased() }) {
            return .failure(.duplicate)
        }
        var unique = station
        var suffix = 2
        while custom.contains(where: { $0.id == unique.id }) {
            unique.id = "\(station.id)#\(suffix)"
            suffix += 1
        }
        custom.append(unique)
        persist(custom, to: paths.custom)
        return .success(unique)
    }

    public mutating func updateCustom(id: String, name: String, url: String,
                                      faviconURL: String? = nil, country: String = "",
                                      genre: String = "", description: String = "")
        -> Result<RadioStation, RadioStoreError> {
        guard let index = custom.firstIndex(where: { $0.id == id }) else { return .failure(.missing) }
        guard !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            return .failure(.invalidName)
        }
        guard let edited = RadioStation.manual(name: name, url: url, faviconURL: faviconURL,
                                               country: country, genre: genre, description: description) else {
            return .failure(.invalidURL)
        }
        if custom.contains(where: { $0.id != id && $0.url.lowercased() == edited.url.lowercased() }) {
            return .failure(.duplicate)
        }
        var updated = edited
        updated.id = id
        custom[index] = updated
        persist(custom, to: paths.custom)
        replaceFavorite(updated)
        replaceRecent(updated)
        if var session, let stationIndex = session.stations.firstIndex(where: { $0.id == id }) {
            session.stations[stationIndex] = updated
            self.session = session
            persist(session, to: paths.session)
        }
        return .success(updated)
    }

    public mutating func removeCustom(_ id: String) -> Bool {
        let before = custom.count
        custom.removeAll { $0.id == id }
        guard custom.count != before else { return false }
        persist(custom, to: paths.custom)
        _ = removeFromSession(id)
        return true
    }

    @discardableResult
    private mutating func removeFromSession(_ id: String) -> Bool {
        guard var session else { return false }
        let before = session.stations.count
        session.stations.removeAll { $0.id == id }
        guard session.stations.count != before else { return false }
        if session.stations.isEmpty {
            self.session = nil
            try? FileManager.default.removeItem(at: paths.session)
            return true
        }
        session.index = min(session.index, session.stations.count - 1)
        self.session = session
        persist(session, to: paths.session)
        return true
    }

    public mutating func recordRecent(_ station: RadioStation) {
        recent.removeAll { $0.id == station.id }
        recent.insert(station, at: 0)
        if recent.count > maximumRecent { recent = Array(recent.prefix(maximumRecent)) }
        persist(recent, to: paths.recent)
    }

    public mutating func removeRecent(_ ids: Set<String>) {
        recent.removeAll { ids.contains($0.id) }
        persist(recent, to: paths.recent)
    }

    public mutating func clearRecent() {
        recent.removeAll()
        persist(recent, to: paths.recent)
    }

    public mutating func saveSession(_ list: RadioActiveList) {
        guard !list.stations.isEmpty else { return }
        var clamped = list
        clamped.index = min(max(0, list.index), list.stations.count - 1)
        session = clamped
        persist(clamped, to: paths.session)
    }

    public mutating func clearSession() {
        session = nil
        try? FileManager.default.removeItem(at: paths.session)
    }

    private func persist<T: Encodable>(_ value: T, to url: URL) {
        try? FaderFiles.atomicWriteJSON(value, to: url)
    }
}
