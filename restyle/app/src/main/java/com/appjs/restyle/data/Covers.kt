package com.appjs.restyle.data

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Style cover pictures and before photos (`cover_url` and `before_url` from GET /v1/app/templates), kept in memory once loaded. The
 * view model sets [fetch] to the API client's download, which sends the app key the cover route needs.
 * The `?v=` in each url changes when the cover does, so a cached picture never goes stale.
 */
object Covers {
    var fetch: (suspend (String) -> ByteArray)? = null

    private val cache = LruCache<String, ImageBitmap>(64)

    fun cached(url: String): ImageBitmap? = cache.get(url)

    /** The cover at [url], or null if it can't be loaded now (the card keeps its colour instead). */
    suspend fun load(url: String): ImageBitmap? {
        cache.get(url)?.let { return it }
        val download = fetch ?: return null
        val image = runCatching {
            val bytes = download(url)
            withContext(Dispatchers.Default) {
                // Covers are larger than any card; half size is plenty and saves memory.
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
            }
        }.getOrNull() ?: return null
        cache.put(url, image)
        return image
    }
}
