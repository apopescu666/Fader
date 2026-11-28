import Foundation

/// Minimal stand-in used only for macOS-side type-checking of LibraryManager
/// and AppState, whose real artwork cache is UIKit-based.
final class ArtworkStore {
    static let shared = ArtworkStore()
    static let radio = ArtworkStore()
    func store(_ data: Data) -> String? { nil }
    func image(forKey key: String?) -> Any? { nil }
    func data(forKey key: String?) -> Data? { nil }
}
