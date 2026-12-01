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
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.castv.app.AppGraph
import com.castv.app.model.BrowserTarget

@Composable
fun RemoteScreen(graph: AppGraph) {
    val controller = graph.controller
    val target by controller.target.collectAsStateWithLifecycle()
    val playback by controller.playback.collectAsStateWithLifecycle()
    // While the user drags the seek bar we show their position, not the reported one.
    var seeking by remember { mutableStateOf<Float?>(null) }
    var volumeDrag by remember { mutableStateOf<Float?>(null) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SectionCard("מתנגן עכשיו") {
            Text(target?.name ?: "לא נבחר מכשיר", style = MaterialTheme.typography.labelLarge)
            Text(
                when (playback.kind) {
                    "video" -> "🎬 " + (playback.title ?: "סרטון")
                    "image" -> "🖼️ " + (playback.title ?: "תמונה")
                    "mirror" -> "📱 שיקוף מסך"
                    else -> "לא מוצג כלום"
                },
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Media transport controls keep LTR order (⏮ ⏪ ▶ ⏩ ⏭) like every remote.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (playback.kind == "video" && playback.durationMs > 0) {
                    val pos = seeking ?: playback.positionMs.toFloat()
                    Slider(
                        value = pos.coerceIn(0f, playback.durationMs.toFloat()),
                        onValueChange = { seeking = it },
                        onValueChangeFinished = {
                            seeking?.let { controller.control("seekTo", it.toDouble()) }
                            seeking = null
                        },
                        valueRange = 0f..playback.durationMs.toFloat(),
                    )
                    Row(Modifier.fillMaxWidth()) {
                        Text(formatTime(pos.toLong()), style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.weight(1f))
                        Text(formatTime(playback.durationMs), style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    RemoteButton(Icons.Filled.SkipPrevious, "הקודם") { controller.previous() }
                    RemoteButton(Icons.Filled.Replay10, "10 שניות אחורה") { controller.control("seekBy", -10_000.0) }
                    FilledIconButton(onClick = { controller.control("toggle") }, modifier = Modifier.size(80.dp)) {
                        Icon(
                            if (playback.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = "נגן/השהה",
                            modifier = Modifier.size(44.dp),
                        )
                    }
                    RemoteButton(Icons.Filled.Forward10, "10 שניות קדימה") { controller.control("seekBy", 10_000.0) }
                    RemoteButton(Icons.Filled.SkipNext, "הבא") { controller.next() }
                }
            }
        }

        SectionCard("עוצמת קול") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { controller.control("mute") }) {
                    Icon(
                        if (playback.muted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                        contentDescription = "השתק",
                    )
                }
                Slider(
                    value = volumeDrag ?: playback.volume,
                    onValueChange = {
                        volumeDrag = it
                        controller.control("volume", it.toDouble())
                    },
                    onValueChangeFinished = { volumeDrag = null },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (target is BrowserTarget) {
            SectionCard("תמונה") {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RemoteButton(Icons.Filled.RotateRight, "סובב") { controller.control("rotate") }
                    RemoteButton(Icons.Filled.ZoomIn, "הגדל") { controller.control("zoomIn") }
                    RemoteButton(Icons.Filled.ZoomOut, "הקטן") { controller.control("zoomOut") }
                }
            }
        }

        OutlinedButton(onClick = { controller.stopAll() }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Icon(Icons.Filled.Stop, null)
            Spacer(Modifier.width(8.dp))
            Text("עצור הכל")
        }
    }
}

@Composable
private fun RemoteButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(56.dp)) {
        Icon(icon, contentDescription = label)
    }
}
