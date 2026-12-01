package com.castv.tv

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URL
import java.security.SecureRandom
import java.util.UUID

/**
 * CastV receiver for Android TV / Google TV.
 * Shows a QR code; the CastV phone app scans it, approves this TV and tells it where the
 * phone is. The TV then opens the phone's receiver page in a full-screen WebView.
 */
class TvActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var pairLayout: View
    private lateinit var qrView: ImageView
    private lateinit var statusText: TextView

    private val prefs by lazy { getSharedPreferences("tv", MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private val random = SecureRandom()
    private var server: PairServer? = null
    private var port = 0
    @Volatile private var code = newCode()
    private var lastQr: String? = null

    private val deviceId: String by lazy {
        prefs.getString("id", null) ?: ("tv-" + UUID.randomUUID().toString().take(12)).also {
            prefs.edit().putString("id", it).apply()
        }
    }

    private val tvName: String by lazy {
        Settings.Global.getString(contentResolver, "device_name")?.takeIf { it.isNotBlank() } ?: Build.MODEL
    }

    private val refreshQr = object : Runnable {
        override fun run() {
            updateQr()
            handler.postDelayed(this, 5000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildUi()
        startServer()

        val last = prefs.getString("lastUrl", null)
        if (last != null) {
            showPairing(connecting = true)
            Thread {
                val ok = isReachable(last)
                runOnUiThread { if (ok) loadReceiver(last) else showPairing() }
            }.start()
        } else {
            showPairing()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(13, 11, 31)) }

        web = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false // autoplay with sound on the TV
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
            visibility = View.GONE
        }
        root.addView(web, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
        }
        column.addView(text("CastV", 44f, bold = true))
        column.addView(text("סרוק את הקוד באפליקציית CastV בטלפון", 26f).apply { setPadding(0, 8, 0, 24) })
        qrView = ImageView(this).apply { setBackgroundColor(Color.WHITE); setPadding(16, 16, 16, 16) }
        column.addView(qrView, LinearLayout.LayoutParams(dp(260), dp(260)))
        column.addView(text(tvName, 24f, bold = true).apply { setPadding(0, 24, 0, 4) })
        statusText = text("", 18f).apply { alpha = 0.7f }
        column.addView(statusText)
        pairLayout = column
        root.addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        setContentView(root)
    }

    private fun startServer() {
        for (p in 8095..8099) {
            try {
                val s = PairServer(p, { code }, tvName) { phoneUrl, token, _ ->
                    val url = "$phoneUrl/?id=${Uri.encode(deviceId)}&t=${Uri.encode(token)}&name=${Uri.encode(tvName)}&tv=1"
                    prefs.edit().putString("lastUrl", url).apply()
                    code = newCode() // a QR code works only once
                    runOnUiThread { loadReceiver(url) }
                }
                s.start(NanoHttpdTimeout, true)
                server = s
                port = p
                return
            } catch (_: IOException) {
            }
        }
    }

    private fun showPairing(connecting: Boolean = false) {
        web.visibility = View.GONE
        web.loadUrl("about:blank")
        pairLayout.visibility = View.VISIBLE
        lastQr = null
        updateQr()
        if (connecting) statusText.text = "מתחבר לטלפון האחרון…"
        handler.removeCallbacks(refreshQr)
        handler.postDelayed(refreshQr, 5000)
    }

    private fun loadReceiver(url: String) {
        handler.removeCallbacks(refreshQr)
        pairLayout.visibility = View.GONE
        web.visibility = View.VISIBLE
        web.loadUrl(url)
        web.requestFocus()
    }

    private fun updateQr() {
        val ip = localIp()
        if (ip == null || port == 0) {
            qrView.setImageBitmap(null)
            statusText.text = "חבר את הטלוויזיה לרשת (Wi-Fi או כבל)"
            lastQr = null
            return
        }
        val content = "castv://pair?h=$ip&p=$port&id=${Uri.encode(deviceId)}&n=${Uri.encode(tvName)}&c=$code"
        if (content != lastQr) {
            lastQr = content
            qrView.setImageBitmap(qr(content, 512))
        }
        statusText.text = "$ip  ·  הטלפון והטלוויזיה צריכים להיות באותה רשת.  לחיצה על 'חזור' מחזירה למסך הזה."
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (web.visibility == View.VISIBLE) {
            prefs.edit().remove("lastUrl").apply()
            showPairing()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        server?.stop()
        web.destroy()
        super.onDestroy()
    }

    private fun newCode(): String = "%06d".format(random.nextInt(1_000_000))

    private fun isReachable(url: String): Boolean = try {
        val u = Uri.parse(url)
        val conn = URL("${u.scheme}://${u.authority}/").openConnection() as HttpURLConnection
        conn.connectTimeout = 1500
        conn.readTimeout = 1500
        val ok = conn.responseCode == 200
        conn.disconnect()
        ok
    } catch (_: Exception) {
        false
    }

    private fun localIp(): String? {
        val found = mutableListOf<Pair<String, String>>()
        runCatching {
            for (iface in NetworkInterface.getNetworkInterfaces() ?: return null) {
                if (!iface.isUp || iface.isLoopback) continue
                for (a in iface.inetAddresses) {
                    if (a is Inet4Address && a.isSiteLocalAddress) found += iface.name to (a.hostAddress ?: continue)
                }
            }
        }
        return found.firstOrNull { it.first.startsWith("eth") }?.second
            ?: found.firstOrNull { it.first.startsWith("wlan") }?.second
            ?: found.firstOrNull()?.second
    }

    private fun qr(content: String, size: Int): Bitmap {
        val m = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
        val px = IntArray(size * size) { i -> if (m[i % size, i / size]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }

    private fun text(value: String, sizeSp: Float, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = sizeSp
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val NanoHttpdTimeout = 10_000
    }
}
