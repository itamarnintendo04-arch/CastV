package com.castv.app.media

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.castv.app.model.MediaItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicInteger

/** Photos and videos the user picked from the gallery for casting. */
class MediaLibrary(private val context: Context) {

    private val _items = MutableStateFlow<List<MediaItem>>(emptyList())
    val items: StateFlow<List<MediaItem>> = _items.asStateFlow()
    private val nextId = AtomicInteger(1)

    fun add(uris: List<Uri>) {
        val existing = _items.value.map { it.uri }.toSet()
        val cr = context.contentResolver
        val added = uris.filterNot { it in existing }.mapNotNull { uri ->
            runCatching {
                var name = "פריט"
                var size = -1L
                cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                    ?.use { c ->
                        if (c.moveToFirst()) {
                            c.getString(0)?.let { name = it }
                            if (!c.isNull(1)) size = c.getLong(1)
                        }
                    }
                val mime = cr.getType(uri)
                    ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
                    ?: "application/octet-stream"
                MediaItem(nextId.getAndIncrement().toString(), uri, mime, name, size)
            }.getOrNull()
        }
        _items.update { it + added }
    }

    fun remove(item: MediaItem) = _items.update { list -> list.filterNot { it.id == item.id } }

    fun clear() = _items.update { emptyList() }

    fun find(id: String): MediaItem? = _items.value.firstOrNull { it.id == id }

    /** Size in bytes, falling back to the file descriptor when the provider didn't report it. */
    fun sizeOf(item: MediaItem): Long {
        if (item.size >= 0) return item.size
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(item.uri, "r")?.use { it.length } ?: -1L
        }.getOrDefault(-1L)
    }
}
