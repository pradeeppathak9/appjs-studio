package com.appjs.restyle.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

interface ImageGenerator {
    /** Produces a styled image from [photos] (slot name to picture, in the style's order) at [ratio]. Runs off the main thread. [onCharged] gets the
     *  user's balance as soon as the server accepts (and charges) the run, before the image is ready. */
    suspend fun generate(
        photos: List<Pair<String, Bitmap>>,
        template: StyleTemplate,
        ratio: OutputRatio,
        options: Map<String, String>,
        onCharged: (credits: Int) -> Unit = {},
    ): Generated
}

/** Runs the style's template on AppJs Studio: sends every photo whole (uncropped) so faces and
 *  framing stay intact, and passes the user's chosen [ratio] as `aspect_ratio` for image styles. */
class ApiImageGenerator(private val api: ApiClient) : ImageGenerator {
    override suspend fun generate(
        photos: List<Pair<String, Bitmap>>,
        template: StyleTemplate,
        ratio: OutputRatio,
        options: Map<String, String>,
        onCharged: (credits: Int) -> Unit,
    ): Generated {
        return api.generate(
            templateSlug = template.id,
            photos = photos,
            options = options,
            video = template.video,
            aspectRatio = if (template.video) null else ratio.label,
            onCharged = onCharged,
        )
    }
}

object ImageUtils {
    /** Decodes [uri] (EXIF-rotated) as a software bitmap no larger than [maxSide]. */
    suspend fun decode(context: Context, uri: Uri, maxSide: Int = 1600): Bitmap = withContext(Dispatchers.IO) {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            if (longest > maxSide) {
                val s = maxSide.toFloat() / longest
                decoder.setTargetSize((info.size.width * s).roundToInt(), (info.size.height * s).roundToInt())
            }
        }
    }

    fun cropToRatio(src: Bitmap, ratio: OutputRatio): Bitmap {
        val target = ratio.w.toFloat() / ratio.h
        val current = src.width.toFloat() / src.height
        val rect = if (current > target) {
            val w = (src.height * target).roundToInt()
            Rect((src.width - w) / 2, 0, (src.width - w) / 2 + w, src.height)
        } else {
            val h = (src.width / target).roundToInt()
            // Top-biased portrait crop preserves heads/faces when tall photos are cropped to 1:1 or 4:5
            val top = ((src.height - h) * 0.15f).roundToInt().coerceIn(0, (src.height - h).coerceAtLeast(0))
            Rect(0, top, src.width, top + h)
        }
        val out = Bitmap.createBitmap(rect.width(), rect.height(), Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, rect, Rect(0, 0, rect.width(), rect.height()), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }
}
