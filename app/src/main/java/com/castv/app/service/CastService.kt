package com.castv.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.castv.app.MainActivity
import com.castv.app.R
import com.castv.app.graph
import com.castv.app.mirror.AudioCapturer
import com.castv.app.mirror.ScreenCapturer
import android.Manifest
import android.content.pm.PackageManager

/**
 * Keeps the local server alive while the app is in the background (so a video keeps
 * streaming to the TV) and hosts screen capture while mirroring.
 */
class CastService : Service() {

    private var capturer: ScreenCapturer? = null
    private var audioCapturer: AudioCapturer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        graph.server.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_MIRROR_START -> {
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                val data = IntentCompat.getParcelableExtra(intent, EXTRA_DATA, Intent::class.java)
                if (data == null) {
                    goForeground(mirroring = false)
                } else {
                    goForeground(mirroring = true)
                    startCapture(code, data)
                }
            }
            ACTION_MIRROR_STOP -> {
                stopCapture()
                goForeground(mirroring = false)
            }
            ACTION_SHUTDOWN -> {
                stopCapture()
                graph.controller.stopSlideshow()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            else -> goForeground(mirroring = capturer != null)
        }
        return START_NOT_STICKY
    }

    private fun startCapture(code: Int, data: Intent) {
        stopCapture()
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val projection = try {
            mpm.getMediaProjection(code, data)
        } catch (e: Exception) {
            Log.e(TAG, "getMediaProjection failed", e)
            null
        } ?: run {
            goForeground(mirroring = false)
            return
        }
        val controller = graph.controller
        capturer = ScreenCapturer(
            context = this,
            projection = projection,
            settings = controller.mirrorSettings.value,
            onFrame = controller::onMirrorFrame,
            onStopped = {
                // User revoked from the system UI / status bar chip.
                ContextCompat.getMainExecutor(this).execute {
                    capturer = null
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) audioCapturer?.stop()
                    audioCapturer = null
                    controller.onMirrorStopped()
                    goForeground(mirroring = false)
                }
            },
        ).also { it.start() }
        if (controller.mirrorSettings.value.audio && canCaptureAudio()) {
            audioCapturer = AudioCapturer(projection, controller::onMirrorAudio).takeIf { it.start() }
        }
        controller.onMirrorStarted()
    }

    private fun canCaptureAudio(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun stopCapture() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) audioCapturer?.stop()
        audioCapturer = null
        capturer?.stop()
        capturer = null
        graph.controller.onMirrorStopped()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        capturer?.onConfigurationChanged()
    }

    override fun onDestroy() {
        stopCapture()
        graph.server.stop()
        super.onDestroy()
    }

    private fun goForeground(mirroring: Boolean) {
        val notification = buildNotification(mirroring)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, 0)
            return
        }
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (mirroring) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        val withMic = if (mirroring && canCaptureAudio()) type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else type
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, withMic)
        } catch (e: Exception) {
            // Microphone type can be refused (e.g. started from background) – retry without it.
            Log.w(TAG, "startForeground with mic failed, retrying", e)
            try {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
            } catch (e2: Exception) {
                Log.e(TAG, "startForeground failed", e2)
            }
        }
    }

    private fun buildNotification(mirroring: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = Intent(this, CastService::class.java).setAction(
            if (mirroring) ACTION_MIRROR_STOP else ACTION_SHUTDOWN,
        )
        val stop = PendingIntent.getService(
            this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val url = graph.server.baseUrl()
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(if (mirroring) R.string.notif_mirroring else R.string.notif_server))
            .setContentText(url ?: "")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, getString(R.string.notif_stop), stop)
            .build()
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW),
        )
    }

    companion object {
        private const val TAG = "CastService"
        private const val CHANNEL_ID = "cast"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_START = "com.castv.START"
        private const val ACTION_MIRROR_START = "com.castv.MIRROR_START"
        private const val ACTION_MIRROR_STOP = "com.castv.MIRROR_STOP"
        private const val ACTION_SHUTDOWN = "com.castv.SHUTDOWN"
        private const val EXTRA_RESULT_CODE = "code"
        private const val EXTRA_DATA = "data"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context, Intent(context, CastService::class.java).setAction(ACTION_START),
            )
        }

        fun startMirror(context: Context, resultCode: Int, data: Intent) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, CastService::class.java)
                    .setAction(ACTION_MIRROR_START)
                    .putExtra(EXTRA_RESULT_CODE, resultCode)
                    .putExtra(EXTRA_DATA, data),
            )
        }

        fun stopMirror(context: Context) {
            runCatching {
                context.startService(Intent(context, CastService::class.java).setAction(ACTION_MIRROR_STOP))
            }
        }

        fun shutdown(context: Context) {
            runCatching {
                context.startService(Intent(context, CastService::class.java).setAction(ACTION_SHUTDOWN))
            }
        }
    }
}
