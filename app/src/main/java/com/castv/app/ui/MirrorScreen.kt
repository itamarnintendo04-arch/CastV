package com.castv.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.StopScreenShare
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import android.os.Build
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.castv.app.AppGraph
import com.castv.app.model.ChromecastTarget

@Composable
fun MirrorScreen(graph: AppGraph, onStartMirror: () -> Unit) {
    val controller = graph.controller
    val mirroring by controller.mirroring.collectAsStateWithLifecycle()
    val settings by controller.mirrorSettings.collectAsStateWithLifecycle()
    val target by controller.target.collectAsStateWithLifecycle()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionCard("שיקוף מסך") {
            Text(
                when {
                    mirroring -> "המסך משתקף אל ${target?.name ?: "-"}"
                    target == null -> "בחר מכשיר יעד בלשונית 'מכשירים'."
                    target is ChromecastTarget -> "שיקוף מסך זמין רק למקלט דפדפן. עבור Chromecast השתמש ב'שידור מסך' המובנה של אנדרואיד (הגדרות מהירות)."
                    else -> "יעד: ${target?.name}. בלחיצה על 'התחל' אנדרואיד יבקש הרשאה ללכידת המסך."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(12.dp))
            if (mirroring) {
                Button(
                    onClick = { controller.stopMirroring() },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                ) {
                    Icon(Icons.Filled.StopScreenShare, null)
                    Spacer(Modifier.width(8.dp))
                    Text("עצור שיקוף")
                }
            } else {
                Button(onClick = onStartMirror, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Icon(Icons.Filled.ScreenShare, null)
                    Spacer(Modifier.width(8.dp))
                    Text("התחל שיקוף")
                }
            }
        }

        SectionCard("איכות") {
            if (mirroring) {
                Text("השינויים יחולו בשיקוף הבא.", style = MaterialTheme.typography.bodySmall)
            }
            Text("רזולוציה")
            ChipRow(
                options = listOf(854 to "480p", 1280 to "720p", 1920 to "1080p"),
                selected = settings.maxSize,
                onSelect = { controller.mirrorSettings.value = settings.copy(maxSize = it) },
            )
            Text("פריימים לשנייה")
            ChipRow(
                options = listOf(10 to "10", 15 to "15", 20 to "20", 30 to "30"),
                selected = settings.fps,
                onSelect = { controller.mirrorSettings.value = settings.copy(fps = it) },
            )
            Text("איכות תמונה: ${settings.quality}%")
            Slider(
                value = settings.quality.toFloat(),
                onValueChange = { controller.mirrorSettings.value = settings.copy(quality = it.toInt()) },
                valueRange = 30f..90f,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("שדר גם קול")
                    Text(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                            "הקול של סרטונים, משחקים ואפליקציות יושמע במכשיר היעד. אפליקציות מוגנות (למשל נטפליקס) חוסמות לכידת קול."
                        else "דורש אנדרואיד 10 ומעלה.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(
                    checked = settings.audio && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
                    enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
                    onCheckedChange = { controller.mirrorSettings.value = settings.copy(audio = it) },
                )
            }
            Text("טיפ: ברשת איטית הורד רזולוציה או איכות.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ChipRow(options: List<Pair<Int, String>>, selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        options.forEach { (value, label) ->
            FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(label) })
        }
    }
}
