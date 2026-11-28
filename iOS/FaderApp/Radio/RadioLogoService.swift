import Foundation
import ImageIO
import FaderCore

/// Persistent station artwork with the same cascade as the macOS resolver:
/// directory favicon → laut.fm API → homepage icons → same-name directory
/// duplicates. Validated bitmap bytes are cached on disk per station.
actor RadioLogoService {
    static let shared = RadioLogoService()

    private let client: RadioBrowserClient
    private let directory: URL
    private let session: URLSession
    private var memory: [String: Data] = [:]
    private var missing: Set<String> = []
    private let maximumImageBytes = 1_500_000
    private let maximumHTMLBytes = 1_024_000
    private let timeout: TimeInterval = 2.5

    init(client: RadioBrowserClient = RadioBrowserClient(),
         directory: URL = FaderStorage.radioArtworkDirectory) {
        self.client = client
        self.directory = directory
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 3
        config.timeoutIntervalForResource = 5
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.httpAdditionalHeaders = ["User-Agent": "Fader/2.0.78 (iPhone)"]
        self.session = URLSession(configuration: config)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }

    func logoData(for station: RadioStation) async -> Data? {
        let key = cacheKey(station)
        if let data = memory[key] { return data }
        if missing.contains(key) { return nil }
        let file = directory.appendingPathComponent(key)
        if let data = try? Data(contentsOf: file), Self.isUsableImage(data) {
            memory[key] = data
            return data
        }
        if let data = await resolve(station), let stored = store(data, key: key) {
            memory[key] = stored
            return stored
        }
        missing.insert(key)
        return nil
    }

    func cachedData(for station: RadioStation) -> Data? {
        memory[cacheKey(station)]
    }

    func clearMemory() {
        memory.removeAll()
        missing.removeAll()
    }

    private func cacheKey(_ station: RadioStation) -> String {
        FaderFiles.sha256Hex(Data((station.id + "|" + station.name).utf8))
    }

    private func store(_ data: Data, key: String) -> Data? {
        guard Self.isUsableImage(data), data.count <= maximumImageBytes else { return nil }
        try? FaderFiles.atomicWrite(data, to: directory.appendingPathComponent(key))
        return data
    }

    // MARK: - Cascade

    private func resolve(_ station: RadioStation) async -> Data? {
        if let raw = station.faviconURL,
           let secure = RadioURLPolicy.secure(raw),
           !Self.unsupported(secure),
           let data = await fetchImage(secure) {
            return data
        }
        if let laut = await lautFMCover(station) { return laut }
        for page in RadioIdentifiers.homepages(station) {
            guard let html = await fetchHTML(page.absoluteString) else { continue }
            for candidate in RadioLogoHTML.iconCandidates(html: html.body, baseURL: html.baseURL) {
                guard let secure = RadioURLPolicy.secure(candidate),
                      !Self.unsupported(secure),
                      let data = await fetchImage(secure) else { continue }
                return data
            }
        }
        do {
            let alternates = try await client.artworkAlternates(name: station.name,
                                                                countryCode: station.countryCode)
            for other in alternates where other.id != station.id
                && RadioIdentifiers.sameStation(other, station) {
                if let raw = other.faviconURL,
                   let secure = RadioURLPolicy.secure(raw),
                   !Self.unsupported(secure),
                   let data = await fetchImage(secure) {
                    return data
                }
            }
        } catch { }
        return nil
    }

    private func lautFMCover(_ station: RadioStation) async -> Data? {
        guard let slug = RadioIdentifiers.lautFMSlug(station),
              let encoded = slug.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed),
              let response = await fetch(url: "https://api.laut.fm/station/" + encoded,
                                         accept: "application/json", maxBytes: 256_000),
              (200...299).contains(response.status),
              let object = try? JSONSerialization.jsonObject(with: response.data),
              let json = object as? [String: Any],
              let images = json["images"] as? [String: Any] else { return nil }
        let candidate = (images["station_640x640"] as? String).flatMap { $0.isEmpty ? nil : $0 }
            ?? (images["station"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        guard let candidate, let secure = RadioURLPolicy.secure(candidate) else { return nil }
        return await fetchImage(secure)
    }

    private struct FetchResult {
        let data: Data
        let status: Int
        let contentType: String?
        let finalURL: String
    }

    private func fetchImage(_ raw: String) async -> Data? {
        guard let response = await fetch(url: raw, accept: "image/*", maxBytes: maximumImageBytes),
              (200...299).contains(response.status),
              !RadioURLPolicy.isDowngrade(original: raw, resolved: response.finalURL),
              Self.isUsableImage(response.data) else { return nil }
        if let type = response.contentType?.lowercased(), !type.isEmpty, !type.hasPrefix("image/") {
            return nil
        }
        return response.data
    }

    private func fetchHTML(_ raw: String) async -> (body: String, baseURL: URL)? {
        guard let response = await fetch(url: raw, accept: "text/html,application/xhtml+xml",
                                         maxBytes: maximumHTMLBytes),
              (200...299).contains(response.status),
              !RadioURLPolicy.isDowngrade(original: raw, resolved: response.finalURL),
              let baseURL = URL(string: response.finalURL) else { return nil }
        let type = (response.contentType ?? "").lowercased()
        guard type.isEmpty || type.hasPrefix("text/html") || type.hasPrefix("application/xhtml") else { return nil }
        guard let body = String(data: response.data, encoding: .utf8)
                ?? String(data: response.data, encoding: .isoLatin1),
              !body.isEmpty else { return nil }
        return (body, baseURL)
    }

    private func fetch(url raw: String, accept: String, maxBytes: Int) async -> FetchResult? {
        guard let url = URL(string: raw) else { return nil }
        var request = URLRequest(url: url)
        request.httpMethod = "GET"
        request.timeoutInterval = timeout
        request.setValue("Fader/2.0.78 (iPhone)", forHTTPHeaderField: "User-Agent")
        request.setValue(accept, forHTTPHeaderField: "Accept")
        do {
            let (data, response) = try await session.data(for: request)
            guard let http = response as? HTTPURLResponse,
                  data.count <= maxBytes else { return nil }
            return FetchResult(data: data, status: http.statusCode,
                               contentType: http.value(forHTTPHeaderField: "Content-Type"),
                               finalURL: http.url?.absoluteString ?? url.absoluteString)
        } catch {
            return nil
        }
    }

    // MARK: - Validation

    static func isUsableImage(_ data: Data) -> Bool {
        guard isBitmap(data), data.count > 32 else { return false }
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              CGImageSourceGetCount(source) > 0,
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = (properties[kCGImagePropertyPixelWidth] as? NSNumber)?.intValue,
              let height = (properties[kCGImagePropertyPixelHeight] as? NSNumber)?.intValue,
              width >= 16, height >= 16, width <= 4096, height <= 4096 else { return false }
        return true
    }

    static func isBitmap(_ data: Data) -> Bool {
        let bytes = [UInt8](data.prefix(12))
        func at(_ index: Int) -> Int { index < bytes.count ? Int(bytes[index]) : -1 }
        if bytes.count >= 8, at(0) == 0x89, at(1) == 0x50, at(2) == 0x4E, at(3) == 0x47 { return true }
        if bytes.count >= 3, at(0) == 0xFF, at(1) == 0xD8, at(2) == 0xFF { return true }
        if bytes.count >= 6, at(0) == 0x47, at(1) == 0x49, at(2) == 0x46 { return true }
        if bytes.count >= 12, at(0) == 0x52, at(1) == 0x49, at(2) == 0x46, at(3) == 0x46,
           at(8) == 0x57, at(9) == 0x45, at(10) == 0x42, at(11) == 0x50 { return true }
        if bytes.count >= 2, at(0) == 0x42, at(1) == 0x4D { return true }
        return false
    }

    static func unsupported(_ url: String) -> Bool {
        let path = url.split(separator: "?", maxSplits: 1, omittingEmptySubsequences: false)[0].lowercased()
        return path.hasSuffix(".ico") || path.hasSuffix(".svg")
    }
}
