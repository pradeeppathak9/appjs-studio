package com.appjs.restyle.data

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Style cover pictures and before photos (`cover_url` and `before_url` from GET /v1/app/templates), kept
 * on disk and, while in use, in memory. The view model sets [fetch] to the API client's download, which
 * sends the app key those routes need, and [dir] to a folder in the app's cache. The `?v=` in each url
 * changes when the picture does, so a kept picture never goes stale.
 */
object Covers {
    var fetch: (suspend (String) -> ByteArray)? = null
    var dir: File? = null

    private val memoryBytes = minOf(Runtime.getRuntime().maxMemory() / 5, 64L * 1024 * 1024).toInt()
    private val cache = object : LruCache<String, ImageBitmap>(memoryBytes) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    /** One per url, so a picture that is being fetched ahead isn't downloaded a second time. */
    private val downloads = ConcurrentHashMap<String, Mutex>()

    fun cached(url: String): ImageBitmap? = cache.get(url)

    /** The picture at [url], or null if it can't be loaded now (the card keeps its colour instead). */
    suspend fun load(url: String): ImageBitmap? = load(url, key = url, MAX_WIDTH)

    /** [cached] and [load] for a picture shown small, which takes a fraction of the memory. */
    fun cachedSmall(url: String): ImageBitmap? = cache.get(smallKey(url))

    suspend fun loadSmall(url: String): ImageBitmap? = load(url, smallKey(url), SMALL_WIDTH)

    /** The path of the file at [url], for a GIF, which plays from disk; null if it can't be loaded now. */
    suspend fun onDiskPath(url: String): String? {
        val file = file(url) ?: return null
        if (!onDisk(url)) bytes(url)
        return file.path.takeIf { onDisk(url) }
    }

    private suspend fun load(url: String, key: String, maxWidth: Int): ImageBitmap? {
        cache.get(key)?.let { return it }
        val image = bytes(url)?.let { withContext(Dispatchers.Default) { decode(it, maxWidth) } } ?: return null
        cache.put(key, image)
        return image
    }

    private fun smallKey(url: String) = "$url#small"

    /** Bring every picture in [urls] onto the phone, so that opening a style doesn't wait for the network. */
    suspend fun prefetch(urls: List<String>) {
        val folder = dir ?: return
        withContext(Dispatchers.IO) {
            val current = urls.map(::fileName).toSet()
            folder.listFiles()?.forEach { if (it.name !in current) it.delete() }
        }
        val few = Semaphore(3)
        coroutineScope {
            urls.distinct().forEach { url -> launch { few.withPermit { if (!onDisk(url)) bytes(url) } } }
        }
    }

    private suspend fun onDisk(url: String) = withContext(Dispatchers.IO) { file(url)?.exists() == true }

    /** The picture's file, from disk or else downloaded and kept there. */
    private suspend fun bytes(url: String): ByteArray? = downloads.getOrPut(url) { Mutex() }.withLock {
        withContext(Dispatchers.IO) {
            val file = file(url)
            try {
                if (file?.exists() == true) return@withContext file.readBytes()
                val data = fetch?.invoke(url) ?: return@withContext null
                if (file != null) keep(file, data)
                data
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    /** Written beside the target first, so a half-written file is never read. A full disk is no error. */
    private fun keep(file: File, data: ByteArray) {
        runCatching {
            file.parentFile?.mkdirs()
            val part = File(file.path + ".part")
            part.writeBytes(data)
            part.renameTo(file)
        }
    }

    private fun decode(data: ByteArray, maxWidth: Int): ImageBitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, size)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (size.outWidth / inSampleSize > maxWidth) inSampleSize *= 2
        }
        return BitmapFactory.decodeByteArray(data, 0, data.size, opts)?.asImageBitmap()
    }

    private fun file(url: String) = dir?.let { File(it, fileName(url)) }

    private fun fileName(url: String) = url.replace(Regex("[^A-Za-z0-9.-]+"), "_")

    /** About a phone's width: the picture fills it when a style is opened. */
    private const val MAX_WIDTH = 1080

    /** Enough for a [loadSmall] picture about 100 dp wide. */
    private const val SMALL_WIDTH = 400
}
