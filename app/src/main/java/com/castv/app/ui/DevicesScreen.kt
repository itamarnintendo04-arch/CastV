package com.castv.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.castv.app.pairing.TvPairing
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.castv.app.AppGraph
import com.castv.app.model.BrowserTarget
import com.castv.app.model.ChromecastTarget

@Composable
fun DevicesScreen(graph: AppGraph) {
    val ctx = LocalContext.current
    val controller = graph.controller
    val target by controller.target.collectAsStateWithLifecycle()
    val receivers by graph.server.receivers.collectAsStateWithLifecycle()
    val trusted by graph.trust.devices.collectAsStateWithLifecycle()
    val port by graph.server.port.collectAsStateWithLifecycle()
    val castName by graph.chromecast.deviceName.collectAsStateWithLifecycle()
    val url = remember(port) { graph.server.baseUrl() }
    val qr = remember(url) { url?.let { qrBitmap(it) } }

    val scope = rememberCoroutineScope()
    var pairing by remember { mutableStateOf(false) }

    fun scanTvCode() {
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(ctx, options).startScan()
            .addOnSuccessListener { barcode ->
                val info = TvPairing.parse(barcode.rawValue)
                if (info == null) {
                    controller.message("זה לא קוד של CastV TV")
                } else {
                    scope.launch {
                        pairing = true
                        controller.message(TvPairing.pair(graph, info))
                        pairing = false
                    }
                }
            }
            .addOnFailureListener { controller.message("הסורק אינו זמין (נדרש Google Play Services)") }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionCard("טלוויזיה עם אפליקציית CastV TV") {
            Text(
                "פתח את CastV TV בטלוויזיה וסרוק את הקוד שמופיע עליה. הסריקה מאשרת את הטלוויזיה ומחברת אותה מיד.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = { scanTvCode() }, enabled = !pairing, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Icon(Icons.Filled.QrCodeScanner, null)
                Spacer(Modifier.width(8.dp))
                Text(if (pairing) "מתחבר…" else "סרוק קוד מהטלוויזיה")
            }
        }

        SectionCard("Chromecast / Android TV / Google TV") {
            Text(
                "לחץ על כפתור השידור כדי לבחור מכשיר Cast ברשת. אפשר לשדר אליו תמונות וסרטונים ולשלוט בהם מהשלט.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                CastRouteButton(Modifier.size(56.dp))
                Spacer(Modifier.width(8.dp))
                when {
                    !graph.chromecast.available -> Text("Google Cast אינו זמין במכשיר זה (חסר Google Play Services)")
                    castName != null -> {
                        Text("מחובר: $castName", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        if (target !is ChromecastTarget) {
                            Button(onClick = { controller.select(ChromecastTarget("cast", castName!!)) }) { Text("בחר") }
                        }
                    }
                    else -> Text("לא מחובר")
                }
            }
        }

        SectionCard("טלוויזיה חכמה / מחשב / טאבלט (דפדפן)") {
            if (url == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Wifi, null)
                    Spacer(Modifier.width(8.dp))
                    Text("התחבר לרשת Wi-Fi (או הפעל נקודה חמה) כדי לשדר לדפדפן.")
                }
            } else {
                Text(
                    "1. ודא שהמכשיר מחובר לאותה רשת Wi-Fi.\n2. פתח בדפדפן שלו את הכתובת (או סרוק את הקוד).\n3. אשר את החיבור כאן בטלפון.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                    Text(
                        url,
                        style = MaterialTheme.typography.headlineSmall.copy(textDirection = TextDirection.Ltr),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = {
                        ctx.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("CastV", url))
                    }) { Icon(Icons.Filled.ContentCopy, "העתק") }
                }
                qr?.let {
                    Image(
                        it.asImageBitmap(), contentDescription = "QR",
                        modifier = Modifier.size(180.dp).align(Alignment.CenterHorizontally)
                            .background(Color.White, RoundedCornerShape(8.dp)).padding(8.dp),
                    )
                }
            }
        }

        SectionCard("מכשירים מחוברים") {
            if (receivers.isEmpty()) {
                Text("אין מכשירים מחוברים כרגע.", style = MaterialTheme.typography.bodyMedium)
            }
            receivers.forEachIndexed { i, r ->
                if (i > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                val selected = (target as? BrowserTarget)?.id == r.deviceId
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Tv, null)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.name, fontWeight = FontWeight.Bold)
                        Text(r.address, style = MaterialTheme.typography.bodySmall)
                    }
                    if (!r.approved) {
                        AssistChip(onClick = {}, label = { Text("ממתין") }, leadingIcon = { Icon(Icons.Filled.HourglassTop, null) })
                        Spacer(Modifier.width(4.dp))
                        Button(onClick = { graph.server.approve(r.deviceId) }) { Text("אשר") }
                    } else if (selected) {
                        AssistChip(onClick = {}, label = { Text("נבחר") }, leadingIcon = { Icon(Icons.Filled.CheckCircle, null) })
                    } else {
                        OutlinedButton(onClick = { controller.select(BrowserTarget(r.deviceId, r.name)) }) {
                            Icon(Icons.Filled.Cast, null)
                            Spacer(Modifier.width(4.dp))
                            Text("בחר")
                        }
                    }
                }
            }
        }

        SectionCard("מכשירים מורשים") {
            if (trusted.isEmpty()) {
                Text("עדיין לא אישרת אף מכשיר.", style = MaterialTheme.typography.bodyMedium)
            }
            trusted.forEach { d ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(d.name, modifier = Modifier.weight(1f))
                    IconButton(onClick = { graph.server.revoke(d.id) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "בטל הרשאה")
                    }
                }
            }
            if (trusted.isNotEmpty()) {
                Text(
                    "ביטול הרשאה מנתק את המכשיר, והוא יצטרך אישור מחדש.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
