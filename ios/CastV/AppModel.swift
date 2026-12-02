import Foundation
import SwiftUI
import UIKit

struct Receiver: Identifiable, Equatable {
    let id: String
    let name: String
    let address: String
    let approved: Bool
    let code: String
}

struct Playback: Equatable {
    var kind: String?
    var title: String?
    var playing = false
    var positionMs: Double = 0
    var durationMs: Double = 0
    var volume: Double = 1
    var muted = false
}

struct MediaItem: Identifiable, Equatable {
    let id: String
    let url: URL      // local copy inside the app's tmp folder
    let mime: String
    let name: String
    let isVideo: Bool
}

/// App state + the local server (port 8080) that browsers connect to.
/// Server work runs on `queue`; published state is updated on the main thread.
final class AppModel: ObservableObject {
    @Published private(set) var receivers: [Receiver] = []
    @Published private(set) var statuses: [String: Playback] = [:]
    @Published private(set) var trusted: [TrustedDevice] = TrustStore.all()
    @Published private(set) var items: [MediaItem] = []
    @Published private(set) var currentItemId: String?
    @Published private(set) var slideshowSeconds: Int?
    @Published private(set) var baseURL: String?
    @Published private(set) var isBroadcasting = false
    @Published var toast: String?
    @Published var targetId: String? {
        didSet { SharedStore.selectedDeviceId = targetId }
    }
    @Published var settings = SharedStore.mirrorSettings {
        didSet { SharedStore.mirrorSettings = settings }
    }

    var target: Receiver? { receivers.first { $0.id == targetId && $0.approved } }
    var playback: Playback {
        guard let id = targetId else { return Playback() }
        return statuses[id] ?? Playback(kind: isBroadcasting ? "mirror" : nil)
    }

    private let queue = DispatchQueue(label: "castv.server")
    private var server: MiniServer?
    private var mediaIndex: [String: MediaItem] = [:] // queue-confined copy for HTTP lookups
    private var slideshowTimer: Timer?
    private var pollTimer: Timer?
    private var nextId = 1
    /// A TV we just paired with by QR – select it as soon as it connects.
    private var preferredTargetId: String?

    private var backgroundTask: UIBackgroundTaskIdentifier = .invalid

    init() {
        startServer()
        // Keep the server alive briefly after switching apps, so receivers can join the
        // mirror (the extension verifies them through this server if needed).
        NotificationCenter.default.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [weak self] _ in
            guard let self, self.backgroundTask == .invalid else { return }
            self.backgroundTask = UIApplication.shared.beginBackgroundTask { [weak self] in self?.endBackgroundTask() }
        }
        NotificationCenter.default.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { [weak self] _ in
            self?.endBackgroundTask()
        }
        pollTimer = Timer.scheduledTimer(withTimeInterval: 1.5, repeats: true) { [weak self] _ in
            guard let self else { return }
            self.probeBroadcast()
            let url = NetworkInfo.localIPv4().map { "http://\($0):\(SharedStore.appPort)" }
            if url != self.baseURL { self.baseURL = url }
        }
        baseURL = NetworkInfo.localIPv4().map { "http://\($0):\(SharedStore.appPort)" }
    }

    private func endBackgroundTask() {
        if backgroundTask != .invalid {
            UIApplication.shared.endBackgroundTask(backgroundTask)
            backgroundTask = .invalid
        }
    }

    /// The extension's server answers on the mirror port only while broadcasting –
    /// works even when the App Group isn't shared.
    private func probeBroadcast() {
        guard let url = URL(string: "http://127.0.0.1:\(SharedStore.mirrorPort)/") else { return }
        URLSession.shared.dataTask(with: URLRequest(url: url, timeoutInterval: 1)) { [weak self] _, response, _ in
            let live = response != nil || SharedStore.isBroadcasting
            DispatchQueue.main.async {
                if self?.isBroadcasting != live { self?.isBroadcasting = live }
            }
        }.resume()
    }

    // MARK: - Server lifecycle

    func startServer() {
        queue.async {
            guard self.server == nil else { return }
            let s = MiniServer(port: SharedStore.appPort, queue: self.queue)
            s.httpHandler = { [weak self] req in self?.handleHTTP(req) ?? .status(404, "Not found") }
            s.onText = { [weak self] ws, text in self?.handleText(ws, text) }
            s.onClose = { [weak self] _ in self?.publish() }
            do {
                try s.start()
                self.server = s
            } catch {
                self.show("לא ניתן להפעיל את השרת המקומי")
            }
        }
    }

    // MARK: - Pairing (the "permission" step)

    func approve(_ id: String) {
        queue.async {
            guard let ws = self.socket(id) else { return }
            let token = TrustStore.approve(id: id, name: ws.name)
            ws.approved = true
            ws.sendJSON(["type": "auth", "status": "approved", "token": token, "mirrorPort": Int(SharedStore.mirrorPort)])
            self.publish()
        }
    }

    func deny(_ id: String) {
        queue.async {
            guard let ws = self.socket(id) else { return }
            ws.sendJSON(["type": "auth", "status": "denied"])
            ws.close()
            ws.deviceId = nil
            self.publish()
        }
    }

    func revoke(_ id: String) {
        TrustStore.revoke(id: id)
        queue.async {
            if let ws = self.socket(id) {
                ws.sendJSON(["type": "auth", "status": "revoked"])
                ws.close()
                ws.deviceId = nil
            }
            self.publish()
        }
    }

    // MARK: - QR pairing with the CastV TV app

    /// Handles `castv://pair?h=<ip>&p=<port>&id=<tvId>&n=<name>&c=<one-time code>`.
    /// Scanning the code proves the user can see the TV, so it is approved immediately.
    func pairWithTV(_ raw: String) {
        guard let comps = URLComponents(string: raw), comps.scheme == "castv", comps.host == "pair" else {
            return show("זה לא קוד של CastV TV")
        }
        var q: [String: String] = [:]
        comps.queryItems?.forEach { q[$0.name] = $0.value ?? "" }
        guard let host = q["h"], let port = q["p"], let id = q["id"], !id.isEmpty, let code = q["c"],
              let url = URL(string: "http://\(host):\(port)/connect") else { return show("קוד לא תקין") }
        guard let base = baseURL else { return show("האייפון לא מחובר ל-Wi-Fi") }
        let name = String((q["n"].flatMap { $0.isEmpty ? nil : $0 } ?? "טלוויזיה").prefix(40))

        let token = TrustStore.approve(id: id, name: name)
        var req = URLRequest(url: url, timeoutInterval: 6)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try? JSONSerialization.data(withJSONObject: [
            "phoneUrl": base, "token": token, "code": code, "phoneName": UIDevice.current.name,
        ])
        show("מתחבר ל-\(name)…")
        URLSession.shared.dataTask(with: req) { _, response, _ in
            let status = (response as? HTTPURLResponse)?.statusCode ?? -1
            DispatchQueue.main.async {
                if status == 200 {
                    self.preferredTargetId = id
                    self.trusted = TrustStore.all()
                    self.toast = "\(name) מחובר ✓"
                } else {
                    TrustStore.revoke(id: id)
                    self.trusted = TrustStore.all()
                    self.toast = status == 403 ? "הקוד בטלוויזיה התחלף – סרוק שוב"
                        : status == -1 ? "לא ניתן להגיע לטלוויזיה – ודא ששניהם באותה רשת"
                        : "הטלוויזיה סירבה לחיבור (\(status))"
                }
            }
        }.resume()
    }

    // MARK: - Media

    func addMedia(url: URL, isVideo: Bool, name: String) {
        let ext = url.pathExtension.lowercased()
        let mime: String
        switch ext {
        case "jpg", "jpeg": mime = "image/jpeg"
        case "png": mime = "image/png"
        case "gif": mime = "image/gif"
        case "mp4", "m4v": mime = "video/mp4"
        case "mov": mime = "video/quicktime"
        default: mime = isVideo ? "video/mp4" : "image/jpeg"
        }
        let item = MediaItem(id: "\(nextId)", url: url, mime: mime, name: name, isVideo: isVideo)
        nextId += 1
        items.append(item)
        queue.async { self.mediaIndex[item.id] = item }
    }

    func clearMedia() {
        stopSlideshow()
        items.forEach { try? FileManager.default.removeItem(at: $0.url) }
        items = []
        queue.async { self.mediaIndex = [:] }
    }

    func play(_ item: MediaItem) {
        guard let id = targetId, target != nil else { return show("בחר קודם מכשיר יעד בלשונית 'מכשירים'") }
        currentItemId = item.id
        queue.async {
            guard let token = TrustStore.token(for: id) else { return }
            self.socket(id)?.sendJSON([
                "type": "show",
                "kind": item.isVideo ? "video" : "image",
                "url": "/media/\(item.id).\(item.url.pathExtension)?t=\(token)",
                "title": item.name,
            ])
        }
    }

    func playLink(_ raw: String) {
        let link = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard link.hasPrefix("http://") || link.hasPrefix("https://") else { return show("כתובת לא תקינה") }
        guard targetId != nil else { return show("בחר קודם מכשיר יעד") }
        let ext = (URL(string: link)?.pathExtension ?? "").lowercased()
        let isImage = ["jpg", "jpeg", "png", "gif", "webp"].contains(ext)
        currentItemId = nil
        send(["type": "show", "kind": isImage ? "image" : "video", "url": link, "title": URL(string: link)?.lastPathComponent ?? link])
    }

    func next() { step(+1) }
    func previous() { step(-1) }

    private func step(_ delta: Int, imagesOnly: Bool = false) {
        let list = items.filter { !imagesOnly || !$0.isVideo }
        guard !list.isEmpty else { return show("הוסף תמונות או סרטונים בלשונית 'מדיה'") }
        let idx = list.firstIndex { $0.id == currentItemId } ?? -1
        play(list[idx < 0 ? 0 : (idx + delta + list.count) % list.count])
    }

    func startSlideshow(seconds: Int) {
        guard items.contains(where: { !$0.isVideo }) else { return show("אין תמונות למצגת") }
        stopSlideshow()
        slideshowSeconds = seconds
        step(+1, imagesOnly: true)
        slideshowTimer = Timer.scheduledTimer(withTimeInterval: TimeInterval(seconds), repeats: true) { [weak self] _ in
            self?.step(+1, imagesOnly: true)
        }
    }

    func stopSlideshow() {
        slideshowTimer?.invalidate()
        slideshowTimer = nil
        slideshowSeconds = nil
    }

    // MARK: - Remote control

    func control(_ action: String, _ value: Double? = nil) {
        var msg: [String: Any] = ["type": "control", "action": action]
        if let value { msg["value"] = value }
        send(msg)
    }

    func stopAll() {
        stopSlideshow()
        currentItemId = nil
        send(["type": "idle"])
    }

    private func send(_ msg: [String: Any]) {
        guard let id = targetId else { return show("לא נבחר מכשיר") }
        queue.async { self.socket(id)?.sendJSON(msg) }
    }

    // MARK: - Server internals (on queue)

    private func socket(_ id: String) -> WSConnection? {
        server?.sockets.values.first { $0.deviceId == id }
    }

    private func handleText(_ ws: WSConnection, _ text: String) {
        guard let data = text.data(using: .utf8),
              let msg = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return }
        switch msg["type"] as? String {
        case "hello":
            let id = String((msg["deviceId"] as? String ?? "").prefix(64))
            guard !id.isEmpty else { return }
            server?.sockets.values.filter { $0 !== ws && $0.deviceId == id }.forEach {
                $0.deviceId = nil
                $0.close()
            }
            ws.deviceId = id
            let name = (msg["name"] as? String ?? "").trimmingCharacters(in: .whitespaces)
            ws.name = name.isEmpty ? "מכשיר" : String(name.prefix(40))
            let token = msg["token"] as? String ?? ""
            if TrustStore.isValid(id: id, token: token) {
                ws.approved = true
                ws.sendJSON(["type": "auth", "status": "approved", "token": token, "mirrorPort": Int(SharedStore.mirrorPort)])
            } else {
                ws.approved = false
                ws.code = TrustStore.randomCode()
                ws.sendJSON(["type": "auth", "status": "pending", "code": ws.code])
            }
            publish()
        case "status":
            guard let id = ws.deviceId, ws.approved else { return }
            let mode = msg["mode"] as? String
            let p = Playback(
                kind: mode == "idle" ? nil : mode,
                title: (msg["title"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                playing: msg["playing"] as? Bool ?? false,
                positionMs: (msg["position"] as? NSNumber)?.doubleValue ?? 0,
                durationMs: (msg["duration"] as? NSNumber)?.doubleValue ?? 0,
                volume: (msg["volume"] as? NSNumber)?.doubleValue ?? 1,
                muted: msg["muted"] as? Bool ?? false
            )
            DispatchQueue.main.async { self.statuses[id] = p }
        case "ping":
            ws.sendJSON(["type": "pong"])
        default:
            break
        }
    }

    private func handleHTTP(_ req: HTTPRequest) -> HTTPBody {
        if req.path == "/" || req.path == "/index.html" {
            guard let url = Bundle.main.url(forResource: "index", withExtension: "html", subdirectory: "receiver"),
                  let data = try? Data(contentsOf: url) else { return .status(404, "Receiver page missing") }
            return .data(data, contentType: "text/html; charset=utf-8")
        }
        if req.path == "/verify" {
            // Used by the broadcast extension when it can't read the shared trust store.
            let ok = TrustStore.isValid(id: req.query["id"] ?? "", token: req.query["t"] ?? "")
            return ok ? .status(200, "ok") : .status(403, "denied")
        }
        if req.path.hasPrefix("/media/") {
            guard TrustStore.isTokenValid(req.query["t"] ?? "") else { return .status(403, "Forbidden") }
            let id = String(req.path.dropFirst("/media/".count).split(separator: ".").first ?? "")
            guard let item = mediaIndex[id] else { return .status(404, "Not found") }
            return .file(item.url, contentType: item.mime)
        }
        return .status(404, "Not found")
    }

    private func publish() {
        let list = (server?.sockets.values.compactMap { ws -> Receiver? in
            guard let id = ws.deviceId else { return nil }
            return Receiver(id: id, name: ws.name, address: ws.remoteAddress, approved: ws.approved, code: ws.code)
        } ?? []).sorted { $0.name < $1.name }
        let trusted = TrustStore.all()
        DispatchQueue.main.async {
            self.receivers = list
            self.trusted = trusted
            self.statuses = self.statuses.filter { key, _ in list.contains { $0.id == key } }
            if let t = self.targetId, !list.contains(where: { $0.id == t && $0.approved }) {
                // keep the selection so the broadcast extension still knows the target
                if !trusted.contains(where: { $0.id == t }) { self.targetId = nil }
            }
            if let pid = self.preferredTargetId, list.contains(where: { $0.id == pid && $0.approved }) {
                self.targetId = pid
                self.preferredTargetId = nil
            }
            if self.targetId == nil || !list.contains(where: { $0.id == self.targetId && $0.approved }),
               let first = list.first(where: { $0.approved }) {
                self.targetId = first.id
            }
        }
    }

    private func show(_ message: String) {
        DispatchQueue.main.async { self.toast = message }
    }
}
