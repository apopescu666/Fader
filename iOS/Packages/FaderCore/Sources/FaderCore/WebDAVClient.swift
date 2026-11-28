import Foundation

public struct WebDAVEntry: Identifiable, Hashable, Sendable {
    public let name: String
    public let url: URL
    public let isDirectory: Bool
    public let size: Int64

    public var id: String { url.absoluteString }

    public init(name: String, url: URL, isDirectory: Bool, size: Int64 = 0) {
        self.name = name
        self.url = url
        self.isDirectory = isDirectory
        self.size = size
    }

    public var isAudio: Bool {
        !isDirectory && WebDAVSupport.audioExtensions.contains(url.pathExtension.lowercased())
    }
}

public enum WebDAVSupport {
    /// Same AVFoundation-compatible set used by the local iPhone library.
    public static let audioExtensions: Set<String> = [
        "mp3", "m4a", "aac", "flac", "wav", "aiff", "aif", "mp4", "caf",
    ]

    public static func normalizedBaseURL(_ raw: String) -> URL? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let components = URLComponents(string: trimmed),
              components.scheme?.lowercased() == "https",
              let host = components.host, !host.isEmpty,
              components.user == nil, components.password == nil else { return nil }
        var result = components
        if !result.path.hasSuffix("/") { result.path += "/" }
        return result.url
    }

    public static func isSystemFolderName(_ name: String) -> Bool {
        let lower = name.lowercased()
        return lower.hasPrefix("#") || lower.hasPrefix("@") || lower.hasPrefix(".")
            || lower == "recycle" || lower == "recycler"
    }

    public static func displayName(from url: URL) -> String {
        let host = url.host ?? "WebDAV"
        let path = url.path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        return path.isEmpty ? host : path.split(separator: "/").last.map(String.init) ?? host
    }
}

public enum WebDAVError: LocalizedError, Sendable {
    case invalidURL
    case insecure
    case unauthorized
    case notFound
    case methodNotAllowed
    case server(Int)
    case malformedResponse
    case responseTooLarge
    case offline
    case timeout
    case tls
    case canceled

    public var errorDescription: String? {
        switch self {
        case .invalidURL: return "Enter a valid HTTPS WebDAV URL."
        case .insecure: return "Only HTTPS WebDAV shares are supported."
        case .unauthorized: return "The NAS rejected the username or password."
        case .notFound: return "That NAS folder was not found."
        case .methodNotAllowed: return "This server does not allow WebDAV browsing (PROPFIND)."
        case .server(let code): return "The NAS returned HTTP \(code)."
        case .malformedResponse: return "The NAS returned an unreadable WebDAV response."
        case .responseTooLarge: return "The NAS listing is too large."
        case .offline: return "The NAS is unreachable. Check the network."
        case .timeout: return "The NAS request timed out."
        case .tls: return "The NAS certificate is not trusted."
        case .canceled: return "The NAS request was canceled."
        }
    }
}

/// Read-only WebDAV client. HTTPS-only, Basic authentication, PROPFIND Depth 1.
/// This is intentionally the same protocol used by Fader Android's Add WebDAV
/// screen, so a NAS exposed through HTTPS works on both platforms.
public struct WebDAVClient: Sendable {
    public let baseURL: URL
    public let username: String
    public let authorizationHeader: String
    private let session: URLSession
    private let maximumResponseBytes = 32 * 1024 * 1024

    public init(baseURL: URL, username: String, password: String, session: URLSession = .shared) throws {
        guard baseURL.scheme?.lowercased() == "https", baseURL.host != nil else {
            throw WebDAVError.insecure
        }
        var base = baseURL
        if !base.path.hasSuffix("/") {
            base = base.appendingPathComponent("")
        }
        self.baseURL = base
        self.username = username
        if username.isEmpty && password.isEmpty {
            self.authorizationHeader = ""
        } else {
            let token = Data("\(username):\(password)".utf8).base64EncodedString()
            self.authorizationHeader = "Basic \(token)"
        }
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 60
        configuration.timeoutIntervalForResource = 180
        configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        configuration.httpAdditionalHeaders = ["User-Agent": "Fader/2.0.78 (iPhone)"]
        self.session = URLSession(configuration: configuration)
    }

    public var hostLabel: String { baseURL.host ?? "WebDAV" }
    public var displayName: String { WebDAVSupport.displayName(from: baseURL) }

    public func listing(_ url: URL) async throws -> [WebDAVEntry] {
        guard url.scheme?.lowercased() == "https", url.host != nil else {
            throw WebDAVError.insecure
        }
        let body = """
        <?xml version="1.0" encoding="utf-8"?>
        <d:propfind xmlns:d="DAV:"><d:prop><d:displayname/><d:resourcetype/><d:getcontentlength/><d:getcontenttype/></d:prop></d:propfind>
        """
        var request = URLRequest(url: url)
        request.httpMethod = "PROPFIND"
        request.httpBody = Data(body.utf8)
        request.setValue("1", forHTTPHeaderField: "Depth")
        request.setValue("application/xml; charset=utf-8", forHTTPHeaderField: "Content-Type")
        request.setValue("application/xml, text/xml", forHTTPHeaderField: "Accept")
        if !authorizationHeader.isEmpty {
            request.setValue(authorizationHeader, forHTTPHeaderField: "Authorization")
        }
        do {
            let (data, response) = try await session.data(for: request)
            guard let http = response as? HTTPURLResponse else { throw WebDAVError.malformedResponse }
            if let finalURL = http.url, finalURL.scheme?.lowercased() != "https" {
                throw WebDAVError.insecure
            }
            switch http.statusCode {
            case 200, 207:
                break
            case 401, 403:
                throw WebDAVError.unauthorized
            case 404:
                throw WebDAVError.notFound
            case 405:
                throw WebDAVError.methodNotAllowed
            default:
                if (500...599).contains(http.statusCode) { throw WebDAVError.server(http.statusCode) }
                throw WebDAVError.server(http.statusCode)
            }
            guard data.count <= maximumResponseBytes else { throw WebDAVError.responseTooLarge }
            let entries = try Self.parse(data: data, base: http.url ?? url)
            let basePath = Self.normalizedPath(url)
            return entries
                .filter { Self.normalizedPath($0.url) != basePath }
                .filter { !($0.isDirectory && WebDAVSupport.isSystemFolderName($0.name)) }
                .sorted {
                    if $0.isDirectory != $1.isDirectory { return $0.isDirectory }
                    return $0.name.localizedStandardCompare($1.name) == .orderedAscending
                }
        } catch let error as WebDAVError {
            throw error
        } catch {
            throw Self.map(error)
        }
    }

    public func tracks(in url: URL, album: String) async throws -> [Track] {
        let entries = try await listing(url)
        return entries.filter(\.isAudio).map { entry in
            let stem = entry.url.deletingPathExtension().lastPathComponent
            let split = Self.splitName(Self.decode(stem))
            return Track(remoteURL: entry.url.absoluteString,
                         title: split.title, artist: split.artist,
                         album: album, duration: 0)
        }
    }

    // MARK: - XML

    public static func parse(data: Data, base: URL) throws -> [WebDAVEntry] {
        let parser = XMLParser(data: data)
        let delegate = ParserDelegate(base: base)
        parser.delegate = delegate
        guard parser.parse() else { throw WebDAVError.malformedResponse }
        return delegate.entries
    }

    private final class ParserDelegate: NSObject, XMLParserDelegate {
        let base: URL
        var entries: [WebDAVEntry] = []
        private var inResponse = false
        private var href = ""
        private var displayName = ""
        private var contentLength = ""
        private var collection = false
        private var text = ""
        private var capturing: String?

        init(base: URL) { self.base = base }

        func parser(_ parser: XMLParser, didStartElement elementName: String,
                    namespaceURI: String?, qualifiedName qName: String?,
                    attributes attributeDict: [String: String] = [:]) {
            let name = (qName ?? elementName).lowercased()
            if name.hasSuffix("response") {
                inResponse = true
                href = ""
                displayName = ""
                contentLength = ""
                collection = false
                text = ""
                capturing = nil
                return
            }
            guard inResponse else { return }
            if name.hasSuffix("href") { capturing = "href"; text = "" }
            else if name.hasSuffix("displayname") { capturing = "displayname"; text = "" }
            else if name.hasSuffix("getcontentlength") { capturing = "length"; text = "" }
            else if name.hasSuffix("collection") { collection = true }
        }

        func parser(_ parser: XMLParser, foundCharacters string: String) {
            if capturing != nil { text += string }
        }

        func parser(_ parser: XMLParser, didEndElement elementName: String,
                    namespaceURI: String?, qualifiedName qName: String?) {
            let name = (qName ?? elementName).lowercased()
            if let capturing {
                switch capturing {
                case "href": href = text.trimmingCharacters(in: .whitespacesAndNewlines)
                case "displayname": displayName = text.trimmingCharacters(in: .whitespacesAndNewlines)
                case "length": contentLength = text.trimmingCharacters(in: .whitespacesAndNewlines)
                default: break
                }
                self.capturing = nil
                text = ""
            }
            guard name.hasSuffix("response"), inResponse else { return }
            inResponse = false
            guard !href.isEmpty else { return }
            let encodedHref = href.replacingOccurrences(of: " ", with: "%20")
            guard let url = URL(string: encodedHref, relativeTo: base)?.absoluteURL,
                  url.scheme?.lowercased() == "https" else { return }
            let isDirectory = collection || href.hasSuffix("/")
            let rawName = displayName.isEmpty ? url.lastPathComponent : displayName
            let entryName = Self.decode(rawName)
            let length = Int64(contentLength.trimmingCharacters(in: .whitespaces)) ?? 0
            entries.append(WebDAVEntry(name: entryName.isEmpty ? url.lastPathComponent : entryName,
                                       url: isDirectory ? url.appendingPathComponent("") : url,
                                       isDirectory: isDirectory,
                                       size: length))
        }

        static func decode(_ value: String) -> String {
            value.removingPercentEncoding ?? value
        }
    }

    // MARK: - helpers

    private static func normalizedPath(_ url: URL) -> String {
        let path = url.path
        return path.hasSuffix("/") ? String(path.dropLast()) : path
    }

    private static func splitName(_ name: String) -> (title: String, artist: String) {
        if let range = name.range(of: " - ") {
            let artist = String(name[..<range.lowerBound]).trimmingCharacters(in: .whitespaces)
            let title = String(name[range.upperBound...]).trimmingCharacters(in: .whitespaces)
            if !artist.isEmpty && !title.isEmpty { return (title, artist) }
        }
        return (name, "Unknown")
    }

    private static func decode(_ value: String) -> String {
        value.removingPercentEncoding ?? value
    }

    private static func map(_ error: Error) -> WebDAVError {
        let ns = error as NSError
        switch ns.code {
        case NSURLErrorNotConnectedToInternet, NSURLErrorCannotFindHost,
             NSURLErrorCannotConnectToHost, NSURLErrorNetworkConnectionLost:
            return .offline
        case NSURLErrorTimedOut:
            return .timeout
        case NSURLErrorSecureConnectionFailed, NSURLErrorServerCertificateUntrusted,
             NSURLErrorServerCertificateHasBadDate, NSURLErrorServerCertificateHasUnknownRoot,
             NSURLErrorServerCertificateNotYetValid:
            return .tls
        case NSURLErrorCancelled:
            return .canceled
        default:
            return .malformedResponse
        }
    }
}
