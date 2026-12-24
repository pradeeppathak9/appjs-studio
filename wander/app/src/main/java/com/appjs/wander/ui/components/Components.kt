package com.appjs.wander.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.appjs.wander.R
import com.appjs.wander.data.Covers
import com.appjs.wander.data.StyleTemplate
import com.appjs.wander.data.creditsLabel
import com.appjs.wander.ui.theme.FootShape
import com.appjs.wander.ui.theme.WColors
import com.appjs.wander.ui.theme.WIcons
import kotlinx.coroutines.async

private val ButtonShape = FootShape

/** Dark at the bottom of a picture, so white text on it stays readable, even over lettering in the picture. */
val PhotoShade = Brush.verticalGradient(0f to Color.Transparent, 0.5f to Color(0xC010231F), 1f to Color(0xF010231F))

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
            containerColor = WColors.Brand,
            contentColor = WColors.OnBrand,
            disabledContainerColor = if (loading) WColors.Brand else WColors.Border,
            disabledContentColor = if (loading) WColors.OnBrand else WColors.Muted,
        ),
        modifier = modifier.fillMaxWidth().height(56.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(color = WColors.OnBrand, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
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
        border = BorderStroke(1.dp, WColors.Border),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = WColors.Surface, contentColor = WColors.Ink),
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
        Icon(icon, contentDescription = label, tint = WColors.Ink, modifier = Modifier.size(24.dp))
    }
}

/** Small rounded label, e.g. "Trending", "2 credits". */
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
    Surface(color = background, contentColor = content, shape = RoundedCornerShape(6.dp), modifier = modifier.height(height)) {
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

/** A square-footed 44dp icon button, white on a photo or on the background. */
@Composable
fun RoundButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    enabled: Boolean = true,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = FootShape,
        color = WColors.Raised,
        contentColor = WColors.Ink,
        modifier = modifier.size(size).semantics { contentDescription = label },
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, null, modifier = Modifier.size(22.dp)) }
    }
}

/** The balance; opens the plans. */
@Composable
fun CreditsChip(credits: Int, modifier: Modifier = Modifier, onClick: () -> Unit = {}) {
    Surface(
        onClick = onClick,
        color = WColors.Surface,
        contentColor = WColors.Ink,
        shape = FootShape,
        modifier = modifier.height(44.dp).semantics { contentDescription = "${creditsLabel(credits)}, get more" },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 14.dp),
        ) {
            Icon(WIcons.Bolt, null, tint = WColors.Orange, modifier = Modifier.size(16.dp))
            Text("$credits", fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** The app icon, drawn small next to the name. */
@Composable
fun AppMark(size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * 0.27f)).background(colorResource(R.color.icon_background)),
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
fun BeforeAfter(before: Painter, after: Painter, split: Float, modifier: Modifier = Modifier, description: String? = null) {
    Box(modifier.clipToBounds()) {
        Image(before, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = SplitAlignment)
        Image(
            after,
            description,
            Modifier.fillMaxSize().drawWithContent {
                clipRect(left = size.width * split) { this@drawWithContent.drawContent() }
            },
            contentScale = ContentScale.Crop,
            alignment = SplitAlignment,
        )
        Canvas(Modifier.fillMaxSize()) {
            val x = size.width * split
            drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), strokeWidth = 3.dp.toPx())
        }
    }
}

/** Keeps faces in view when the box is wider than the picture. */
private val SplitAlignment = BiasAlignment(0f, -0.4f)

/** The drawings have the traveller at the foot and open sky at the top, so a crop takes more of the sky. */
private val ArtAlignment = BiasAlignment(0f, 0.7f)

/**
 * The style's cover picture, cropped to fill [modifier]. Draws nothing until it has loaded, so put it over the card's colour, which then stays as the placeholder. A template that has no cover in
 * Studio yet shows the drawing that ships with the app.
 */
@Composable
fun StyleCover(t: StyleTemplate, modifier: Modifier = Modifier) {
    val url = t.coverUrl
    if (url == null) {
        t.art?.let { Image(painterResource(it), contentDescription = null, contentScale = ContentScale.Crop, alignment = ArtAlignment, modifier = modifier) }
        return
    }
    var image by remember(url) { mutableStateOf(Covers.cached(url)) }
    LaunchedEffect(url) { if (image == null) image = Covers.load(url) }
    image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier) }
}

/** A style's before photo (null if it has none) and cover. */
private class Pictures(val before: ImageBitmap?, val after: ImageBitmap?)

/**
 * What the style does to a photo: its before photo and cover as a split, or the cover alone for a style
 * without a before photo. Both halves appear together; until then only the style's colour shows.
 */
@Composable
fun StylePreview(t: StyleTemplate, modifier: Modifier = Modifier) {
    if (t.coverUrl == null) return StyleCover(t, modifier)
    val beforeUrl = t.beforeUrl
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
            t.samePose -> BeforeAfter(
                remember(before) { BitmapPainter(before) },
                remember(after) { BitmapPainter(after) },
                split = 0.5f,
                modifier = Modifier.fillMaxSize(),
                description = "A photo, half of it in ${t.name}",
            )
            else -> SideBySide(before, after, "A photo, and the same photo in ${t.name}")
        }
    }
}

/** The two pictures next to each other, each whole: for a style that changes the pose or the scene. */
@Composable
private fun SideBySide(before: ImageBitmap, after: ImageBitmap, description: String) {
    Row(Modifier.fillMaxSize()) {
        Image(before, null, Modifier.weight(1f).fillMaxHeight(), contentScale = ContentScale.Crop, alignment = SplitAlignment)
        Box(Modifier.width(3.dp).fillMaxHeight().background(Color.White))
        Image(after, description, Modifier.weight(1f).fillMaxHeight(), contentScale = ContentScale.Crop, alignment = SplitAlignment)
    }
}
