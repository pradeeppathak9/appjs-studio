package com.appjs.wander.data

import androidx.annotation.DrawableRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.appjs.wander.R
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
    val trending: Boolean = false,
    val subtitle: String = "",
    /** The style's cover picture (a path under the API base url), or null if it has none. */
    val coverUrl: String? = null,
    /** The photo the cover was made from, for a before/after split; null if the style has none. */
    val beforeUrl: String? = null,
    /** The style keeps the photo's pose, so its two pictures line up as one split picture. */
    val samePose: Boolean = false,
    /** The drawing that ships with the app, shown while the template has no cover in Studio. */
    @DrawableRes val art: Int? = null,
) {
    val hasPicture get() = coverUrl != null || art != null
}

enum class OutputRatio(val label: String, val hint: String, val w: Int, val h: Int) {
    Square("1:1", "Post", 1, 1),
    Portrait("4:5", "Portrait", 4, 5),
    Story("9:16", "Story", 9, 16),
}

/** One generated image the user has made. */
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
)

/** A styled image and the server job that made it. */
class Generated(val image: android.graphics.Bitmap, val jobId: String)

/**
 * The app's styles, as last loaded from the server (observable by Compose). The server decides which
 * styles exist, their order and price; [hints] only add the design's colour and category.
 */
object Templates {
    var all by mutableStateOf<List<StyleTemplate>>(emptyList())

    val categories: List<String> get() = listOf("All") + all.map { it.category }.distinct()

    fun byId(id: String?): StyleTemplate? = all.firstOrNull { it.id == id }

    /** The first style (the dashboard order puts it first), or a placeholder while nothing is loaded. */
    val trending: StyleTemplate get() = all.firstOrNull { it.trending } ?: all.firstOrNull() ?: PLACEHOLDER

    private val PLACEHOLDER = StyleTemplate("", "Place", "", "All", Color(0xFF2F4B3A), 0)

    private data class Hint(val category: String, val meta: String, val color: Color, val art: Int, val isNew: Boolean = false)

    private val hints = mapOf(
        "ladakh-bike-trip" to Hint("India", "Pangong Lake", Color(0xFFB0714A), R.drawable.art_ladakh_bike_trip),
        "kashmir-snow" to Hint("India", "Gulmarg", Color(0xFF6F9FC2), R.drawable.art_kashmir_snow),
        "goa-sunset" to Hint("India", "Palm beach", Color(0xFFC9553A), R.drawable.art_goa_sunset),
        "kerala-houseboat" to Hint("India", "Backwaters", Color(0xFF1F7F86), R.drawable.art_kerala_houseboat),
        "taj-sunrise" to Hint("India", "Agra", Color(0xFFB9764C), R.drawable.art_taj_sunrise),
        "jaipur-pink-city" to Hint("India", "Hawa Mahal", Color(0xFFB9524F), R.drawable.art_jaipur_pink_city),
        "paris-evening" to Hint("World", "France", Color(0xFF6B4F87), R.drawable.art_paris_evening),
        "swiss-train" to Hint("World", "Switzerland", Color(0xFF3F8F52), R.drawable.art_swiss_train),
        "dubai-desert" to Hint("World", "UAE", Color(0xFFB4642F), R.drawable.art_dubai_desert),
        "bali-gates" to Hint("World", "Indonesia", Color(0xFF4E6F5E), R.drawable.art_bali_gates),
        "japan-bloom" to Hint("World", "Mount Fuji", Color(0xFF5B7DB1), R.drawable.art_japan_bloom),
        "travel-poster" to Hint("My trip", "Vintage print", Color(0xFFB86E1E), R.drawable.art_travel_poster),
        "vintage-postcard" to Hint("My trip", "With a postmark", Color(0xFF3E8A78), R.drawable.art_vintage_postcard),
        "travel-journal" to Hint("My trip", "Scrapbook page", Color(0xFF56745F), R.drawable.art_travel_journal),
        "travel-stamps" to Hint("My trip", "Ink stamps", Color(0xFF8F5673), R.drawable.art_travel_stamps),
        "film-roll" to Hint("My trip", "35mm strip", Color(0xFF3A3F4A), R.drawable.art_film_roll),
    )

    /** The templates that keep the photo itself and work on its paper, print or page. */
    private val samePose = setOf("film-roll")

    private val palette = listOf(
        Color(0xFF2F4B3A), Color(0xFF3B1F5C), Color(0xFF7A3B1D), Color(0xFF1E3A5F),
        Color(0xFF8A4B2E), Color(0xFF24364F), Color(0xFF5A4632), Color(0xFF2B1640),
    )

    fun fromApi(o: JSONObject, first: Boolean): StyleTemplate {
        val slug = o.getString("slug")
        val description = o.str("description").orEmpty()
        val hint = hints[slug]
        return StyleTemplate(
            id = slug,
            name = o.getString("title"),
            meta = hint?.meta ?: description.ifEmpty { "Template" },
            category = hint?.category ?: "More",
            color = hint?.color ?: palette[abs(slug.hashCode()) % palette.size],
            credits = o.optInt("credit_cost", 1),
            isNew = hint?.isNew ?: false,
            trending = first,
            subtitle = description,
            coverUrl = o.str("cover_url"),
            beforeUrl = o.str("before_url"),
            samePose = slug in samePose,
            art = hint?.art,
        )
    }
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

fun creditsLabel(n: Int) = if (n == 1) "1 credit" else "$n credits"
