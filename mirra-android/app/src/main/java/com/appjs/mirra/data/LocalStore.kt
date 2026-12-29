package com.appjs.mirra.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * On-device storage for the session, credits and creations.
 * Credits and plans live on the server; this keeps the session and the user's images.
 */
class LocalStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("mirra", Context.MODE_PRIVATE)
    private val dir = File(context.filesDir, "creations").apply { mkdirs() }

    /** The signed-in user, or null when logged out. The ID token is not persisted. */
    var user: User?
        get() {
            val id = prefs.getString("user.id", null)
            // Sessions saved before Google sign-in existed only stored a phone number.
            val legacyPhone = prefs.getString("phone", null)
            return when {
                id != null -> User(
                    id = id,
                    name = prefs.getString("user.name", null),
                    email = prefs.getString("user.email", null),
                    phone = prefs.getString("user.phone", null),
                    photoUrl = prefs.getString("user.photo", null),
                )
                legacyPhone != null -> User("phone:$legacyPhone", null, null, legacyPhone, null)
                else -> null
            }
        }
        set(u) {
            prefs.edit().apply {
                remove("phone")
                if (u == null) {
                    listOf("user.id", "user.name", "user.email", "user.phone", "user.photo").forEach(::remove)
                } else {
                    putString("user.id", u.id)
                    putString("user.name", u.name)
                    putString("user.email", u.email)
                    putString("user.phone", u.phone)
                    putString("user.photo", u.photoUrl)
                }
            }.apply()
        }

    /** The session from AppJs Studio (`Authorization: Bearer ...`), or null when signed out. */
    var token: String?
        get() = prefs.getString("session.token", null)
        set(v) = prefs.edit().putString("session.token", v).apply()

    /** A random id for this install, sent as X-Device-Id (not a hardware id). */
    val deviceId: String
        get() = prefs.getString("device.id", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("device.id", it).apply()
        }

    /**
     * The creations of [userId] (none when signed out). Creations saved before they were kept per account
     * go to the first account that loads them, normally the one signed in when the app was updated.
     */
    fun loadCreations(userId: String?): List<Creation> {
        if (userId == null) return emptyList()
        val all = readCreations()
        if (all.any { it.userId == null }) {
            saveCreations(all.map { if (it.userId == null) it.copy(userId = userId) else it })
        }
        return all.filter { (it.userId ?: userId) == userId }
    }

    /** Every account's creations on this phone. */
    private fun readCreations(): List<Creation> {
        val raw = prefs.getString("creations", null) ?: return emptyList()
        val arr = JSONArray(raw)
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            runCatching {
                Creation(
                    id = o.getString("id"),
                    templateId = o.getString("templateId"),
                    ratio = OutputRatio.valueOf(o.getString("ratio")),
                    originalPath = o.getString("original"),
                    resultPath = o.getString("result"),
                    createdAt = o.getLong("createdAt"),
                    jobId = o.str("jobId"),
                    userId = o.str("userId"),
                    videoPath = o.str("video"),
                    gifPath = o.str("gif")?.takeIf { File(it).exists() },
                )
            }.getOrNull()?.takeIf { File(it.resultPath).exists() }
        }
    }

    private fun saveCreations(list: List<Creation>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject()
                    .put("id", it.id)
                    .put("templateId", it.templateId)
                    .put("ratio", it.ratio.name)
                    .put("original", it.originalPath)
                    .put("result", it.resultPath)
                    .put("createdAt", it.createdAt)
                    .put("jobId", it.jobId ?: JSONObject.NULL)
                    .put("userId", it.userId ?: JSONObject.NULL)
                    .put("video", it.videoPath ?: JSONObject.NULL)
                    .put("gif", it.gifPath ?: JSONObject.NULL),
            )
        }
        prefs.edit().putString("creations", arr.toString()).apply()
    }

    suspend fun addCreation(
        original: Bitmap,
        result: Bitmap,
        jobId: String?,
        template: StyleTemplate,
        ratio: OutputRatio,
        userId: String?,
        media: Media? = null,
    ): Creation = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val o = File(dir, "${id}_orig.jpg").also { f -> f.outputStream().use { original.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        val r = File(dir, "${id}_result.jpg").also { f -> f.outputStream().use { result.compress(Bitmap.CompressFormat.JPEG, 92, it) } }
        val moving = media?.let { move(it.file, "$id${if (it.isVideo) "_video.mp4" else ".gif"}") }
        val c = Creation(
            id, template.id, ratio, o.absolutePath, r.absolutePath, System.currentTimeMillis(), jobId, userId,
            videoPath = moving.takeIf { media?.isVideo == true },
            gifPath = moving.takeIf { media?.isVideo == false },
        )
        saveCreations(listOf(c) + readCreations())
        c
    }

    /** Keeps [gif] (a temporary file) as [creation]'s GIF and returns the creation with it. */
    suspend fun addGif(creation: Creation, gif: File): Creation = withContext(Dispatchers.IO) {
        val path = move(gif, "${creation.id}.gif")
        saveCreations(readCreations().map { if (it.id == creation.id) it.copy(gifPath = path) else it })
        creation.copy(gifPath = path)
    }

    /** Saves a creation synced from Studio (no local original photo). Returns null if already stored or unreadable. */
    suspend fun addSyncedCreation(
        bytes: ByteArray,
        mimeType: String,
        jobId: String,
        templateId: String,
        createdAt: Long,
        userId: String?,
    ): Creation? = withContext(Dispatchers.IO) {
        val existing = readCreations()
        if (existing.any { it.jobId == jobId && (it.userId ?: userId) == userId }) return@withContext null
        val id = UUID.randomUUID().toString()
        val isVideo = mimeType.startsWith("video/")
        val isGif = mimeType == "image/gif"
        var videoPath: String? = null
        var gifPath: String? = null
        val resultFile = File(dir, "${id}_result.jpg")
        val still: Bitmap = when {
            isVideo -> {
                val vf = File(dir, "${id}_video.mp4").apply { writeBytes(bytes) }
                videoPath = vf.absolutePath
                val reader = MediaMetadataRetriever()
                val frame = try {
                    reader.setDataSource(vf.path)
                    reader.getFrameAtTime(0)
                } catch (_: RuntimeException) {
                    null
                } finally {
                    reader.release()
                }
                if (frame == null) {
                    vf.delete()
                    return@withContext null
                }
                frame
            }
            isGif -> {
                val gf = File(dir, "$id.gif").apply { writeBytes(bytes) }
                gifPath = gf.absolutePath
                val decoded = BitmapFactory.decodeFile(gf.path)
                if (decoded == null) {
                    gf.delete()
                    return@withContext null
                }
                decoded
            }
            else -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withContext null
        }
        resultFile.outputStream().use { still.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        val c = Creation(
            id = id,
            templateId = templateId,
            ratio = OutputRatio.Portrait,
            originalPath = "",
            resultPath = resultFile.absolutePath,
            createdAt = createdAt,
            jobId = jobId,
            userId = userId,
            videoPath = videoPath,
            gifPath = gifPath,
        )
        saveCreations((listOf(c) + existing).sortedByDescending { it.createdAt })
        c
    }

    /** Moves a temporary file in with the creations; returns its new path. */
    private fun move(from: File, name: String): String {
        val to = File(dir, name)
        from.copyTo(to, overwrite = true)
        from.delete()
        return to.absolutePath
    }

    suspend fun loadBitmap(path: String): Bitmap? = withContext(Dispatchers.IO) {
        path.takeIf { it.isNotBlank() }?.let(BitmapFactory::decodeFile)
    }

    /** Removes [userId]'s saved creations and their files (after the account is deleted). */
    suspend fun clearCreations(userId: String) = withContext(Dispatchers.IO) {
        val (gone, kept) = readCreations().partition { (it.userId ?: userId) == userId }
        gone.forEach { c ->
            listOfNotNull(c.originalPath, c.resultPath, c.videoPath, c.gifPath)
                .filter { it.isNotBlank() }
                .forEach { File(it).delete() }
        }
        saveCreations(kept)
    }

    fun clearSession() {
        user = null
        token = null
        prefs.edit().remove("payer.email").remove("payer.phone").remove("meta.order").apply()
    }

    /** The checkout whose outcome Meta hasn't been told yet (see [MetaEvents]), or null. */
    var unreportedOrder: String?
        get() = prefs.getString("meta.order", null)
        set(v) = prefs.edit().putString("meta.order", v).apply()

    /** The email / mobile typed for an earlier checkout (when the account has none), to fill in again. */
    var payerPhone: String
        get() = prefs.getString("payer.phone", null).orEmpty()
        set(v) = prefs.edit().putString("payer.phone", v).apply()
    /** Package of the UPI app the payer last chose to pay in. */
    var upiApp: String
        get() = prefs.getString("payer.upi_app", null).orEmpty()
        set(v) = prefs.edit().putString("payer.upi_app", v).apply()

    /** What saving and sharing send: the video, the GIF ([asGif], when there is one), or the picture. */
    private class Output(val file: File, val name: String, val type: String)

    private fun output(c: Creation, asGif: Boolean): Output {
        val name = "Mirra AI_${c.createdAt}"
        return when {
            c.videoPath != null -> Output(File(c.videoPath), "$name.mp4", "video/mp4")
            asGif && c.gifPath != null -> Output(File(c.gifPath), "$name.gif", "image/gif")
            else -> Output(File(c.resultPath), "$name.jpg", "image/jpeg")
        }
    }

    /** Copies the result into the phone's gallery: Pictures/Mirra AI, or Movies/Mirra AI for a video. */
    suspend fun saveToGallery(creation: Creation, asGif: Boolean): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val out = output(creation, asGif)
            val video = creation.videoPath != null
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, out.name)
                put(MediaStore.MediaColumns.MIME_TYPE, out.type)
                put(MediaStore.MediaColumns.RELATIVE_PATH, (if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/Mirra AI")
            }
            val resolver = context.contentResolver
            val album = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val uri = resolver.insert(album, values) ?: return@runCatching false
            resolver.openOutputStream(uri)?.use { to -> out.file.inputStream().use { it.copyTo(to) } }
            true
        }.getOrDefault(false)
    }

    /** Sends the result to [app], or without one shows Android's own list of apps. */
    fun shareIntent(creation: Creation, asGif: Boolean, app: ShareApp? = null): Intent {
        val out = output(creation, asGif)
        val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
        val file = File(shareDir, out.name)
        out.file.copyTo(file, overwrite = true)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = out.type
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return if (app != null) send.setPackage(app.packageName) else Intent.createChooser(send, "Share your creation")
    }

    /** A fresh content:// URI the camera app can write a photo into. */
    fun newCameraUri(): Uri {
        val camDir = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File(camDir, "photo_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    // ---- Mirra AI: Style preference, "My Model" saved photo, and A vs B compare card --------

    var stylePreference: StylePreference
        get() = runCatching { StylePreference.valueOf(prefs.getString("mirra.style_pref", "ALL") ?: "ALL") }
            .getOrDefault(StylePreference.ALL)
        set(v) = prefs.edit().putString("mirra.style_pref", v.name).apply()

    var onboardingDone: Boolean
        get() = prefs.getBoolean("mirra.onboarding_done", false)
        set(v) = prefs.edit().putBoolean("mirra.onboarding_done", v).apply()

    private val myModelFile get() = File(context.filesDir, "my_model.jpg")

    var myModelPath: String?
        get() = prefs.getString("mirra.my_model_path", null)?.takeIf { File(it).exists() }
        private set(v) = prefs.edit().apply {
            if (v == null) remove("mirra.my_model_path") else putString("mirra.my_model_path", v)
        }.apply()

    suspend fun saveMyModel(bitmap: Bitmap): String = withContext(Dispatchers.IO) {
        val f = myModelFile
        f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        myModelPath = f.absolutePath
        f.absolutePath
    }

    fun clearMyModel() {
        myModelFile.delete()
        myModelPath = null
    }

    /** Renders a clean editorial 4:5 side-by-side "A vs B · Mirra AI" poll card for WhatsApp/IG sharing. */
    suspend fun exportCompareIntent(left: Creation, right: Creation): Intent? = withContext(Dispatchers.IO) {
        runCatching {
            val bmpA = BitmapFactory.decodeFile(left.resultPath) ?: return@withContext null
            val bmpB = BitmapFactory.decodeFile(right.resultPath) ?: return@withContext null
            val w = 1080
            val h = 1350
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(Color.parseColor("#FAF8F5"))

            val pad = 36f
            val gap = 20f
            val top = 128f
            val bottom = h - 108f
            val halfW = (w - pad * 2 - gap) / 2f
            val leftRect = RectF(pad, top, pad + halfW, bottom)
            val rightRect = RectF(pad + halfW + gap, top, w - pad, bottom)

            fun drawCenterCrop(src: Bitmap, dst: RectF) {
                val srcRatio = src.width.toFloat() / src.height.toFloat()
                val dstRatio = dst.width() / dst.height()
                val srcRect = if (srcRatio > dstRatio) {
                    val newW = (src.height * dstRatio).toInt()
                    val x = (src.width - newW) / 2
                    Rect(x, 0, x + newW, src.height)
                } else {
                    val newH = (src.width / dstRatio).toInt()
                    val y = ((src.height - newH) * 0.25f).toInt().coerceAtLeast(0)
                    Rect(0, y, src.width, (y + newH).coerceAtMost(src.height))
                }
                canvas.drawBitmap(src, srcRect, dst, Paint(Paint.FILTER_BITMAP_FLAG))
            }

            drawCenterCrop(bmpA, leftRect)
            drawCenterCrop(bmpB, rightRect)

            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#171614")
                textSize = 46f
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("Which look?  A  or  B", w / 2f, 84f, titlePaint)

            val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#D9171614") }
            val badgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 34f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            listOf("A" to leftRect, "B" to rightRect).forEach { (label, r) ->
                val cx = r.left + 44f
                val cy = r.top + 44f
                canvas.drawCircle(cx, cy, 28f, badgeBg)
                canvas.drawText(label, cx, cy + 12f, badgeText)
            }

            val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#70695F")
                textSize = 28f
                typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("Styled with Mirra AI", w / 2f, h - 44f, footerPaint)

            val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
            val file = File(shareDir, "Mirra_Compare_${System.currentTimeMillis()}.jpg")
            file.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            bmpA.recycle()
            bmpB.recycle()
            out.recycle()

            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(send, "Share A vs B Poll")
        }.getOrNull()
    }
}
