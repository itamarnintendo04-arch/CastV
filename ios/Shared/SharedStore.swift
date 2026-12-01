import Foundation

/// State shared between the app and the broadcast extension through an App Group.
enum SharedStore {
    static let appGroup = "group.com.castv.app"
    static let appPort: UInt16 = 8080
    static let mirrorPort: UInt16 = 8090

    static var defaults: UserDefaults { UserDefaults(suiteName: appGroup) ?? .standard }

    /// The receiver the user picked in the app; the extension mirrors only to it (nil = all approved).
    static var selectedDeviceId: String? {
        get { defaults.string(forKey: "selectedDeviceId") }
        set { defaults.set(newValue, forKey: "selectedDeviceId") }
    }

    static var mirrorSettings: MirrorSettings {
        get {
            guard let data = defaults.data(forKey: "mirrorSettings"),
                  let s = try? JSONDecoder().decode(MirrorSettings.self, from: data) else { return MirrorSettings() }
            return s
        }
        set { defaults.set(try? JSONEncoder().encode(newValue), forKey: "mirrorSettings") }
    }

    /// Heartbeat written by the extension while broadcasting.
    static var broadcastHeartbeat: Date? {
        get { defaults.object(forKey: "broadcastHeartbeat") as? Date }
        set { defaults.set(newValue, forKey: "broadcastHeartbeat") }
    }

    static var isBroadcasting: Bool {
        guard let beat = broadcastHeartbeat else { return false }
        return Date().timeIntervalSince(beat) < 4
    }
}

struct MirrorSettings: Codable, Equatable {
    var maxSize: Int = 1280   // longest edge in pixels
    var fps: Int = 15
    var quality: Double = 0.6 // JPEG quality 0…1
    var audio: Bool = true
}

/// Binary packet types – identical to the Android app (see receiver/index.html).
enum Packet {
    static let video: UInt8 = 1
    static let audio: UInt8 = 2
}
