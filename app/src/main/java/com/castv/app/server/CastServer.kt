package com.castv.app.server

import android.content.Context
import android.util.Log
import com.castv.app.media.MediaLibrary
import com.castv.app.model.MediaItem
import com.castv.app.model.Playback
import com.castv.app.model.ReceiverInfo
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoWSD
import fi.iki.elonen.NanoWSD.WebSocketFrame
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Local HTTP + WebSocket server.
 *
 *  - `GET /`             → the receiver web page (open it on a TV browser / computer).
 *  - `WS  /ws`           → control channel + mirrored screen frames (binary JPEG).
 *  - `GET /media/{id}`   → streams a gallery item, with HTTP Range support for video seeking.
 *
 * Every receiver must be approved on the phone before it gets anything; approval issues a
 * token that is required for media URLs and for automatic reconnects.
 */
class CastServer(
    private val context: Context,
    private val trust: TrustStore,
    private val library: MediaLibrary,
) {
    private val sockets = ConcurrentHashMap<String, ReceiverSocket>()

    private val _receivers = MutableStateFlow<List<ReceiverInfo>>(emptyList())
    val receivers: StateFlow<List<ReceiverInfo>> = _receivers.asStateFlow()

    private val _statuses = MutableStateFlow<Map<String, Playback>>(emptyMap())
    val statuses: StateFlow<Map<String, Playback>> = _statuses.asStateFlow()

    private val _port = MutableStateFlow<Int?>(null)
    val port: StateFlow<Int?> = _port.asStateFlow()

    /** Token embedded in media URLs handed to Google Cast devices (they can't do the pairing flow). */
    val castToken: String = TrustStore.randomToken()

    private var http: Http? = null

    @Synchronized
    fun start() {
        if (http != null) return
        for (p in 8080..8090) {
            try {
                val h = Http(p)
                h.start(SOCKET_TIMEOUT_MS, false)
                http = h
                _port.value = p
                Log.i(TAG, "Server listening on $p")
                return
            } catch (e: IOException) {
                Log.w(TAG, "Port $p unavailable: ${e.message}")
            }
        }
    }

    @Synchronized
    fun stop() {
        sockets.values.forEach { it.closeQuietly() }
        sockets.clear()
        http?.stop()
        http = null
        _port.value = null
        publish()
    }

    fun baseUrl(): String? {
        val p = _port.value ?: return null
        val ip = NetworkUtils.localIpAddress() ?: return null
        return "http://$ip:$p"
    }

    fun castMediaUrl(item: MediaItem): String? =
        baseUrl()?.let { "$it/media/${item.id}.${item.extension}?t=$castToken" }

    // ---- pairing -------------------------------------------------------------------------

    fun approve(deviceId: String) {
        val s = sockets[deviceId] ?: return
        val token = trust.approve(deviceId, s.name)
        s.approved = true
        s.sendJson(JSONObject().put("type", "auth").put("status", "approved").put("token", token))
        publish()
    }

    fun deny(deviceId: String) {
        val s = sockets.remove(deviceId) ?: return
        s.sendJson(JSONObject().put("type", "auth").put("status", "denied"))
        s.closeQuietly()
        publish()
    }

    fun revoke(deviceId: String) {
        trust.revoke(deviceId)
        sockets.remove(deviceId)?.let {
            it.sendJson(JSONObject().put("type", "auth").put("status", "revoked"))
            it.closeQuietly()
        }
        publish()
    }

    // ---- sending -------------------------------------------------------------------------

    fun send(deviceId: String, json: JSONObject): Boolean {
        val s = sockets[deviceId]?.takeIf { it.approved } ?: return false
        s.sendJson(json)
        return true
    }

    fun showMedia(deviceId: String, item: MediaItem): Boolean {
        val token = trust.tokenFor(deviceId) ?: return false
        return send(
            deviceId,
            JSONObject()
                .put("type", "show")
                .put("kind", if (item.isVideo) "video" else "image")
                .put("url", "/media/${item.id}.${item.extension}?t=$token")
                .put("title", item.name),
        )
    }

    fun sendFrame(deviceId: String, jpeg: ByteArray) {
        sockets[deviceId]?.takeIf { it.approved }?.sendFrame(jpeg)
    }

    fun sendAudio(deviceId: String, packet: ByteArray) {
        sockets[deviceId]?.takeIf { it.approved }?.sendAudio(packet)
    }

    // ---- internals -----------------------------------------------------------------------

    private fun publish() {
        _receivers.value = sockets.values
            .filter { it.deviceId != null }
            .map { ReceiverInfo(it.deviceId!!, it.name, it.address, it.approved, it.code) }
            .sortedBy { it.name }
        _statuses.update { map -> map.filterKeys { sockets.containsKey(it) } }
    }

    private fun handleMessage(socket: ReceiverSocket, o: JSONObject) {
        when (o.optString("type")) {
            "hello" -> {
                val id = o.optString("deviceId").take(64)
                if (id.isBlank()) return
                socket.deviceId = id
                socket.name = o.optString("name").trim().take(40).ifBlank { "מכשיר" }
                sockets.put(id, socket)?.takeIf { it !== socket }?.closeQuietly()
                val token = o.optString("token")
                if (token.isNotEmpty() && trust.isValid(id, token)) {
                    socket.approved = true
                    socket.sendJson(JSONObject().put("type", "auth").put("status", "approved").put("token", token))
                } else {
                    socket.approved = false
                    socket.code = TrustStore.randomCode()
                    socket.sendJson(JSONObject().put("type", "auth").put("status", "pending").put("code", socket.code))
                }
                publish()
            }

            "status" -> {
                val id = socket.deviceId ?: return
                if (!socket.approved) return
                val p = Playback(
                    kind = o.optString("mode").takeIf { it.isNotEmpty() && it != "idle" },
                    title = o.optString("title").takeIf { it.isNotEmpty() },
                    playing = o.optBoolean("playing"),
                    positionMs = o.optLong("position"),
                    durationMs = o.optLong("duration"),
                    volume = o.optDouble("volume", 1.0).toFloat(),
                    muted = o.optBoolean("muted"),
                )
                _statuses.update { it + (id to p) }
            }

            "ping" -> socket.sendJson(JSONObject().put("type", "pong"))
        }
    }

    private fun detach(socket: ReceiverSocket) {
        val id = socket.deviceId ?: return
        if (sockets.remove(id, socket)) publish()
    }

    private fun handleHttp(session: IHTTPSession): Response {
        val uri = session.uri ?: "/"
        return when {
            uri == "/" || uri == "/index.html" -> serveAsset("receiver/index.html", "text/html; charset=utf-8")
            uri.startsWith("/media/") -> serveMedia(session, uri.removePrefix("/media/").substringBefore('.'))
            else -> notFound()
        }
    }

    private fun serveAsset(path: String, mime: String): Response = try {
        val bytes = context.assets.open(path).use { it.readBytes() }
        NanoHTTPD.newFixedLengthResponse(Response.Status.OK, mime, bytes.inputStream(), bytes.size.toLong())
            .apply { addHeader("Cache-Control", "no-cache") }
    } catch (e: IOException) {
        notFound()
    }

    private fun serveMedia(session: IHTTPSession, id: String): Response {
        val token = session.parameters["t"]?.firstOrNull().orEmpty()
        if (token != castToken && !trust.isTokenValid(token)) {
            return NanoHTTPD.newFixedLengthResponse(Response.Status.FORBIDDEN, NanoHTTPD.MIME_PLAINTEXT, "Forbidden")
        }
        val item = library.find(id) ?: return notFound()
        val size = library.sizeOf(item)
        val stream: InputStream = try {
            context.contentResolver.openInputStream(item.uri) ?: return notFound()
        } catch (e: Exception) {
            return notFound()
        }

        val range = session.headers["range"]
        val response: Response = if (range != null && range.startsWith("bytes=") && size > 0) {
            val spec = range.removePrefix("bytes=").substringBefore(',')
            val startStr = spec.substringBefore('-')
            val endStr = spec.substringAfter('-', "")
            var start: Long
            var end: Long
            if (startStr.isEmpty()) { // suffix range: last N bytes
                val n = endStr.toLongOrNull() ?: 0
                start = (size - n).coerceAtLeast(0)
                end = size - 1
            } else {
                start = startStr.toLongOrNull() ?: 0
                end = endStr.toLongOrNull()?.coerceAtMost(size - 1) ?: (size - 1)
            }
            if (start >= size || start > end) {
                stream.close()
                return NanoHTTPD.newFixedLengthResponse(
                    Response.Status.RANGE_NOT_SATISFIABLE, NanoHTTPD.MIME_PLAINTEXT, "",
                ).apply { addHeader("Content-Range", "bytes */$size") }
            }
            skipFully(stream, start)
            val len = end - start + 1
            NanoHTTPD.newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, item.mime, stream, len).apply {
                addHeader("Content-Range", "bytes $start-$end/$size")
            }
        } else if (size > 0) {
            NanoHTTPD.newFixedLengthResponse(Response.Status.OK, item.mime, stream, size)
        } else {
            NanoHTTPD.newChunkedResponse(Response.Status.OK, item.mime, stream)
        }
        response.addHeader("Accept-Ranges", "bytes")
        response.addHeader("Access-Control-Allow-Origin", "*")
        return response
    }

    private fun skipFully(stream: InputStream, n: Long) {
        var remaining = n
        while (remaining > 0) {
            val skipped = stream.skip(remaining)
            if (skipped <= 0) {
                if (stream.read() == -1) return
                remaining--
            } else {
                remaining -= skipped
            }
        }
    }

    private fun notFound() =
        NanoHTTPD.newFixedLengthResponse(Response.Status.NOT_FOUND, NanoHTTPD.MIME_PLAINTEXT, "Not found")

    private inner class Http(port: Int) : NanoWSD(port) {
        override fun openWebSocket(handshake: IHTTPSession): WebSocket = ReceiverSocket(handshake)
        override fun serveHttp(session: IHTTPSession): Response = handleHttp(session)
    }

    private inner class ReceiverSocket(handshake: IHTTPSession) : NanoWSD.WebSocket(handshake) {
        val address: String = runCatching { handshake.remoteIpAddress }.getOrNull().orEmpty()
        @Volatile var deviceId: String? = null
        @Volatile var name: String = "מכשיר"
        @Volatile var approved = false
        @Volatile var code = ""

        private val sender = Executors.newSingleThreadExecutor()
        private val frameBusy = AtomicBoolean(false)
        private val audioPending = AtomicInteger(0)

        override fun onOpen() {}

        override fun onClose(code: WebSocketFrame.CloseCode?, reason: String?, initiatedByRemote: Boolean) {
            detach(this)
            sender.shutdown()
        }

        override fun onMessage(message: WebSocketFrame) {
            val text = message.textPayload ?: return
            runCatching { handleMessage(this, JSONObject(text)) }
                .onFailure { Log.w(TAG, "Bad message", it) }
        }

        override fun onPong(pong: WebSocketFrame?) {}

        override fun onException(exception: IOException?) {
            detach(this)
        }

        fun sendJson(o: JSONObject) {
            runCatching { sender.execute { runCatching { send(o.toString()) } } }
        }

        /** Drops the frame if the previous one hasn't been flushed yet (keeps latency low on slow links). */
        fun sendFrame(bytes: ByteArray) {
            if (!frameBusy.compareAndSet(false, true)) return
            try {
                sender.execute {
                    try {
                        send(bytes)
                    } catch (_: Exception) {
                    } finally {
                        frameBusy.set(false)
                    }
                }
            } catch (_: Exception) {
                frameBusy.set(false)
            }
        }

        /** Audio is queued (not dropped like video) unless the link falls far behind. */
        fun sendAudio(bytes: ByteArray) {
            if (audioPending.incrementAndGet() > MAX_AUDIO_BACKLOG) {
                audioPending.decrementAndGet()
                return
            }
            try {
                sender.execute {
                    try {
                        send(bytes)
                    } catch (_: Exception) {
                    } finally {
                        audioPending.decrementAndGet()
                    }
                }
            } catch (_: Exception) {
                audioPending.decrementAndGet()
            }
        }

        fun closeQuietly() {
            runCatching {
                sender.execute { runCatching { close(WebSocketFrame.CloseCode.NormalClosure, "bye", false) } }
            }
        }
    }

    companion object {
        private const val TAG = "CastServer"
        private const val SOCKET_TIMEOUT_MS = 20_000
        private const val MAX_AUDIO_BACKLOG = 12 // ~0.5 s
    }
}
