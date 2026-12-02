import CryptoKit
import Foundation
import Network

struct HTTPRequest {
    let method: String
    let path: String
    let query: [String: String]
    let headers: [String: String] // lower-cased keys
}

enum HTTPBody {
    case data(Data, contentType: String)
    case file(URL, contentType: String)
    case status(Int, String)
}

/// A small HTTP/1.1 + WebSocket server on Network.framework. Used by the app (port 8080:
/// receiver page, media, control channel) and by the broadcast extension (port 8090: mirroring).
/// Every callback and every piece of mutable state lives on `queue`.
final class MiniServer {
    let port: UInt16
    let queue: DispatchQueue
    private var listener: NWListener?
    private(set) var sockets: [ObjectIdentifier: WSConnection] = [:]

    var httpHandler: ((HTTPRequest) -> HTTPBody)?
    var onText: ((WSConnection, String) -> Void)?
    var onClose: ((WSConnection) -> Void)?
    var onListenerFailed: ((NWError) -> Void)?

    init(port: UInt16, queue: DispatchQueue) {
        self.port = port
        self.queue = queue
    }

    func start() throws {
        let params = NWParameters.tcp
        params.allowLocalEndpointReuse = true
        guard let p = NWEndpoint.Port(rawValue: port) else { throw URLError(.badURL) }
        let l = try NWListener(using: params, on: p)
        l.newConnectionHandler = { [weak self] c in self?.accept(c) }
        l.stateUpdateHandler = { [weak self] state in
            if case let .failed(error) = state { self?.onListenerFailed?(error) }
        }
        l.start(queue: queue)
        listener = l
    }

    /// Call on `queue`.
    func stop() {
        listener?.cancel()
        listener = nil
        sockets.values.forEach { $0.closeNow() }
        sockets.removeAll()
    }

    // MARK: - HTTP

    private func accept(_ c: NWConnection) {
        c.start(queue: queue)
        readHead(c, buffer: Data())
    }

    private func readHead(_ c: NWConnection, buffer: Data) {
        c.receive(minimumIncompleteLength: 1, maximumLength: 16384) { [weak self] data, _, complete, error in
            guard let self else { return }
            var buf = buffer
            if let data { buf.append(data) }
            if let r = buf.range(of: Data("\r\n\r\n".utf8)) {
                let head = String(decoding: buf[buf.startIndex..<r.lowerBound], as: UTF8.self)
                self.handle(c, head: head, leftover: Data(buf[r.upperBound...]))
            } else if error != nil || complete || buf.count > 65536 {
                c.cancel()
            } else {
                self.readHead(c, buffer: buf)
            }
        }
    }

    private func handle(_ c: NWConnection, head: String, leftover: Data) {
        let lines = head.components(separatedBy: "\r\n")
        let parts = lines.first?.split(separator: " ") ?? []
        guard parts.count >= 2 else { c.cancel(); return }
        var headers: [String: String] = [:]
        for line in lines.dropFirst() {
            guard let i = line.firstIndex(of: ":") else { continue }
            headers[line[..<i].trimmingCharacters(in: .whitespaces).lowercased()] =
                line[line.index(after: i)...].trimmingCharacters(in: .whitespaces)
        }
        let target = String(parts[1])
        let comps = URLComponents(string: target)
        var query: [String: String] = [:]
        comps?.queryItems?.forEach { query[$0.name] = $0.value ?? "" }
        let req = HTTPRequest(method: String(parts[0]), path: comps?.path ?? target, query: query, headers: headers)

        if headers["upgrade"]?.lowercased() == "websocket", let key = headers["sec-websocket-key"] {
            upgrade(c, key: key, leftover: leftover)
            return
        }
        switch httpHandler?(req) ?? .status(404, "Not found") {
        case let .status(code, text):
            finish(c, code: code, headers: ["Content-Type": "text/plain; charset=utf-8"], body: Data(text.utf8), head: req.method == "HEAD")
        case let .data(data, type):
            finish(c, code: 200, headers: ["Content-Type": type, "Cache-Control": "no-cache"], body: data, head: req.method == "HEAD")
        case let .file(url, type):
            serveFile(c, req: req, url: url, type: type)
        }
    }

    private static func reason(_ code: Int) -> String {
        switch code {
        case 200: return "OK"
        case 206: return "Partial Content"
        case 403: return "Forbidden"
        case 404: return "Not Found"
        case 416: return "Range Not Satisfiable"
        default: return "Error"
        }
    }

    private func headData(_ code: Int, _ headers: [String: String]) -> Data {
        var s = "HTTP/1.1 \(code) \(Self.reason(code))\r\nConnection: close\r\nAccess-Control-Allow-Origin: *\r\n"
        for (k, v) in headers { s += "\(k): \(v)\r\n" }
        return Data((s + "\r\n").utf8)
    }

    private func finish(_ c: NWConnection, code: Int, headers: [String: String], body: Data, head: Bool) {
        var h = headers
        h["Content-Length"] = "\(body.count)"
        var out = headData(code, h)
        if !head { out.append(body) }
        c.send(content: out, contentContext: .finalMessage, isComplete: true, completion: .contentProcessed { _ in c.cancel() })
    }

    /// Streams a file in 256 KB chunks with HTTP Range support (needed for video seeking).
    private func serveFile(_ c: NWConnection, req: HTTPRequest, url: URL, type: String) {
        guard let fh = try? FileHandle(forReadingFrom: url),
              let size = (try? FileManager.default.attributesOfItem(atPath: url.path)[.size] as? NSNumber)?.int64Value,
              size > 0
        else {
            finish(c, code: 404, headers: [:], body: Data("Not found".utf8), head: false)
            return
        }
        var start: Int64 = 0
        var end: Int64 = size - 1
        var code = 200
        if let range = req.headers["range"], range.hasPrefix("bytes=") {
            let spec = range.dropFirst(6).split(separator: ",").first.map(String.init) ?? ""
            let se = spec.split(separator: "-", omittingEmptySubsequences: false).map(String.init)
            if se.count == 2 {
                if se[0].isEmpty {
                    start = max(0, size - (Int64(se[1]) ?? 0))
                } else {
                    start = Int64(se[0]) ?? 0
                    if let e = Int64(se[1]) { end = min(e, size - 1) }
                }
                code = 206
            }
        }
        if start >= size || start > end {
            try? fh.close()
            finish(c, code: 416, headers: ["Content-Range": "bytes */\(size)"], body: Data(), head: false)
            return
        }
        var headers = ["Content-Type": type, "Accept-Ranges": "bytes", "Content-Length": "\(end - start + 1)"]
        if code == 206 { headers["Content-Range"] = "bytes \(start)-\(end)/\(size)" }
        c.send(content: headData(code, headers), completion: .contentProcessed { _ in })
        if req.method == "HEAD" {
            try? fh.close()
            c.send(content: nil, contentContext: .finalMessage, isComplete: true, completion: .contentProcessed { _ in c.cancel() })
            return
        }
        try? fh.seek(toOffset: UInt64(start))
        pump(c, fh, remaining: end - start + 1)
    }

    private func pump(_ c: NWConnection, _ fh: FileHandle, remaining: Int64) {
        let chunk = remaining > 0 ? fh.readData(ofLength: Int(min(remaining, 256 * 1024))) : Data()
        if chunk.isEmpty {
            try? fh.close()
            c.send(content: nil, contentContext: .finalMessage, isComplete: true, completion: .contentProcessed { _ in c.cancel() })
            return
        }
        c.send(content: chunk, completion: .contentProcessed { [weak self] error in
            if error != nil {
                try? fh.close()
                c.cancel()
                return
            }
            self?.pump(c, fh, remaining: remaining - Int64(chunk.count))
        })
    }

    // MARK: - WebSocket

    private func upgrade(_ c: NWConnection, key: String, leftover: Data) {
        let digest = Insecure.SHA1.hash(data: Data((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").utf8))
        let accept = Data(digest).base64EncodedString()
        let resp = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: \(accept)\r\n\r\n"
        let ws = WSConnection(connection: c, queue: queue)
        ws.onText = { [weak self] s, text in self?.onText?(s, text) }
        ws.onClose = { [weak self] s in
            self?.sockets.removeValue(forKey: ObjectIdentifier(s))
            self?.onClose?(s)
        }
        sockets[ObjectIdentifier(ws)] = ws
        c.send(content: Data(resp.utf8), completion: .contentProcessed { _ in })
        ws.start(initial: leftover)
    }
}

/// One WebSocket client. All methods may be called from any thread; work hops to `queue`.
final class WSConnection {
    let connection: NWConnection
    private let queue: DispatchQueue

    // Session data – touch only on `queue`.
    var deviceId: String?
    var name = "מכשיר"
    var approved = false
    var code = ""

    var onText: ((WSConnection, String) -> Void)?
    var onClose: ((WSConnection) -> Void)?

    private var buffer = Data()
    private var closed = false
    private var framesInFlight = 0
    private var audioInFlight = 0

    init(connection: NWConnection, queue: DispatchQueue) {
        self.connection = connection
        self.queue = queue
    }

    var remoteAddress: String {
        if case let .hostPort(host, _) = connection.endpoint {
            return "\(host)".components(separatedBy: "%").first ?? ""
        }
        return ""
    }

    fileprivate func start(initial: Data) {
        connection.stateUpdateHandler = { [weak self] state in
            switch state {
            case .failed, .cancelled: self?.finish()
            default: break
            }
        }
        buffer = initial
        parse()
        receive()
    }

    private func receive() {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 65536) { [weak self] data, _, complete, error in
            guard let self else { return }
            if let data, !data.isEmpty {
                self.buffer.append(data)
                self.parse()
            }
            if complete || error != nil {
                self.finish()
            } else if !self.closed {
                self.receive()
            }
        }
    }

    private func parse() {
        while !closed {
            let b = [UInt8](buffer.prefix(14))
            guard b.count >= 2 else { return }
            let opcode = b[0] & 0x0F
            let masked = b[1] & 0x80 != 0
            var len = UInt64(b[1] & 0x7F)
            var idx = 2
            if len == 126 {
                guard b.count >= 4 else { return }
                len = UInt64(b[2]) << 8 | UInt64(b[3])
                idx = 4
            } else if len == 127 {
                guard b.count >= 10 else { return }
                len = 0
                for i in 2..<10 { len = len << 8 | UInt64(b[i]) }
                idx = 10
            }
            guard len < 8_000_000 else { finish(); return }
            let maskLen = masked ? 4 : 0
            let total = idx + maskLen + Int(len)
            guard buffer.count >= total else { return }
            let bytes = [UInt8](buffer.prefix(total))
            buffer = Data(buffer.dropFirst(total))
            var payload = Array(bytes[(idx + maskLen)...])
            if masked {
                let m = Array(bytes[idx..<(idx + 4)])
                for i in payload.indices { payload[i] ^= m[i & 3] }
            }
            switch opcode {
            case 0x1: onText?(self, String(decoding: payload, as: UTF8.self))
            case 0x8: write(Self.frame(0x8, Data()), completion: nil); finish(); return
            case 0x9: write(Self.frame(0xA, Data(payload)), completion: nil)
            default: break
            }
        }
    }

    func sendText(_ text: String) {
        queue.async { self.write(Self.frame(0x1, Data(text.utf8)), completion: nil) }
    }

    func sendJSON(_ object: [String: Any]) {
        guard let data = try? JSONSerialization.data(withJSONObject: object),
              let text = String(data: data, encoding: .utf8) else { return }
        sendText(text)
    }

    /// Video frames are dropped while the previous one is still in flight (keeps latency low).
    func sendFrame(_ data: Data) {
        queue.async {
            guard !self.closed, self.framesInFlight == 0 else { return }
            self.framesInFlight += 1
            self.write(Self.frame(0x2, data)) { self.framesInFlight -= 1 }
        }
    }

    /// Audio is queued unless the link falls ~0.5 s behind.
    func sendAudio(_ data: Data) {
        queue.async {
            guard !self.closed, self.audioInFlight < 12 else { return }
            self.audioInFlight += 1
            self.write(Self.frame(0x2, data)) { self.audioInFlight -= 1 }
        }
    }

    func close() {
        queue.async { self.closeNow() }
    }

    /// Call on `queue`.
    func closeNow() {
        guard !closed else { return }
        write(Self.frame(0x8, Data()), completion: nil)
        finish()
    }

    private func write(_ data: Data, completion: (() -> Void)?) {
        guard !closed else { completion?(); return }
        connection.send(content: data, completion: .contentProcessed { [weak self] error in
            completion?()
            if error != nil { self?.finish() }
        })
    }

    private func finish() {
        guard !closed else { return }
        closed = true
        connection.cancel()
        onClose?(self)
    }

    private static func frame(_ opcode: UInt8, _ payload: Data) -> Data {
        var d = Data([0x80 | opcode])
        let n = payload.count
        if n < 126 {
            d.append(UInt8(n))
        } else if n < 65536 {
            d.append(126)
            d.append(UInt8(n >> 8))
            d.append(UInt8(n & 0xFF))
        } else {
            d.append(127)
            for i in (0..<8).reversed() { d.append(UInt8((UInt64(n) >> UInt64(i * 8)) & 0xFF)) }
        }
        d.append(payload)
        return d
    }
}
