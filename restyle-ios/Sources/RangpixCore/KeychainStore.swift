import Foundation
#if canImport(Security)
import Security
#endif

/// Persistent install device ID and session bearer token storage.
/// Uses iOS Keychain when Security framework is available; falls back to in-memory/UserDefaults for tests.
public final class KeychainStore: @unchecked Sendable {
    private let service: String
    private let defaults: UserDefaults
    private let deviceIdKey = "rangpix.device_id"
    private let tokenKey = "rangpix.session_token"

    public init(service: String = "com.appjs.restyle", defaults: UserDefaults = .standard) {
        self.service = service
        self.defaults = defaults
    }

    public var deviceId: String {
        if let existing = defaults.string(forKey: deviceIdKey), !existing.isEmpty {
            return existing
        }
        let fresh = UUID().uuidString.lowercased()
        defaults.set(fresh, forKey: deviceIdKey)
        return fresh
    }

    public var sessionToken: String? {
        get {
            #if canImport(Security) && os(iOS)
            return readKeychain(account: tokenKey)
            #else
            return defaults.string(forKey: tokenKey)
            #endif
        }
        set {
            #if canImport(Security) && os(iOS)
            if let value = newValue {
                saveKeychain(account: tokenKey, value: value)
            } else {
                deleteKeychain(account: tokenKey)
            }
            #else
            if let value = newValue {
                defaults.set(value, forKey: tokenKey)
            } else {
                defaults.removeObject(forKey: tokenKey)
            }
            #endif
        }
    }

    #if canImport(Security) && os(iOS)
    private func saveKeychain(account: String, value: String) {
        let data = Data(value.utf8)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(query as CFDictionary)
        var item = query
        item[kSecValueData as String] = data
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(item as CFDictionary, nil)
    }

    private func readKeychain(account: String) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var out: AnyObject?
        guard SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess,
              let data = out as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    private func deleteKeychain(account: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(query as CFDictionary)
    }
    #endif
}
