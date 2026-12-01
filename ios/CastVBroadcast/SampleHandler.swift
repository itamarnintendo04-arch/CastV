import CoreMedia
import Foundation
import QuartzCore
import ReplayKit

/// Runs in its own process while the user broadcasts from Control Center or from the app.
/// Serves mirrored video + app audio to approved receivers on port 8090.
/// Hard memory limit for this process is ~50 MB, so frames are downscaled and only one
/// frame is encoded at a time.
class SampleHandler: RPBroadcastSampleHandler {
    private let serverQueue = DispatchQueue(label: "castv.mirror.server")
    private let encodeQueue = DispatchQueue(label: "castv.mirror.encode", qos: .userInteractive)
    private var server: MiniServer?
    private var encoder: FrameEncoder?
    private var settings = MirrorSettings()
    private var heartbeat: Timer?

    private let lock = NSLock()
    private var encoding = false
    private var lastFrameTime: CFTimeInterval = 0

    // Only read/written on serverQueue.
    private var targetId: String?
    private var targetCheckedAt = Date.distantPast

    override func broadcastStarted(withSetupInfo setupInfo: [String: NSObject]?) {
        settings = SharedStore.mirrorSettings
        encoder = FrameEncoder(maxSize: CGFloat(settings.maxSize), quality: settings.quality)

        let s = MiniServer(port: SharedStore.mirrorPort, queue: serverQueue)
        s.httpHandler = { _ in .status(404, "CastV mirror") }
        s.onText = { [weak self] ws, text in self?.handle(ws, text) }
        do {
            try s.start()
        } catch {
            finishBroadcastWithError(NSError(domain: "CastV", code: 1, userInfo: [
                NSLocalizedDescriptionKey: "לא ניתן להפעיל את שרת השיקוף. ודא שהאייפון מחובר ל-Wi-Fi.",
            ]))
            return
        }
        server = s

        SharedStore.broadcastHeartbeat = Date()
        DispatchQueue.main.async {
            self.heartbeat = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { _ in
                SharedStore.broadcastHeartbeat = Date()
            }
        }
    }

    override func broadcastFinished() {
        DispatchQueue.main.async { self.heartbeat?.invalidate() }
        serverQueue.sync {
            server?.sockets.values.forEach { $0.sendJSON(["type": "mirror", "active": false]) }
            server?.stop()
            server = nil
        }
        SharedStore.broadcastHeartbeat = nil
    }

    override func processSampleBuffer(_ sampleBuffer: CMSampleBuffer, with sampleBufferType: RPSampleBufferType) {
        switch sampleBufferType {
        case .video:
            handleVideo(sampleBuffer)
        case .audioApp:
            guard settings.audio, let packet = AudioPacketizer.packet(from: sampleBuffer) else { return }
            broadcast { $0.sendAudio(packet) }
        case .audioMic:
            break // microphone is not forwarded
        @unknown default:
            break
        }
    }

    private func handleVideo(_ sampleBuffer: CMSampleBuffer) {
        let now = CACurrentMediaTime()
        lock.lock()
        let busy = encoding || now - lastFrameTime < 1.0 / Double(max(1, settings.fps))
        if !busy {
            encoding = true
            lastFrameTime = now
        }
        lock.unlock()
        guard !busy, let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer), let encoder else {
            return
        }
        var orientation = CGImagePropertyOrientation.up
        if let raw = CMGetAttachment(sampleBuffer, key: RPVideoSampleOrientationKey as CFString, attachmentModeOut: nil) as? NSNumber,
           let o = CGImagePropertyOrientation(rawValue: raw.uint32Value) {
            orientation = o
        }
        encodeQueue.async {
            autoreleasepool {
                if let jpeg = encoder.encode(pixelBuffer, orientation: orientation) {
                    var packet = Data([Packet.video])
                    packet.append(jpeg)
                    self.broadcast { $0.sendFrame(packet) }
                }
            }
            self.lock.lock()
            self.encoding = false
            self.lock.unlock()
        }
    }

    /// Sends to the receiver selected in the app (or to every approved receiver if none is selected).
    private func broadcast(_ send: @escaping (WSConnection) -> Void) {
        serverQueue.async {
            guard let server = self.server else { return }
            if Date().timeIntervalSince(self.targetCheckedAt) > 2 {
                self.targetId = SharedStore.selectedDeviceId
                self.targetCheckedAt = Date()
            }
            let approved = server.sockets.values.filter { $0.approved }
            let targets = approved.filter { $0.deviceId == self.targetId }
            (targets.isEmpty ? approved : targets).forEach(send)
        }
    }

    private func handle(_ ws: WSConnection, _ text: String) {
        guard let data = text.data(using: .utf8),
              let msg = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return }
        switch msg["type"] as? String {
        case "hello":
            let id = msg["deviceId"] as? String ?? ""
            let token = msg["token"] as? String ?? ""
            // No UI here: only devices already approved in the app may connect.
            guard TrustStore.isValid(id: id, token: token) else {
                ws.sendJSON(["type": "auth", "status": "denied"])
                ws.close()
                return
            }
            ws.deviceId = id
            ws.approved = true
            // Show the mirror only on the selected receiver (or on everyone if it isn't connected).
            let selected = SharedStore.selectedDeviceId
            let selectedConnected = server?.sockets.values.contains { $0.approved && $0.deviceId == selected } ?? false
            if selected == nil || selected == id || !selectedConnected {
                ws.sendJSON(["type": "mirror", "active": true])
            }
        case "ping":
            ws.sendJSON(["type": "pong"])
        default:
            break
        }
    }
}
