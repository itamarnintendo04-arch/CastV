package com.castv.app.model

import android.net.Uri

/** A device we can send content to. */
sealed interface Target {
    val id: String
    val name: String
}

/** Any browser (smart-TV browser, computer, tablet) that opened the receiver page and was approved. */
data class BrowserTarget(override val id: String, override val name: String) : Target

/** A Google Cast device (Chromecast, Android TV, Google TV, Nest Hub…). */
data class ChromecastTarget(override val id: String, override val name: String) : Target

/** Unified "now playing" state reported by whichever target is selected. */
data class Playback(
    val kind: String? = null, // "image", "video", "mirror" or null when idle
    val title: String? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val volume: Float = 1f,
    val muted: Boolean = false,
)

data class MediaItem(
    val id: String,
    val uri: Uri,
    val mime: String,
    val name: String,
    val size: Long,
) {
    val isVideo: Boolean get() = mime.startsWith("video/")

    /** File extension hint appended to served URLs (some receivers sniff by extension). */
    val extension: String
        get() = when {
            mime == "image/jpeg" -> "jpg"
            mime.contains('/') -> mime.substringAfter('/').substringBefore(';').substringBefore('+')
            else -> "bin"
        }
}

data class MirrorSettings(
    val maxSize: Int = 1280, // longest edge in pixels
    val fps: Int = 20,
    val quality: Int = 70,   // JPEG quality
    val audio: Boolean = true, // also stream the phone's playback audio
)

/** A receiver currently connected over WebSocket. */
data class ReceiverInfo(
    val deviceId: String,
    val name: String,
    val address: String,
    val approved: Boolean,
    val code: String,
)
