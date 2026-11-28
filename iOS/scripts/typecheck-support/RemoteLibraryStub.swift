import Foundation
import Combine

/// Stand-in for AppState's macOS-side type-check. The real RemoteLibrary uses
/// iOS Security/FileProtection APIs and is validated by the iOS build.
@MainActor
final class RemoteLibrary: ObservableObject {
    var authorizationHeaders: [String: String] { [:] }
    var onDisconnected: (() -> Void)?
    func restore() async {}
}
