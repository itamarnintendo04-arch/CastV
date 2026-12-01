import Foundation

enum NetworkInfo {
    /// LAN IPv4 of this device: Wi-Fi (en0) first, then Personal Hotspot (bridge*).
    static func localIPv4() -> String? {
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let first = ifaddr else { return nil }
        defer { freeifaddrs(ifaddr) }
        var found: [(String, String)] = []
        for ptr in sequence(first: first, next: { $0.pointee.ifa_next }) {
            let flags = Int32(ptr.pointee.ifa_flags)
            guard let sa = ptr.pointee.ifa_addr, sa.pointee.sa_family == UInt8(AF_INET),
                  flags & IFF_UP != 0, flags & IFF_LOOPBACK == 0 else { continue }
            var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            if getnameinfo(sa, socklen_t(sa.pointee.sa_len), &host, socklen_t(host.count), nil, 0, NI_NUMERICHOST) == 0 {
                found.append((String(cString: ptr.pointee.ifa_name), String(cString: host)))
            }
        }
        return found.first { $0.0 == "en0" }?.1
            ?? found.first { $0.0.hasPrefix("bridge") }?.1
            ?? found.first { $0.0.hasPrefix("en") }?.1
    }
}
