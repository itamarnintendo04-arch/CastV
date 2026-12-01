package com.castv.app.cast

import android.content.Context
import android.util.Log
import com.castv.app.model.Playback
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Wraps the Google Cast SDK: session tracking, loading media and remote-control commands. */
class ChromecastManager(context: Context) {

    private val castContext: CastContext? = try {
        @Suppress("DEPRECATION")
        CastContext.getSharedInstance(context)
    } catch (e: Exception) {
        Log.w(TAG, "Google Cast unavailable (no Play Services?)", e)
        null
    }

    val available: Boolean get() = castContext != null

    private var session: CastSession? = null
    private var client: RemoteMediaClient? = null

    private val _deviceName = MutableStateFlow<String?>(null)
    val deviceName: StateFlow<String?> = _deviceName.asStateFlow()

    private val _playback = MutableStateFlow(Playback())
    val playback: StateFlow<Playback> = _playback.asStateFlow()

    private val clientCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() = refresh()
        override fun onMetadataUpdated() = refresh()
    }

    private val progressListener = RemoteMediaClient.ProgressListener { _, _ -> refresh() }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(s: CastSession, sessionId: String) = attach(s)
        override fun onSessionResumed(s: CastSession, wasSuspended: Boolean) = attach(s)
        override fun onSessionEnded(s: CastSession, error: Int) = detach()
        override fun onSessionSuspended(s: CastSession, reason: Int) = detach()
        override fun onSessionStartFailed(s: CastSession, error: Int) = detach()
        override fun onSessionResumeFailed(s: CastSession, error: Int) = detach()
        override fun onSessionStarting(s: CastSession) {}
        override fun onSessionEnding(s: CastSession) {}
        override fun onSessionResuming(s: CastSession, sessionId: String) {}
    }

    init {
        castContext?.sessionManager?.let { sm ->
            sm.addSessionManagerListener(sessionListener, CastSession::class.java)
            sm.currentCastSession?.let { attach(it) }
        }
    }

    private fun attach(s: CastSession) {
        detach()
        session = s
        client = s.remoteMediaClient?.also {
            it.registerCallback(clientCallback)
            it.addProgressListener(progressListener, 1000)
        }
        _deviceName.value = s.castDevice?.friendlyName ?: "Chromecast"
        refresh()
    }

    private fun detach() {
        client?.unregisterCallback(clientCallback)
        client?.removeProgressListener(progressListener)
        client = null
        session = null
        _deviceName.value = null
        _playback.value = Playback()
    }

    private fun refresh() {
        val c = client ?: return
        val s = session
        val info = c.mediaInfo
        val md = info?.metadata
        _playback.value = Playback(
            kind = when {
                info == null || c.playerState == com.google.android.gms.cast.MediaStatus.PLAYER_STATE_IDLE -> null
                md?.mediaType == MediaMetadata.MEDIA_TYPE_PHOTO -> "image"
                else -> "video"
            },
            title = md?.getString(MediaMetadata.KEY_TITLE),
            playing = c.isPlaying,
            positionMs = c.approximateStreamPosition,
            durationMs = c.streamDuration.coerceAtLeast(0),
            volume = (s?.volume ?: 1.0).toFloat(),
            muted = s?.isMute ?: false,
        )
    }

    fun load(url: String, mime: String, title: String, isVideo: Boolean): Boolean {
        val c = client ?: return false
        val md = MediaMetadata(if (isVideo) MediaMetadata.MEDIA_TYPE_MOVIE else MediaMetadata.MEDIA_TYPE_PHOTO)
        md.putString(MediaMetadata.KEY_TITLE, title)
        val info = MediaInfo.Builder(url)
            .setContentUrl(url)
            .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(mime)
            .setMetadata(md)
            .build()
        c.load(MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(true).build())
        return true
    }

    /** Returns false for actions the Default Media Receiver can't do (rotate/zoom). */
    fun control(action: String, value: Double?): Boolean {
        val c = client ?: return false
        val s = session
        when (action) {
            "play" -> c.play()
            "pause" -> c.pause()
            "toggle" -> if (c.isPlaying) c.pause() else c.play()
            "seekTo" -> c.seek(MediaSeekOptions.Builder().setPosition((value ?: 0.0).toLong()).build())
            "seekBy" -> c.seek(
                MediaSeekOptions.Builder()
                    .setPosition((c.approximateStreamPosition + (value ?: 0.0).toLong()).coerceAtLeast(0))
                    .build(),
            )
            "volume" -> runCatching { s?.volume = (value ?: 1.0).coerceIn(0.0, 1.0) }
            "mute" -> runCatching { s?.isMute = !(s?.isMute ?: false) }
            "stop" -> c.stop()
            else -> return false
        }
        refresh()
        return true
    }

    fun disconnect() {
        castContext?.sessionManager?.endCurrentSession(true)
    }

    companion object {
        private const val TAG = "Chromecast"
    }
}
