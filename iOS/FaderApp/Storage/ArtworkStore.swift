import Foundation
import ImageIO
import UIKit
import FaderCore

/// Content-addressed 256 px artwork cache. Album artwork and station logos are
/// kept separate so clearing one never affects the other.
final class ArtworkStore {
    static let shared = ArtworkStore(directory: FaderStorage.artworkDirectory)
    static let radio = ArtworkStore(directory: FaderStorage.radioArtworkDirectory)

    let directory: URL
    private let memory = NSCache<NSString, UIImage>()

    init(directory: URL) {
        self.directory = directory
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        memory.countLimit = 500
    }

    func image(forKey key: String?) -> UIImage? {
        guard let key, !key.isEmpty else { return nil }
        if let cached = memory.object(forKey: key as NSString) { return cached }
        let url = diskURL(key)
        guard let data = try? Data(contentsOf: url), let image = UIImage(data: data) else { return nil }
        memory.setObject(image, forKey: key as NSString)
        return image
    }

    func data(forKey key: String?) -> Data? {
        guard let key, !key.isEmpty else { return nil }
        return try? Data(contentsOf: diskURL(key))
    }

    @discardableResult
    func store(_ data: Data) -> String? {
        guard !data.isEmpty else { return nil }
        let thumb = Self.thumbnail(data) ?? data
        let key = FaderFiles.sha256Hex(thumb)
        let url = diskURL(key)
        if !FileManager.default.fileExists(atPath: url.path) {
            do {
                try FaderFiles.atomicWrite(thumb, to: url)
            } catch {
                return nil
            }
        }
        if let image = UIImage(data: thumb) {
            memory.setObject(image, forKey: key as NSString)
        }
        return key
    }

    @discardableResult
    func storeVerifiedImage(_ data: Data, key: String) -> String? {
        guard !data.isEmpty, UIImage(data: data) != nil else { return nil }
        let url = diskURL(key)
        if !FileManager.default.fileExists(atPath: url.path) {
            do { try FaderFiles.atomicWrite(data, to: url) } catch { return nil }
        }
        if let image = UIImage(data: data) {
            memory.setObject(image, forKey: key as NSString)
        }
        return key
    }

    func diskURL(_ key: String) -> URL {
        directory.appendingPathComponent(key)
    }

    func exists(_ key: String) -> Bool {
        FileManager.default.fileExists(atPath: diskURL(key).path)
    }

    func clearMemory() { memory.removeAllObjects() }

    static func thumbnail(_ data: Data, maxSize: Int = 256) -> Data? {
        guard let source = CGImageSourceCreateWithData(data as CFData, [kCGImageSourceShouldCache: false] as CFDictionary) else {
            return nil
        }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: maxSize,
        ]
        guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else {
            return nil
        }
        let output = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(output, "public.jpeg" as CFString, 1, nil) else {
            return nil
        }
        CGImageDestinationAddImage(destination, image, [kCGImageDestinationLossyCompressionQuality: 0.78] as CFDictionary)
        guard CGImageDestinationFinalize(destination) else { return nil }
        return output as Data
    }
}
