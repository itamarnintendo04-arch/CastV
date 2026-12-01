package com.castv.app

import android.Manifest
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import android.content.Intent
import com.castv.app.pairing.TvPairing
import com.castv.app.service.CastService
import kotlinx.coroutines.launch
import com.castv.app.ui.CastVTheme
import com.castv.app.ui.MainScreen

class MainActivity : AppCompatActivity() {

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == RESULT_OK && data != null) {
                CastService.startMirror(this, result.resultCode, data)
            } else {
                Toast.makeText(this, "השיקוף בוטל – לא ניתנה הרשאה ללכידת מסך", Toast.LENGTH_SHORT).show()
            }
        }

    private val audioPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) Toast.makeText(this, "השיקוף יתחיל ללא קול", Toast.LENGTH_SHORT).show()
            launchProjection()
        }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        CastService.start(this)
        if (savedInstanceState == null) handlePairingLink(intent)

        setContent {
            CastVTheme {
                MainScreen(
                    graph = graph,
                    onStartMirror = ::requestMirror,
                    onShutdown = {
                        CastService.shutdown(this)
                        finishAndRemoveTask()
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handlePairingLink(intent)
    }

    /** castv://pair?... – opened when the TV's QR code is scanned with the system camera. */
    private fun handlePairingLink(intent: Intent?) {
        val info = TvPairing.parse(intent?.dataString) ?: return
        graph.scope.launch { graph.controller.message(TvPairing.pair(graph, info)) }
    }

    override fun onResume() {
        super.onResume()
        // Restart the server if the user stopped it from the notification earlier.
        CastService.start(this)
    }

    private fun requestMirror() {
        graph.controller.mirrorBlockedReason()?.let {
            Toast.makeText(this, it, Toast.LENGTH_LONG).show()
            return
        }
        val wantsAudio = graph.controller.mirrorSettings.value.audio && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        if (wantsAudio && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            audioPermission.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            launchProjection()
        }
    }

    private fun launchProjection() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }
}
