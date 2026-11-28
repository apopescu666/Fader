import Foundation
import Security
import FaderCore

struct RemoteCredentials: Codable, Sendable {
    var url: String
    var username: String
    var password: String
}

/// Stores WebDAV credentials in the iOS Keychain. On unsigned simulator builds
/// (where Keychain access can be unavailable) it falls back to an app-sandbox
/// file protected with iOS file protection and excluded from backups, matching
/// Android's private-preferences approach without leaving credentials in
/// UserDefaults or logs.
final class RemoteCredentialStore {
    private let service = "com.fader.player.ios.webdav"
    private let account = "default"
    private let fallbackURL = FaderStorage.directory.appendingPathComponent("RemoteCredentials.protected")

    func load() -> RemoteCredentials? {
        var query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var result: CFTypeRef?
        if SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
           let data = result as? Data,
           let credentials = try? JSONDecoder().decode(RemoteCredentials.self, from: data) {
            return credentials
        }
        guard let data = try? Data(contentsOf: fallbackURL) else { return nil }
        return try? JSONDecoder().decode(RemoteCredentials.self, from: data)
    }

    @discardableResult
    func save(_ credentials: RemoteCredentials) -> Bool {
        guard let data = try? JSONEncoder().encode(credentials) else { return false }
        clearKeychain()
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlock,
        ]
        if SecItemAdd(query as CFDictionary, nil) == errSecSuccess {
            try? FileManager.default.removeItem(at: fallbackURL)
            return true
        }
        // Sandbox fallback for unsigned simulator builds.
        do {
            try FaderFiles.atomicWrite(data, to: fallbackURL)
            try? FileManager.default.setAttributes(
                [.protectionKey: FileProtectionType.complete],
                ofItemAtPath: fallbackURL.path
            )
            var url = fallbackURL
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try? url.setResourceValues(values)
            return true
        } catch {
            return false
        }
    }

    func clear() {
        clearKeychain()
        try? FileManager.default.removeItem(at: fallbackURL)
    }

    private func clearKeychain() {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(query as CFDictionary)
    }
}
