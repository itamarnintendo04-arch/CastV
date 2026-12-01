import Foundation
import Security

struct TrustedDevice: Codable, Identifiable, Equatable {
    let id: String
    var name: String
    let token: String
}

/// Devices the user explicitly approved. Stored in the App Group so the broadcast
/// extension can validate receivers without any UI of its own.
enum TrustStore {
    private static let key = "trustedDevices"

    static func all() -> [TrustedDevice] {
        guard let data = SharedStore.defaults.data(forKey: key),
              let list = try? JSONDecoder().decode([TrustedDevice].self, from: data) else { return [] }
        return list
    }

    private static func save(_ list: [TrustedDevice]) {
        SharedStore.defaults.set(try? JSONEncoder().encode(list), forKey: key)
    }

    static func isValid(id: String, token: String) -> Bool {
        !token.isEmpty && all().contains { $0.id == id && $0.token == token }
    }

    static func isTokenValid(_ token: String) -> Bool {
        !token.isEmpty && all().contains { $0.token == token }
    }

    static func token(for id: String) -> String? { all().first { $0.id == id }?.token }

    @discardableResult
    static func approve(id: String, name: String) -> String {
        let token = randomToken()
        save(all().filter { $0.id != id } + [TrustedDevice(id: id, name: name, token: token)])
        return token
    }

    static func revoke(id: String) { save(all().filter { $0.id != id }) }

    static func randomToken() -> String {
        var bytes = [UInt8](repeating: 0, count: 16)
        _ = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
        return bytes.map { String(format: "%02x", $0) }.joined()
    }

    static func randomCode() -> String { String(format: "%04d", Int.random(in: 0..<10000)) }
}
