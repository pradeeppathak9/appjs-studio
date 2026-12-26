package com.appjs.restyle.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

/** A style the user can apply to a photo: a template of the app in AppJs Studio. [id] is its slug. */
data class StyleTemplate(
    val id: String,
    val name: String,
    val meta: String,
    val category: String,
    val color: Color,
    val credits: Int,
    val isNew: Boolean = false,
    /** Tagged `trending` in Studio: one of the big cards at the top of Home. */
    val trending: Boolean = false,
    val subtitle: String = "",
    /** The style's cover picture (a path under the API base url), or null if it has none. */
    val coverUrl: String? = null,
    /** The cover as a GIF, when Studio wants it moving on Home. */
    val coverGifUrl: String? = null,
    /** The photo the cover was made from, for a before/after split; null if the style has none. */
    val beforeUrl: String? = null,
    /** Tagged [SPLIT_TAG] in Studio: its two pictures line up, so they show as one with a line to drag. */
    val samePose: Boolean = false,
    /** The photos it takes, one picker each, in the order the server gives them. */
    val slots: List<PhotoSlot> = listOf(PhotoSlot("photo", "Your photo")),
    /** Its finished pictures can be turned into a GIF, as set in Studio. */
    val gif: Boolean = false,
    /** It makes a short video instead of a picture. */
    val video: Boolean = false,
    /** What else the person can set, such as a mood or a name. */
    val options: List<StyleOption> = emptyList(),
) {
    /** The slot whose photo stands for the whole creation: the first one that must be filled. */
    val mainSlot: Int get() = slots.indexOfFirst { it.required }.coerceAtLeast(0)
}

/** One photo a style takes: [name] is what the server calls it, [label] what the person sees. */
data class PhotoSlot(val name: String, val label: String, val required: Boolean = true)

/** A value the person can change before a run: one of [choices], or short text when there are none. */
data class StyleOption(val name: String, val label: String, val initial: String, val maxLength: Int, val choices: List<String>)

enum class OutputRatio(val label: String, val hint: String, val w: Int, val h: Int) {
    Square("1:1", "Post", 1, 1),
    Portrait("4:5", "Portrait", 4, 5),
    Story("9:16", "Story", 9, 16),
}

/** One picture or video the user has made. */
data class Creation(
    val id: String,
    val templateId: String,
    val ratio: OutputRatio,
    val originalPath: String,
    val resultPath: String,
    val createdAt: Long,
    /** The server's job id, for reporting the image (null for creations saved before it was kept). */
    val jobId: String? = null,
    /** The account it was made with: each account sees only its own creations on a shared phone. */
    val userId: String? = null,
    /** The video, for a style that makes one; [resultPath] is then its first frame. */
    val videoPath: String? = null,
    /** The picture as a GIF, once it has been made. */
    val gifPath: String? = null,
)

/** What a run made and the server job that made it: [image], or the first frame of [media] when that's a video or GIF. */
class Generated(val image: android.graphics.Bitmap, val jobId: String, val media: Media? = null)

/** A downloaded result that moves. */
class Media(val file: java.io.File, val isVideo: Boolean)

/**
 * The app's styles, as last loaded from the server (observable by Compose). The server decides which
 * styles exist, their order, price, category, photos and options, so a new one needs no app update;
 * [hints] only add the design's colour, and a category to styles that have none in Studio.
 */
object Templates {
    var all by mutableStateOf<List<StyleTemplate>>(emptyList())

    val categories: List<String> get() = listOf("All") + all.map { it.category }.distinct()

    fun byId(id: String?): StyleTemplate? = all.firstOrNull { it.id == id }

    /** The first style (the dashboard order puts it first), or a placeholder while nothing is loaded. */
    val first: StyleTemplate get() = all.firstOrNull() ?: PLACEHOLDER

    /** The big cards at the top of Home: the styles tagged for it in Studio, else the first style. */
    val trending: List<StyleTemplate> get() = all.filter { it.trending }.take(MAX_TRENDING).ifEmpty { all.take(1) }

    private val PLACEHOLDER = StyleTemplate("", "Style", "", "All", Color(0xFF2F4B3A), 0)

    private data class Hint(val category: String, val meta: String, val color: Color, val isNew: Boolean = false)

    private val hints = mapOf(
        "ghibli-style" to Hint("Anime", "Anime · Hand-painted", Color(0xFF3C5A3A)),
        "anime-watercolor" to Hint("Anime", "Anime · Popular", Color(0xFF2F4B3A)),
        "80s-style" to Hint("Retro", "Retro · Synthwave", Color(0xFF3B1F5C)),
        "80s-retro" to Hint("Retro", "Retro · Synthwave", Color(0xFF3B1F5C)),
        "oil-portrait" to Hint("Painting", "Painting · Classic", Color(0xFF7A3B1D)),
        "comic-pop" to Hint("Cartoon", "Cartoon · Bold ink", Color(0xFF1E3A5F)),
        "clay-figure" to Hint("3D", "3D · Playful", Color(0xFF8A4B2E), isNew = true),
        "pixel-art" to Hint("Retro", "Retro · 16-bit", Color(0xFF24364F)),
        "90s-film" to Hint("Retro", "Retro · Grainy", Color(0xFF5A4632), isNew = true),
        "cyber-neon" to Hint("3D", "3D · Night city", Color(0xFF2B1640)),
        "new-year-2027" to Hint("Festive", "Festive · Fireworks", Color(0xFF3A2A12)),
        "lohri-bonfire" to Hint("Festive", "Festive · Bonfire", Color(0xFF5A2A14)),
        "sankranti-kites" to Hint("Festive", "Festive · Kites", Color(0xFF1F4A6B)),
        "bollywood-80s-studio" to Hint("Bollywood", "Bollywood · 80s studio", Color(0xFF5C1F22)),
        "bollywood-poster" to Hint("Bollywood", "Bollywood · Film poster", Color(0xFF1C3A40)),
        "black-saree" to Hint("Bollywood", "Bollywood · Portrait", Color(0xFF2A2420)),
        "wedding-guest-look" to Hint("Wedding", "Wedding · Guest look", Color(0xFF5A3320)),
        "pre-wedding-film" to Hint("Wedding", "Wedding · Film still", Color(0xFF4A4A2E)),
        "y2k-digicam" to Hint("Retro", "Retro · Flash photo", Color(0xFF4A3B2E)),
        "decade-portrait" to Hint("Retro", "Retro · 90s college", Color(0xFF5A3A28)),
        "neon-city-poster" to Hint("Retro", "Retro · Poster", Color(0xFF5C1F4A)),
        "chibi-box" to Hint("3D", "3D · Boxed toy", Color(0xFF1F4A7A)),
        "funny-caricature" to Hint("Cartoon", "Cartoon · Caricature", Color(0xFF4A4030)),
    )

    // The tags this app acts on; it ignores any other (Studio's docs/APPS_API.md, "Tags").
    private const val SPLIT_TAG = "before-after-split"
    private const val NEW_TAG = "new"
    private const val TRENDING_TAG = "trending"
    private const val MAX_TRENDING = 5

    private val palette = listOf(
        Color(0xFF2F4B3A), Color(0xFF3B1F5C), Color(0xFF7A3B1D), Color(0xFF1E3A5F),
        Color(0xFF8A4B2E), Color(0xFF24364F), Color(0xFF5A4632), Color(0xFF2B1640),
    )

    fun fromApi(o: JSONObject): StyleTemplate {
        val slug = o.getString("slug")
        val description = o.str("description").orEmpty()
        val hint = hints[slug]
        val tags = o.optJSONArray("tags").strings()
        return StyleTemplate(
            id = slug,
            name = o.getString("title"),
            meta = hint?.meta ?: description.ifEmpty { "Style" },
            category = o.str("category")?.ifBlank { null } ?: hint?.category ?: "More",
            color = hint?.color ?: palette[abs(slug.hashCode()) % palette.size],
            credits = o.optInt("credit_cost", 1),
            isNew = NEW_TAG in tags || hint?.isNew ?: false,
            trending = TRENDING_TAG in tags,
            subtitle = description,
            coverUrl = o.str("cover_url"),
            coverGifUrl = o.str("cover_gif_url"),
            beforeUrl = o.str("before_url"),
            samePose = SPLIT_TAG in tags,
            gif = o.optBoolean("gif"),
            video = o.str("media_type") == "video",
            slots = o.getJSONArray("inputs").objects().map {
                val name = it.getString("name")
                PhotoSlot(name, it.str("label")?.ifBlank { null } ?: name, it.optBoolean("required", true))
            },
            options = o.optJSONArray("variables").objects().map {
                val name = it.getString("name")
                val choices = it.optJSONArray("choices").strings()
                val default = it.str("default").orEmpty()
                StyleOption(
                    name = name,
                    label = it.str("label")?.ifBlank { null } ?: name,
                    // the server takes nothing but a choice where there are choices
                    initial = if (choices.isEmpty() || default in choices) default else choices.first(),
                    maxLength = it.optInt("max_length", 100),
                    choices = choices,
                )
            },
        )
    }

    private fun JSONArray?.objects(): List<JSONObject> = this?.let { a -> (0 until a.length()).map(a::getJSONObject) }.orEmpty()

    private fun JSONArray?.strings(): List<String> = this?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()
}

/** A subscription plan offered by the app (from the server). On Play, [price] becomes Play's price. */
data class Plan(
    val id: String,
    val slug: String,
    val title: String,
    val price: String,
    val period: String,
    val creditsPerMonth: Int,
    val note: String,
    val badge: String? = null,
    val trialEnabled: Boolean = false,
    val trialDays: Int = 0,
    val trialCredits: Int = 0,
    /** The paid trial's price (e.g. "₹49"): a user's first subscription starts with it. */
    val trialPrice: String = "",
    /** The Play subscription and base plan the plan is sold as on Android (null: not on Play). */
    val playProductId: String? = null,
    val playBasePlanId: String? = null,
) {
    companion object {
        fun fromApi(o: JSONObject) = Plan(
            id = o.getString("id"),
            slug = o.getString("slug"),
            title = o.getString("name"),
            price = formatPrice(o.getInt("price_minor"), o.optString("currency", "INR")),
            period = o.optString("billing_period", "month"),
            creditsPerMonth = o.optInt("credits_per_month"),
            note = o.str("description").orEmpty(),
            badge = o.str("badge"),
            trialEnabled = o.optBoolean("trial_enabled"),
            trialDays = o.optInt("trial_days"),
            trialCredits = o.optInt("trial_credits"),
            trialPrice = formatPrice(o.optInt("trial_price_minor"), o.optString("currency", "INR")),
            playProductId = o.str("google_play_product_id"),
            playBasePlanId = o.str("google_play_base_plan_id"),
        )

        fun formatPrice(minor: Int, currency: String): String {
            val symbol = when (currency) { "INR" -> "₹"; "USD" -> "$"; "EUR" -> "€"; else -> "$currency " }
            val nf = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-IN")).apply {
                minimumFractionDigits = if (minor % 100 == 0) 0 else 2
                maximumFractionDigits = 2
            }
            return symbol + nf.format(minor / 100.0)
        }
    }
}

/** People see credits as coins: "1 coin", "500 coins". The API and the code call them credits. */
fun creditsLabel(n: Int) = if (n == 1) "1 coin" else "${NumberFormat.getIntegerInstance(Locale.forLanguageTag("en-IN")).format(n)} coins"

/** Coins someone can buy at once (from the server): [step], 2 × [step], … up to [max]. */
data class TopUpOffer(val step: Int, val max: Int, val creditPriceMinor: Int, val currency: String) {
    val amounts: List<Int> get() = (step..max step step).toList()

    fun price(credits: Int): String = Plan.formatPrice(credits * creditPriceMinor, currency)
}

/**
 * A payment shown as a QR code: [amount] is charged now, [terms] says what for. [link] is null while Razorpay
 * makes it; an [expired] code needs a new one. [autopay]: whoever scans it also pays the renewals.
 */
data class QrPayment(
    val amount: String,
    val terms: String,
    val autopay: Boolean,
    val link: String? = null,
    val expired: Boolean = false,
)
