import Foundation

/// Finds the App Group actually granted to this signed build.
/// Sideloading tools (Sideloadly, AltStore…) re-sign the app and rename the group,
/// so the hard-coded id may not exist at runtime. The real one is read from the
/// embedded provisioning profile and verified with the file system.
enum AppGroup {
    static let defaultIdentifier = "group.com.castv.app"

    static let identifier: String = {
        let candidates = [fromProvisioningProfile(), defaultIdentifier].compactMap { $0 }
        return candidates.first(where: isUsable) ?? candidates[0]
    }()

    /// False when the app and the broadcast extension cannot share data.
    static var isAvailable: Bool { isUsable(identifier) }

    private static func isUsable(_ id: String) -> Bool {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: id) != nil
    }

    private static func fromProvisioningProfile() -> String? {
        guard let url = Bundle.main.url(forResource: "embedded", withExtension: "mobileprovision"),
              let data = try? Data(contentsOf: url),
              let start = data.range(of: Data("<?xml".utf8)),
              let end = data.range(of: Data("</plist>".utf8)),
              start.lowerBound < end.upperBound,
              let plist = try? PropertyListSerialization.propertyList(
                  from: data.subdata(in: start.lowerBound..<end.upperBound), format: nil) as? [String: Any],
              let entitlements = plist["Entitlements"] as? [String: Any],
              let groups = entitlements["com.apple.security.application-groups"] as? [String],
              !groups.isEmpty
        else { return nil }
        return groups.first { $0.lowercased().contains("castv") } ?? groups.first
    }
}
