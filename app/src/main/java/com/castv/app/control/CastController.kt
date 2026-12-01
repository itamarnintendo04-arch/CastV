package com.castv.app.control

import android.content.Context
import android.webkit.MimeTypeMap
import com.castv.app.cast.ChromecastManager
import com.castv.app.media.MediaLibrary
import com.castv.app.model.BrowserTarget
import com.castv.app.model.ChromecastTarget
import com.castv.app.model.MediaItem
import com.castv.app.model.MirrorSettings
import com.castv.app.model.Playback
import com.castv.app.model.Target
import com.castv.app.server.CastServer
import com.castv.app.service.CastService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Single place the UI talks to. Knows which device is selected and routes every
 * action (show photo, play video, remote-control command, mirror frame) to it.
 */
class CastController(
    private val appContext: Context,
    private val server: CastServer,
    private val chromecast: ChromecastManager,
    private val library: MediaLibrary,
    private val scope: CoroutineScope,
) {
    private val _target = MutableStateFlow<Target?>(null)
    val target: StateFlow<Target?> = _target.asStateFlow()

    private val _mirroring = MutableStateFlow(false)
    val mirroring: StateFlow<Boolean> = _mirroring.asStateFlow()

    val mirrorSettings = MutableStateFlow(MirrorSettings())

    private val _currentId = MutableStateFlow<String?>(null)
    val currentId: StateFlow<String?> = _currentId.asStateFlow()

    private val _slideshowSeconds = MutableStateFlow<Int?>(null)
    val slideshowSeconds: StateFlow<Int?> = _slideshowSeconds.asStateFlow()
    private var slideshowJob: Job? = null

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    @Volatile private var lastFrame: ByteArray? = null

    /** A TV we just paired with by QR – select it as soon as it connects. */
    @Volatile private var preferredId: String? = null

    val playback: StateFlow<Playback> =
        combine(_target, server.statuses, chromecast.playback, _mirroring) { t, statuses, cc, mirroring ->
            when (t) {
                is BrowserTarget -> statuses[t.id] ?: Playback(kind = if (mirroring) "mirror" else null)
                is ChromecastTarget -> cc
                null -> Playback()
            }
        }.stateIn(scope, SharingStarted.Eagerly, Playback())

    init {
        // A new Cast session automatically becomes the target.
        scope.launch {
            chromecast.deviceName.collect { name ->
                if (name != null) {
                    select(ChromecastTarget("cast", name))
                } else if (_target.value is ChromecastTarget) {
                    _target.value = null
                }
            }
        }
        // Drop a browser target that disconnected; auto-pick the first approved one.
        scope.launch {
            server.receivers.collect { list ->
                val t = _target.value
                if (t is BrowserTarget && list.none { it.deviceId == t.id && it.approved }) {
                    _target.value = null
                }
                preferredId?.let { pid ->
                    list.firstOrNull { it.deviceId == pid && it.approved }?.let {
                        preferredId = null
                        select(BrowserTarget(it.deviceId, it.name))
                    }
                }
                if (_target.value == null) {
                    list.firstOrNull { it.approved }?.let { select(BrowserTarget(it.deviceId, it.name)) }
                }
                // Keep the name fresh if the receiver renamed itself.
                val cur = _target.value
                if (cur is BrowserTarget) {
                    list.firstOrNull { it.deviceId == cur.id }?.let {
                        if (it.name != cur.name) _target.value = cur.copy(name = it.name)
                    }
                }
            }
        }
    }

    fun select(newTarget: Target?) {
        val old = _target.value
        if (old == newTarget) return
        if (_mirroring.value) {
            (old as? BrowserTarget)?.let { server.send(it.id, mirrorMsg(false)) }
            when (newTarget) {
                is BrowserTarget -> {
                    server.send(newTarget.id, mirrorMsg(true))
                    lastFrame?.let { server.sendFrame(newTarget.id, it) }
                }
                is ChromecastTarget -> {
                    stopMirroring()
                    toast("שיקוף מסך זמין רק למקלט דפדפן – השיקוף הופסק")
                }
                null -> {}
            }
        }
        _target.value = newTarget
    }

    // ---- media ---------------------------------------------------------------------------

    fun play(item: MediaItem) {
        val t = _target.value ?: return toast("בחר קודם מכשיר יעד בלשונית 'מכשירים'")
        if (_mirroring.value) stopMirroring()
        _currentId.value = item.id
        when (t) {
            is BrowserTarget -> if (!server.showMedia(t.id, item)) toast("המכשיר אינו מחובר")
            is ChromecastTarget -> {
                val url = server.castMediaUrl(item) ?: return toast("אין חיבור Wi-Fi")
                if (!chromecast.load(url, item.mime, item.name, item.isVideo)) toast("אין חיבור ל-Chromecast")
            }
        }
    }

    fun playUrl(raw: String) {
        val url = raw.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) return toast("כתובת לא תקינה")
        val t = _target.value ?: return toast("בחר קודם מכשיר יעד")
        if (_mirroring.value) stopMirroring()
        val ext = url.substringBefore('?').substringAfterLast('.', "").lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: if (ext == "m3u8") "application/x-mpegURL" else "video/mp4"
        val isImage = mime.startsWith("image/")
        val title = url.substringBefore('?').substringAfterLast('/').ifBlank { url }
        _currentId.value = null
        when (t) {
            is BrowserTarget -> server.send(
                t.id,
                JSONObject().put("type", "show").put("kind", if (isImage) "image" else "video")
                    .put("url", url).put("title", title),
            )
            is ChromecastTarget -> chromecast.load(url, mime, title, !isImage)
        }
    }

    fun next() = step(+1)
    fun previous() = step(-1)

    private fun step(delta: Int, imagesOnly: Boolean = false) {
        val items = library.items.value.filter { !imagesOnly || !it.isVideo }
        if (items.isEmpty()) return toast("הוסף תמונות או סרטונים בלשונית 'מדיה'")
        val idx = items.indexOfFirst { it.id == _currentId.value }
        val nextIdx = if (idx < 0) 0 else (idx + delta + items.size) % items.size
        play(items[nextIdx])
    }

    fun startSlideshow(seconds: Int) {
        if (library.items.value.none { !it.isVideo }) return toast("אין תמונות למצגת")
        slideshowJob?.cancel()
        _slideshowSeconds.value = seconds
        slideshowJob = scope.launch {
            while (isActive) {
                step(+1, imagesOnly = true)
                delay(seconds * 1000L)
            }
        }
    }

    fun stopSlideshow() {
        slideshowJob?.cancel()
        slideshowJob = null
        _slideshowSeconds.value = null
    }

    // ---- remote control ------------------------------------------------------------------

    fun control(action: String, value: Double? = null) {
        val t = _target.value ?: return toast("לא נבחר מכשיר")
        when (t) {
            is BrowserTarget -> {
                val msg = JSONObject().put("type", "control").put("action", action)
                if (value != null) msg.put("value", value)
                server.send(t.id, msg)
            }
            is ChromecastTarget -> if (!chromecast.control(action, value)) {
                toast("הפעולה לא נתמכת ב-Chromecast")
            }
        }
    }

    fun stopAll() {
        stopSlideshow()
        if (_mirroring.value) stopMirroring()
        _currentId.value = null
        when (val t = _target.value) {
            is BrowserTarget -> server.send(t.id, JSONObject().put("type", "idle"))
            is ChromecastTarget -> chromecast.control("stop", null)
            null -> {}
        }
    }

    // ---- mirroring -----------------------------------------------------------------------

    /** null when mirroring can start, otherwise a user-facing reason. */
    fun mirrorBlockedReason(): String? = when (_target.value) {
        null -> "בחר קודם מכשיר יעד בלשונית 'מכשירים'"
        is ChromecastTarget -> "שיקוף מסך נתמך במקלט דפדפן (טלוויזיה חכמה / מחשב). ל-Chromecast השתמש בשיקוף המובנה של אנדרואיד."
        is BrowserTarget -> null
    }

    fun stopMirroring() = CastService.stopMirror(appContext)

    /** Called by [CastService]. */
    fun onMirrorStarted() {
        stopSlideshow()
        _mirroring.value = true
        (_target.value as? BrowserTarget)?.let { server.send(it.id, mirrorMsg(true)) }
    }

    /** Called by [CastService]. */
    fun onMirrorStopped() {
        if (!_mirroring.value) return
        _mirroring.value = false
        lastFrame = null
        (_target.value as? BrowserTarget)?.let { server.send(it.id, mirrorMsg(false)) }
    }

    /** Called on the capture thread for every encoded frame. */
    fun onMirrorFrame(jpeg: ByteArray) {
        lastFrame = jpeg
        (_target.value as? BrowserTarget)?.let { server.sendFrame(it.id, jpeg) }
    }

    /** Called on the audio thread for every PCM packet. */
    fun onMirrorAudio(packet: ByteArray) {
        (_target.value as? BrowserTarget)?.let { server.sendAudio(it.id, packet) }
    }

    private fun mirrorMsg(active: Boolean) = JSONObject().put("type", "mirror").put("active", active)

    fun preferTarget(id: String) {
        preferredId = id
        scope.launch {
            server.receivers.value.firstOrNull { it.deviceId == id && it.approved }?.let {
                preferredId = null
                select(BrowserTarget(it.deviceId, it.name))
            }
        }
    }

    fun message(text: String) = toast(text)

    private fun toast(msg: String) {
        _messages.tryEmit(msg)
    }
}
