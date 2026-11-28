import Foundation

public typealias RadioDataLoader = @Sendable (URLRequest) async throws -> (Data, URLResponse)
public typealias RadioStreamProbe = @Sendable (URL) async -> Bool

public enum RadioBrowserHosts {
    public static let all = [
        "https://all.api.radio-browser.info",
        "https://de1.api.radio-browser.info",
        "https://de2.api.radio-browser.info",
    ]
}

private struct LoaderBox: @unchecked Sendable {
    let load: RadioDataLoader
    let probe: RadioStreamProbe
}

/// Actor-based Radio Browser client. Behavior mirrors `RadioBrowserClient.swift`
/// from the macOS application: HTTPS-only, host failover, 250 ms throttle,
/// ten-minute cache, HTTP-only promotion when a search has no secure results.
public actor RadioBrowserClient {
    public static let userAgent = "Fader/2.0.78 (iPhone)"

    private let hosts: [String]
    private let loaderBox: LoaderBox
    private let minimumInterval: TimeInterval
    private let cacheTTL: TimeInterval
    private var cache: [String: (expiry: Date, data: Data)] = [:]
    private var lastRequestAt: Date = .distantPast

    public init(
        hosts: [String] = RadioBrowserHosts.all,
        minimumInterval: TimeInterval = 0.25,
        cacheTTL: TimeInterval = 600,
        loader: @escaping RadioDataLoader = RadioBrowserClient.urlSessionLoader,
        probe: @escaping RadioStreamProbe = { _ in false }
    ) {
        self.hosts = hosts
        self.minimumInterval = minimumInterval
        self.cacheTTL = cacheTTL
        self.loaderBox = LoaderBox(load: loader, probe: probe)
    }

    public static let urlSessionLoader: RadioDataLoader = { request in
        let (data, response) = try await URLSession.shared.data(for: request)
        return (data, response)
    }

    private func throttle() async {
        let now = Date()
        let wait = max(0, minimumInterval - now.timeIntervalSince(lastRequestAt))
        if wait > 0 {
            try? await Task.sleep(nanoseconds: UInt64(wait * 1_000_000_000))
        }
        lastRequestAt = Date()
    }

    private func buildURL(host: String, path: String, items: [(String, String)]) -> URL? {
        guard var components = URLComponents(string: host + path) else { return nil }
        var query: [URLQueryItem] = []
        for (key, value) in items where !value.isEmpty {
            query.append(URLQueryItem(name: key, value: value))
        }
        if !query.isEmpty { components.queryItems = query }
        return components.url
    }

    private func request(path: String, items: [(String, String)]) async throws -> Data {
        let cacheKey = (hosts.first ?? "") + path + items.map { "\($0.0)=\($0.1)" }.joined(separator: "&")
        if let cached = cache[cacheKey], cached.expiry > Date() { return cached.data }

        await throttle()
        var lastError: Error = RadioError(failure: .unavailable)
        for host in hosts {
            guard let url = buildURL(host: host, path: path, items: items) else { continue }
            var request = URLRequest(url: url)
            request.timeoutInterval = 20
            request.setValue(RadioBrowserClient.userAgent, forHTTPHeaderField: "User-Agent")
            request.setValue("application/json", forHTTPHeaderField: "Accept")
            do {
                let (data, response) = try await loaderBox.load(request)
                guard let http = response as? HTTPURLResponse else {
                    lastError = RadioError(failure: .server)
                    continue
                }
                if (200..<300).contains(http.statusCode) {
                    if let finalURL = http.url, let originalScheme = url.scheme,
                       originalScheme == "https", finalURL.scheme == "http" {
                        throw RadioError(failure: .insecure)
                    }
                    cache[cacheKey] = (Date().addingTimeInterval(cacheTTL), data)
                    if cache.count > 64 {
                        if let oldest = cache.min(by: { $0.value.expiry < $1.value.expiry }) {
                            cache.removeValue(forKey: oldest.key)
                        }
                    }
                    return data
                }
                if http.statusCode == 429 || http.statusCode >= 500 {
                    lastError = RadioError(failure: .server, detail: "HTTP \(http.statusCode)")
                    continue
                }
                throw RadioError(failure: .client, detail: "HTTP \(http.statusCode)")
            } catch let error as RadioError {
                lastError = error
                if error.failure == .insecure { break }
            } catch {
                lastError = Self.map(error)
            }
        }
        throw lastError
    }

    private static func map(_ error: Error) -> RadioError {
        let ns = error as NSError
        switch ns.code {
        case NSURLErrorNotConnectedToInternet, NSURLErrorNetworkConnectionLost,
             NSURLErrorCannotFindHost, NSURLErrorCannotConnectToHost:
            return RadioError(failure: .offline)
        case NSURLErrorTimedOut:
            return RadioError(failure: .timeout)
        case NSURLErrorSecureConnectionFailed, NSURLErrorServerCertificateUntrusted,
             NSURLErrorServerCertificateHasBadDate, NSURLErrorServerCertificateHasUnknownRoot,
             NSURLErrorServerCertificateNotYetValid:
            return RadioError(failure: .insecure)
        case NSURLErrorBadServerResponse, NSURLErrorZeroByteResource:
            return RadioError(failure: .server)
        default:
            return RadioError(failure: .unavailable)
        }
    }

    private func searchItems(_ query: RadioQuery, requireHTTPS: Bool) -> [(String, String)] {
        var items: [(String, String)] = [
            ("hidebroken", "true"),
            ("order", query.sort.order),
            ("reverse", query.sort.reverse ? "true" : "false"),
            ("offset", String(query.safePage * query.safePageSize)),
            ("limit", String(query.safePageSize)),
        ]
        if requireHTTPS { items.append(("is_https", "true")) }
        if !query.text.isEmpty { items.append(("name", query.text)) }
        if !query.countryCode.isEmpty { items.append(("countrycode", query.countryCode)) }
        if !query.tag.isEmpty { items.append(("tag", query.tag)) }
        if !query.language.isEmpty { items.append(("language", query.language)) }
        return items
    }

    public func search(_ query: RadioQuery) async throws -> [RadioStation] {
        let data = try await request(path: "/json/stations/search", items: searchItems(query, requireHTTPS: true))
        guard let stations = RadioStation.stations(from: data, requirePlayable: true) else {
            throw RadioError(failure: .parse)
        }
        if stations.isEmpty, query.safePage == 0, query.text.trimmingCharacters(in: .whitespaces).count >= 2 {
            return try await promotedSearch(query)
        }
        return stations
    }

    private func promotedSearch(_ query: RadioQuery) async throws -> [RadioStation] {
        let data = try await request(path: "/json/stations/search", items: searchItems(query, requireHTTPS: false))
        guard let all = RadioStation.stations(from: data, requirePlayable: false) else {
            throw RadioError(failure: .parse)
        }
        var candidates: [RadioStation] = []
        var seen = Set<String>()
        for station in all where !station.isPlayable {
            guard let secure = RadioStation.promotedSecureURL(station.url),
                  seen.insert(station.id).inserted else { continue }
            var copy = station
            copy.url = secure
            candidates.append(copy)
            if candidates.count == 12 { break }
        }
        guard !candidates.isEmpty else { return [] }
        var accepted = Array(repeating: false, count: candidates.count)
        let snapshot = candidates
        let probe = loaderBox.probe
        await withTaskGroup(of: (Int, Bool).self) { group in
            var next = 0
            func addTask(_ group: inout TaskGroup<(Int, Bool)>, index: Int) {
                group.addTask {
                    guard let url = URL(string: snapshot[index].url) else { return (index, false) }
                    return (index, await probe(url))
                }
            }
            for _ in 0..<3 where next < snapshot.count {
                let index = next
                next += 1
                group.addTask {
                    guard let url = URL(string: snapshot[index].url) else { return (index, false) }
                    return (index, await probe(url))
                }
            }
            for await (index, ok) in group {
                accepted[index] = ok
                if next < snapshot.count {
                    let index = next
                    next += 1
                    group.addTask {
                        guard let url = URL(string: snapshot[index].url) else { return (index, false) }
                        return (index, await probe(url))
                    }
                }
            }
        }
        return candidates.enumerated().filter { accepted[$0.offset] }.map(\.element)
    }

    public func artworkAlternates(name: String, countryCode: String, limit: Int = 20) async throws -> [RadioStation] {
        let query = RadioQuery(text: name, countryCode: countryCode, page: 0, pageSize: limit)
        let data = try await request(path: "/json/stations/search", items: searchItems(query, requireHTTPS: false))
        return RadioStation.stations(from: data, requirePlayable: false) ?? []
    }

    public func popular(limit: Int = 60) async throws -> [RadioStation] {
        let data = try await request(path: "/json/stations/topclick/\(min(200, max(1, limit)))", items: [])
        guard let stations = RadioStation.stations(from: data, requirePlayable: true) else {
            throw RadioError(failure: .parse)
        }
        return stations
    }

    public func countries(limit: Int = 250) async throws -> [RadioFacet] {
        let data = try await request(path: "/json/countries",
                                     items: [("hidebroken", "true"), ("limit", String(min(500, max(1, limit))))])
        guard let facets = RadioStation.facets(from: data) else { throw RadioError(failure: .parse) }
        return facets
    }

    public func genres(limit: Int = 250) async throws -> [RadioFacet] {
        let data = try await request(path: "/json/tags", items: [
            ("hidebroken", "true"), ("order", "stationcount"), ("reverse", "true"),
            ("limit", String(min(500, max(1, limit)))),
        ])
        guard let facets = RadioStation.facets(from: data) else { throw RadioError(failure: .parse) }
        return facets
    }

    public func clearCache() { cache.removeAll() }
}
