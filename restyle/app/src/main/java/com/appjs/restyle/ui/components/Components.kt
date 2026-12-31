package com.appjs.restyle.ui.components

import android.animation.ValueAnimator
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.appjs.restyle.R
import com.appjs.restyle.data.Covers
import com.appjs.restyle.data.StyleTemplate
import com.appjs.restyle.data.creditsLabel
import com.appjs.restyle.ui.theme.RColors
import com.appjs.restyle.ui.theme.RIcons
import kotlin.math.roundToInt
import kotlinx.coroutines.async

private val ButtonShape = RoundedCornerShape(50)

/** Dark at the bottom of a picture, so white text on it stays readable, even over lettering in the picture. */
val PhotoShade = Brush.verticalGradient(0f to Color.Transparent, 0.5f to Color(0xD90A0A0C), 1f to Color(0xF50A0A0C))

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    icon: ImageVector? = null,
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        shape = ButtonShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = RColors.Brand,
            contentColor = RColors.OnBrand,
            disabledContainerColor = if (loading) RColors.Brand else RColors.Raised,
            disabledContentColor = if (loading) RColors.OnBrand else RColors.Muted,
        ),
        modifier = modifier.fillMaxWidth().height(56.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(color = RColors.OnBrand, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
        } else {
            ButtonContent(text, icon)
        }
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    height: Dp = 56.dp,
) {
    OutlinedButton(
        onClick = onClick,
        shape = ButtonShape,
        border = BorderStroke(1.dp, RColors.BorderStrong),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = RColors.Ink),
        modifier = modifier.height(height),
    ) { ButtonContent(text, icon) }
}

@Composable
private fun RowScope.ButtonContent(text: String, icon: ImageVector?) {
    if (icon != null) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
    }
    Text(text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
}

@Composable
fun NavIconButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier.size(48.dp)) {
        Icon(icon, contentDescription = label, tint = RColors.Ink, modifier = Modifier.size(24.dp))
    }
}

/** Small rounded label, e.g. "Trending", "2 coins". */
@Composable
fun Pill(
    text: String,
    background: Color,
    content: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    height: Dp = 26.dp,
    fontSize: Int = 12,
) {
    Surface(color = background, contentColor = content, shape = RoundedCornerShape(50), modifier = modifier.height(height)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 9.dp),
        ) {
            if (icon != null) Icon(icon, null, modifier = Modifier.size(12.dp))
            Text(text, fontSize = fontSize.sp, fontWeight = FontWeight.Bold, color = content)
        }
    }
}

/** A round 44dp button: on a photo ([onPhoto], see-through black) or on the background. */
@Composable
fun RoundButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    onPhoto: Boolean = false,
    enabled: Boolean = true,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = if (onPhoto) RColors.Scrim else RColors.Raised,
        contentColor = RColors.Ink,
        modifier = modifier.size(size).semantics { contentDescription = label },
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, null, modifier = Modifier.size(22.dp)) }
    }
}

/** The balance in coins; opens the top-ups or the plans. */
@Composable
fun CreditsChip(credits: Int, unlimited: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit = {}) {
    Surface(
        onClick = onClick,
        color = RColors.Surface,
        contentColor = RColors.Ink,
        border = BorderStroke(1.dp, RColors.Border),
        shape = RoundedCornerShape(50),
        modifier = modifier.height(44.dp).semantics { contentDescription = if (unlimited) "Unlimited plan" else "${creditsLabel(credits)}, get more" },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 14.dp),
        ) {
            Icon(RIcons.Coin, null, tint = RColors.Brand, modifier = Modifier.size(16.dp))
            Text(if (unlimited) "Unlimited" else "$credits", fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** The app icon, drawn small next to the name. */
@Composable
fun AppMark(size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * 0.27f)).background(RColors.Brand),
        contentAlignment = Alignment.Center,
    ) {
        // the icon's artwork is 108 wide, of which launchers show the middle 72
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(size * 1.5f))
    }
}

/**
 * One picture before and after, split at [split] (0 = all after, 1 = all before) with a line between.
 * Both pictures fill the same box.
 */
@Composable
private fun BeforeAfter(before: Painter, after: Painter, split: Float, modifier: Modifier = Modifier) {
    Box(modifier.clipToBounds()) {
        Image(before, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = SplitAlignment)
        Image(
            after,
            null,
            Modifier.fillMaxSize().drawWithContent {
                clipRect(left = size.width * split) { this@drawWithContent.drawContent() }
            },
            contentScale = ContentScale.Crop,
            alignment = SplitAlignment,
        )
        Canvas(Modifier.fillMaxSize()) {
            val x = size.width * split
            drawLine(RColors.Brand, Offset(x, 0f), Offset(x, size.height), strokeWidth = 3.dp.toPx())
        }
    }
}

/**
 * [BeforeAfter] with a handle to drag the line sideways, from anywhere on the picture. It moves [split]
 * itself; [onMove] says the person has done so. [handleAt] is how far down the handle sits (0 to 1): by
 * default below the face.
 */
@Composable
fun SplitSlider(
    before: Painter,
    after: Painter,
    split: MutableFloatState,
    description: String,
    modifier: Modifier = Modifier,
    handleAt: Float = 0.72f,
    onMove: () -> Unit = {},
) {
    val moved by rememberUpdatedState(onMove)
    fun moveTo(v: Float) {
        moved()
        split.floatValue = v.coerceIn(SPLIT_MIN, 1f - SPLIT_MIN)
    }
    BoxWithConstraints(
        modifier
            .pointerInput(split) {
                detectHorizontalDragGestures { change, dx ->
                    change.consume()
                    moveTo(split.floatValue + dx / size.width)
                }
            }
            .semantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(split.floatValue, 0f..1f)
                setProgress { moveTo(it); true }
            },
    ) {
        BeforeAfter(before, after, split.floatValue, Modifier.fillMaxSize())
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset { IntOffset((maxWidth.toPx() * split.floatValue - 24.dp.toPx()).roundToInt(), (maxHeight.toPx() * (handleAt - 0.5f)).roundToInt()) }
                .size(48.dp)
                .background(RColors.Brand, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(RIcons.Compare, null, tint = RColors.OnBrand, modifier = Modifier.size(24.dp)) }
    }
}

/** How close to an edge the line stops, so its handle stays in reach. */
const val SPLIT_MIN = 0.08f

/** Keeps faces in view when the box is wider than the picture. */
private val SplitAlignment = BiasAlignment(0f, -0.4f)

/** The example photo that ships with the app and what Paris Golden Hour made of it. */
@Composable
fun SampleBeforeAfter(modifier: Modifier = Modifier) = SplitSlider(
    painterResource(R.drawable.sample_before),
    painterResource(R.drawable.sample_after),
    split = rememberSaveable { mutableFloatStateOf(0.5f) },
    description = "A portrait photo and the same photo in Paris Golden Hour. Slide to compare",
    modifier = modifier,
)

/** The sun-and-hills illustration used on the Anime Watercolor cards. */
@Composable
fun HillsArt(modifier: Modifier = Modifier, sunRadiusFraction: Float = 0.12f) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawCircle(
            Color(0xFFF2D27A).copy(alpha = 0.85f),
            radius = w * sunRadiusFraction,
            center = Offset(w * 0.72f, h * 0.26f),
        )
        val back = Path().apply {
            moveTo(0f, h); lineTo(w * 0.3f, h * 0.55f); lineTo(w * 0.53f, h * 0.76f)
            lineTo(w * 0.77f, h * 0.45f); lineTo(w, h * 0.7f); lineTo(w, h); close()
        }
        drawPath(back, Color(0xFF4E7A5C))
        val front = Path().apply {
            moveTo(0f, h); lineTo(w * 0.26f, h * 0.82f); lineTo(w * 0.52f, h * 0.9f)
            lineTo(w * 0.74f, h * 0.77f); lineTo(w, h * 0.86f); lineTo(w, h); close()
        }
        drawPath(front, Color(0xFF7FA67F))
    }
}

/**
 * The style's cover picture, cropped to fill [modifier]. Draws nothing until it has loaded (or if the
 * style has no cover), so put it over the card's colour, which then stays as the placeholder. [moving]: play
 * its GIF over the still, for a style that has one, unless the phone's animations are turned off.
 */
@Composable
fun StyleCover(
    t: StyleTemplate,
    modifier: Modifier = Modifier,
    moving: Boolean = false,
    alignment: Alignment = Alignment.Center,
) {
    val url = t.coverUrl ?: return
    var image by remember(url) { mutableStateOf(Covers.cached(url)) }
    LaunchedEffect(url) { if (image == null) image = Covers.load(url) }
    image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, alignment = alignment, modifier = modifier) }

    val gifUrl = t.coverGifUrl?.takeIf { moving && ValueAnimator.areAnimatorsEnabled() } ?: return
    var gif by remember(gifUrl) { mutableStateOf<String?>(null) }
    LaunchedEffect(gifUrl) { gif = Covers.onDiskPath(gifUrl) }
    gif?.let { GifPicture(it, null, modifier) }
}

/** A style's before photo (null unless it shows as a split) and cover. */
private class Pictures(val before: ImageBitmap?, val after: ImageBitmap?)

/**
 * What the style does to a photo: its before photo and cover as a split when the two line up
 * ([StyleTemplate.samePose]), or else the cover alone, for a [BeforeInset] to go over. Both halves of a
 * split appear together; until then only the style's colour shows.
 */
@Composable
fun StylePreview(t: StyleTemplate, modifier: Modifier = Modifier) {
    val beforeUrl = t.beforeUrl.takeIf { t.samePose }
    val coverUrl = t.coverUrl
    var pictures by remember(beforeUrl, coverUrl) {
        val before = beforeUrl?.let(Covers::cached)
        val after = coverUrl?.let(Covers::cached)
        mutableStateOf(if (after == null || (beforeUrl != null && before == null)) null else Pictures(before, after))
    }
    LaunchedEffect(beforeUrl, coverUrl) {
        if (pictures == null) {
            val before = async { beforeUrl?.let { Covers.load(it) } }
            val after = async { coverUrl?.let { Covers.load(it) } }
            pictures = Pictures(before.await(), after.await())
        }
    }
    Box(modifier.background(t.color)) {
        val before = pictures?.before
        val after = pictures?.after
        when {
            after == null -> Unit
            before == null -> Image(after, t.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = SplitAlignment)
            else -> SplitSlider(
                remember(before) { BitmapPainter(before) },
                remember(after) { BitmapPainter(after) },
                split = rememberSaveable(t.id) { mutableFloatStateOf(0.5f) },
                description = "A photo, and the same photo in ${t.name}. Slide to compare",
                modifier = Modifier.fillMaxSize(),
                handleAt = 0.54f, // between the mouth and "Add your photo"
            )
        }
    }
}

/**
 * The photo the style's cover was made from, small, to lay over a corner of the cover. Draws nothing until
 * it has loaded, or if the style has no before photo.
 */
@Composable
fun BeforeInset(t: StyleTemplate, width: Dp, modifier: Modifier = Modifier) {
    val url = t.beforeUrl ?: return
    var image by remember(url) { mutableStateOf(Covers.cachedSmall(url)) }
    LaunchedEffect(url) { if (image == null) image = Covers.loadSmall(url) }
    val photo = image ?: return
    val corner = width * 0.18f
    Box(
        modifier
            .size(width, width * 1.25f)
            .background(RColors.Background, RoundedCornerShape(corner))
            .padding(3.dp)
            .clip(RoundedCornerShape(corner - 3.dp))
            .clearAndSetSemantics {}, // the screen already names the style
    ) {
        Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = SplitAlignment)
        Text(
            "Before",
            fontSize = 12.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(4.dp)
                .background(RColors.Scrim, RoundedCornerShape(50))
                .padding(horizontal = 5.dp, vertical = 2.dp),
        )
    }
}
