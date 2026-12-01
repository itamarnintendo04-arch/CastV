package com.castv.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.castv.app.AppGraph

@Composable
fun MediaScreen(graph: AppGraph, onOpenRemote: () -> Unit) {
    val controller = graph.controller
    val items by graph.library.items.collectAsStateWithLifecycle()
    val currentId by controller.currentId.collectAsStateWithLifecycle()
    val slideshow by controller.slideshowSeconds.collectAsStateWithLifecycle()
    var link by rememberSaveable { mutableStateOf("") }

    // System Photo Picker – no storage permission needed, the user picks exactly what to share.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(100)) { uris ->
        if (uris.isNotEmpty()) graph.library.add(uris)
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(110.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.AddPhotoAlternate, null)
                        Spacer(Modifier.width(6.dp))
                        Text("הוסף מהגלריה")
                    }
                    if (slideshow == null) {
                        FilledTonalButton(onClick = { controller.startSlideshow(5) }) {
                            Icon(Icons.Filled.Slideshow, null)
                            Spacer(Modifier.width(6.dp))
                            Text("מצגת")
                        }
                    } else {
                        FilledTonalButton(onClick = { controller.stopSlideshow() }) {
                            Icon(Icons.Filled.Stop, null)
                            Spacer(Modifier.width(6.dp))
                            Text("עצור מצגת")
                        }
                    }
                    if (items.isNotEmpty()) {
                        IconButton(onClick = { graph.library.clear() }) {
                            Icon(Icons.Filled.ClearAll, contentDescription = "נקה")
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = link,
                        onValueChange = { link = it },
                        label = { Text("קישור לסרטון/תמונה מהאינטרנט") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { controller.playUrl(link) }, enabled = link.isNotBlank()) {
                        Icon(Icons.Filled.Cast, contentDescription = "שדר קישור")
                    }
                }
                if (items.isEmpty()) {
                    Text(
                        "בחר תמונות וסרטונים מהגלריה, ואז הקש על פריט כדי להציג אותו על המכשיר הנבחר.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 24.dp),
                    )
                }
            }
        }
        items(items, key = { it.id }) { item ->
            val selected = item.id == currentId
            Box(
                Modifier
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .then(
                        if (selected) Modifier.border(BorderStroke(3.dp, MaterialTheme.colorScheme.primary), RoundedCornerShape(10.dp))
                        else Modifier,
                    )
                    .clickable {
                        controller.play(item)
                        if (item.isVideo) onOpenRemote()
                    },
            ) {
                AsyncImage(
                    model = item.uri,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant),
                )
                if (item.isVideo) {
                    Icon(
                        Icons.Filled.PlayCircle, contentDescription = null, tint = Color.White,
                        modifier = Modifier.align(Alignment.Center).size(40.dp),
                    )
                }
            }
        }
    }
}
