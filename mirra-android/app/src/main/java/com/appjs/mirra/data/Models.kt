package com.appjs.mirra.data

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
    /** Tagged `travel` in Studio (or category Travel): appears in the Travel tab (and stays in Styles). */
    val travel: Boolean = false,
    /** Tagged `travel-anywhere` in Studio: shown as the hero card at the top of the Travel tab. */
    val travelAnywhere: Boolean = false,
    /** Tagged `try-on` in Studio (or 2+ photo slots): the hero "Try Any Outfit" template. */
    val tryOn: Boolean = false,
    /** Tagged `model-studio` in Studio: hidden from Lookbook grid, opened from "Set your Model photo". */
    val modelStudio: Boolean = false,
    /** Raw Studio tags (lowercased), used for Women/Men style filtering. */
    val tags: Set<String> = emptySet(),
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

enum class StylePreference(val label: String, val tag: String?) {
    ALL("All", null),
    WOMEN("Women", "women"),
    MEN("Men", "men"),
}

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

    /** Non-travel, non-try-on, non-model-studio lookbook styles shown in the main grid. */
    val styles: List<StyleTemplate> get() = all.filter { !it.tryOn && !it.modelStudio }

    /** The hero 2-slot "Try Any Outfit" template (discovered dynamically by tag or 2+ slots). */
    val tryOnHero: StyleTemplate? get() = all.firstOrNull { it.tryOn } ?: all.firstOrNull { it.slots.size >= 2 }

    /** Dedicated AI Studio Model creator template (tagged `model-studio` in Studio). */
    val modelStudioTemplate: StyleTemplate? get() = all.firstOrNull { it.modelStudio }

    fun lookbooks(pref: StylePreference): List<StyleTemplate> = styles.filter { t ->
        val tag = pref.tag ?: return@filter true
        t.tags.isEmpty() || tag in t.tags || ("women" !in t.tags && "men" !in t.tags)
    }

    fun categoriesFor(pref: StylePreference): List<String> =
        listOf("All") + lookbooks(pref).map { it.category }.distinct()

    val categories: List<String> get() = listOf("All") + styles.map { it.category }.distinct()

    fun byId(id: String?): StyleTemplate? = all.firstOrNull { it.id == id }

    /** The first style (the dashboard order puts it first), or a placeholder while nothing is loaded. */
    val first: StyleTemplate get() = all.firstOrNull() ?: PLACEHOLDER

    /** The big cards at the top of Home: the styles tagged for it in Studio, else the first style. */
    val trending: List<StyleTemplate> get() = all.filter { it.trending }.take(MAX_TRENDING).ifEmpty { all.take(1) }

    /** The generic "Travel Anywhere" hero template for the Travel tab, if present. */
    val travelHero: StyleTemplate? get() = all.firstOrNull { it.travelAnywhere }

    /** Curated destination templates for the Travel tab. */
    val travelDestinations: List<StyleTemplate> get() = all.filter { it.travel && !it.travelAnywhere }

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
    private const val TRAVEL_TAG = "travel"
    private const val TRAVEL_ANYWHERE_TAG = "travel-anywhere"
    private const val TRY_ON_TAG = "try-on"
    private const val MODEL_STUDIO_TAG = "model-studio"
    private const val MAX_TRENDING = 5

    private val palette = listOf(
        Color(0xFF2F4B3A), Color(0xFF3B1F5C), Color(0xFF7A3B1D), Color(0xFF1E3A5F),
        Color(0xFF8A4B2E), Color(0xFF24364F), Color(0xFF5A4632), Color(0xFF2B1640),
    )

    fun fromApi(o: JSONObject): StyleTemplate {
        val slug = o.getString("slug")
        val description = o.str("description").orEmpty()
        val hint = hints[slug]
        val tags = o.optJSONArray("tags").strings().mapTo(HashSet()) { it.lowercase(Locale.US) }
        val category = o.str("category")?.ifBlank { null } ?: hint?.category ?: "More"
        val parsedSlots = o.optJSONArray("inputs")?.let { arr ->
            (0 until arr.length()).map { i ->
                val s = arr.getJSONObject(i)
                PhotoSlot(s.getString("name"), s.optString("label").ifBlank { s.getString("name") }, s.optBoolean("required", true))
            }
        }?.ifEmpty { null } ?: listOf(PhotoSlot("photo", "Your photo"))
        return StyleTemplate(
            id = slug,
            name = o.getString("title"),
            meta = hint?.meta ?: description.ifEmpty { "Lookbook" },
            category = category,
            color = hint?.color ?: palette[abs(slug.hashCode()) % palette.size],
            credits = o.optInt("credit_cost", 1),
            isNew = NEW_TAG in tags || hint?.isNew ?: false,
            trending = TRENDING_TAG in tags,
            travel = TRAVEL_TAG in tags || category.equals("Travel", ignoreCase = true),
            travelAnywhere = TRAVEL_ANYWHERE_TAG in tags || slug == TRAVEL_ANYWHERE_TAG,
            tryOn = TRY_ON_TAG in tags || parsedSlots.size >= 2,
            modelStudio = MODEL_STUDIO_TAG in tags,
            tags = tags,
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
    /** Creations cost no coins, within the limits. */
    val unlimited: Boolean = false,
    /** ... videos too; otherwise they still cost coins. */
    val unlimitedVideos: Boolean = false,
    /** What an unlimited plan allows, e.g. "Up to 5 every 3 hours and 10 a day"; null when it has no limit. */
    val limits: String? = null,
) {
    /** How often the plan's coins come: a weekly plan's each week, every other plan's each month. */
    val creditPeriod: String get() = if (period == "week") "week" else "month"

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
            unlimited = o.optBoolean("unlimited"),
            unlimitedVideos = o.optBoolean("unlimited_videos"),
            limits = limitsText(o),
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

/** The limits of an unlimited plan in words, from a plan or the account's `unlimited`. */
private fun limitsText(o: JSONObject): String? {
    val hours = o.optInt("window_hours")
    val inWindow = o.optInt("window_limit")
    val daily = o.optInt("daily_limit")
    val parts = listOfNotNull(
        if (inWindow > 0 && hours > 0) "$inWindow every ${if (hours == 1) "hour" else "$hours hours"}" else null,
        if (daily > 0) "$daily a day" else null,
    )
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" and ", prefix = "Up to ")
}

/** The unlimited plan the user is on, and what it allows right now (`unlimited` in `GET /v1/app/me`). */
data class Unlimited(
    val videos: Boolean,
    val limits: String?,
    /** Creations left right now; null when the plan has no limit. */
    val left: Int?,
    /** ISO time the next one is possible, when none are [left]. */
    val resetsAt: String?,
) {
    companion object {
        fun fromApi(o: JSONObject) = Unlimited(
            videos = o.optBoolean("videos"),
            limits = limitsText(o),
            left = if (o.isNull("left")) null else o.optInt("left"),
            resetsAt = o.str("resets_at"),
        )
    }
}

/** When the app opens its Subscribe screen by itself (`subscribe_prompt` in `GET /v1/app`, set in Studio). */
data class SubscribePrompt(val afterLogin: Boolean = false, val onOpen: Boolean = false, val reopenMinutes: Int = 0)

/** People see credits as coins: "1 coin", "500 coins". The API and the code call them credits. */
fun creditsLabel(n: Int) = if (n == 1) "1 coin" else "${NumberFormat.getIntegerInstance(Locale.forLanguageTag("en-IN")).format(n)} coins"

/** Coins someone can buy at once (from the server): multiples of [step] from [minCredits] up to [maxCredits]. */
data class TopUpOffer(
    val step: Int,
    val max: Int,
    val creditPriceMinor: Int,
    val currency: String,
    val min: Int = step,
) {
    private fun alignUp(c: Int): Int = if (c <= step) step else ((c + step - 1) / step) * step
    private fun alignDown(c: Int): Int = (c / step) * step

    val maxCredits: Int
        get() {
            val serverMax = alignDown(max).coerceAtLeast(step)
            if (currency == "INR" && creditPriceMinor > 0) {
                val cap = alignDown(MAX_INR_MINOR / creditPriceMinor)
                if (cap >= step) return minOf(serverMax, cap)
            }
            return serverMax
        }

    val minCredits: Int
        get() {
            val serverMin = alignUp(min.coerceAtLeast(step))
            val floor = if (currency == "INR" && creditPriceMinor > 0) {
                val rs100 = alignUp((MIN_INR_MINOR + creditPriceMinor - 1) / creditPriceMinor)
                maxOf(serverMin, rs100)
            } else {
                serverMin
            }
            return floor.coerceAtMost(maxCredits)
        }

    val minRupees: Int get() = ((minCredits.toLong() * creditPriceMinor + 99L) / 100L).toInt()
    val maxRupees: Int get() = ((maxCredits.toLong() * creditPriceMinor) / 100L).toInt()
    val currencySymbol: String
        get() = when (currency) {
            "INR" -> "₹"
            "USD" -> "$"
            "EUR" -> "€"
            else -> "$currency "
        }

    fun isValid(credits: Int): Boolean = credits in minCredits..maxCredits && credits % step == 0

    fun creditsForAmount(wholeUnits: Int): Int? {
        if (wholeUnits <= 0 || creditPriceMinor <= 0) return null
        val minor = wholeUnits.toLong() * 100L
        if (minor % creditPriceMinor != 0L) return null
        val credits = (minor / creditPriceMinor).toInt()
        return credits.takeIf(::isValid)
    }

    fun validateAmount(wholeUnits: Int?): Pair<Int?, String?> {
        if (wholeUnits == null) return null to null
        val minor = wholeUnits.toLong() * 100L
        val minMinor = minCredits.toLong() * creditPriceMinor
        val maxMinor = maxCredits.toLong() * creditPriceMinor
        return when {
            minor < minMinor -> null to "Minimum top-up is ${price(minCredits)}"
            minor > maxMinor -> null to "Maximum top-up is ${price(maxCredits)}"
            else -> creditsForAmount(wholeUnits)?.let { it to null }
                ?: (null to "Enter a multiple of ${price(step)}")
        }
    }

    val presetAmounts: List<Int>
        get() {
            val candidates = buildList {
                if (creditsForAmount(minRupees) != null) add(minRupees)
                for (r in PRESET_RUPEES) {
                    if (creditsForAmount(r) != null) add(r)
                }
            }.distinct()
            if (candidates.size >= 2) return candidates
            return listOf(minCredits, minCredits + step, minCredits + 2 * step, maxCredits)
                .filter(::isValid)
                .distinct()
                .map { ((it.toLong() * creditPriceMinor) / 100L).toInt() }
                .distinct()
        }

    fun price(credits: Int): String = Plan.formatPrice(credits * creditPriceMinor, currency)

    companion object {
        private const val MIN_INR_MINOR = 10_000
        private const val MAX_INR_MINOR = 500_000
        private val PRESET_RUPEES = listOf(100, 200, 500, 1000, 2000)
    }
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
