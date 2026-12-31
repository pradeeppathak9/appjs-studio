package com.appjs.restyle.ui.screens

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.appjs.restyle.AppViewModel
import com.appjs.restyle.data.Creation
import com.appjs.restyle.data.StyleTemplate
import com.appjs.restyle.data.Templates
import com.appjs.restyle.data.Unlimited
import com.appjs.restyle.data.creditsLabel
import com.appjs.restyle.ui.components.CreditsChip
import com.appjs.restyle.ui.components.HillsArt
import com.appjs.restyle.ui.components.Pill
import com.appjs.restyle.ui.components.RoundButton
import com.appjs.restyle.ui.components.PhotoShade
import com.appjs.restyle.ui.components.SecondaryButton
import com.appjs.restyle.ui.components.StyleCover
import com.appjs.restyle.ui.theme.Display
import com.appjs.restyle.ui.theme.RColors
import com.appjs.restyle.ui.theme.RIcons
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Whether the user's unlimited plan covers a style, so its price in coins isn't shown. */
val LocalCovered = staticCompositionLocalOf<(StyleTemplate) -> Boolean> { { false } }

enum class HomeTab(val label: String) {
    Templates("Styles"),
    Travel("Travel"),
    Creations("Creations"),
}

@Composable
fun HomeScreen(
    vm: AppViewModel,
    tab: HomeTab,
    onTabChange: (HomeTab) -> Unit,
    onPickTemplate: (StyleTemplate) -> Unit,
    onOpenCreation: (Creation) -> Unit,
    onGetCredits: () -> Unit,
    onOpenProfile: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(RColors.Background)) {
        Box(Modifier.fillMaxSize().statusBarsPadding()) {
            when (tab) {
                HomeTab.Templates -> TemplatesTab(vm, onPickTemplate, onGetCredits, onOpenProfile)
                HomeTab.Travel -> TravelTab(
                    vm = vm,
                    onPick = onPickTemplate,
                    onGetCredits = onGetCredits,
                    onOpenProfile = onOpenProfile,
                    onBrowseStyles = { onTabChange(HomeTab.Templates) },
                )
                HomeTab.Creations -> CreationsTab(vm, onOpenCreation, onOpenProfile, onBrowse = { onTabChange(HomeTab.Templates) })
            }
        }
        // the lists fade out under the floating tabs
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(BottomBarSpace)
                .background(Brush.verticalGradient(listOf(Color.Transparent, RColors.Background))),
        )
        HomeTabs(tab, onTabChange, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp))
    }
}

/** Kept free under each tab's content for the floating tabs. */
private val BottomBarSpace = 128.dp

@Composable
private fun HomeTabs(tab: HomeTab, onTabChange: (HomeTab) -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(50),
        color = RColors.Raised,
        border = BorderStroke(1.dp, RColors.Border),
        shadowElevation = 12.dp,
        modifier = modifier,
    ) {
        Row(
            Modifier.padding(6.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HomeTab.entries.forEach { t ->
                val on = tab == t
                val icon = when (t) {
                    HomeTab.Templates -> RIcons.Grid
                    HomeTab.Travel -> RIcons.Globe
                    HomeTab.Creations -> RIcons.Image
                }
                Row(
                    Modifier
                        .height(48.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (on) RColors.Brand else Color.Transparent)
                        .selectable(selected = on, role = Role.Tab, onClick = { onTabChange(t) })
                        .semantics { contentDescription = t.label }
                        .padding(horizontal = if (on) 18.dp else 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(icon, null, tint = if (on) RColors.OnBrand else RColors.Muted, modifier = Modifier.size(22.dp))
                    if (on) Text(t.label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = RColors.OnBrand)
                }
            }
        }
    }
}

/** Top-right profile avatar button shown across Home tabs. */
@Composable
private fun ProfileButton(vm: AppViewModel, onClick: () -> Unit) {
    val initials = vm.user?.initials
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = RColors.Surface,
        contentColor = RColors.Ink,
        border = BorderStroke(1.dp, RColors.Border),
        modifier = Modifier.size(44.dp).semantics { contentDescription = "Profile" },
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (initials.isNullOrBlank()) {
                Icon(RIcons.Person, null, modifier = Modifier.size(18.dp))
            } else {
                Text(initials, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// ---------------------------------------------------------------- 03 Styles

@Composable
private fun TemplatesTab(
    vm: AppViewModel,
    onPick: (StyleTemplate) -> Unit,
    onGetCredits: () -> Unit,
    onOpenProfile: () -> Unit,
) {
    var chip by rememberSaveable { mutableStateOf("All") }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    val shuffleSeed = rememberSaveable { kotlin.random.Random.nextInt() }
    val source = if (query.isBlank()) Templates.styles else Templates.all
    val list = source.filter {
        (chip == "All" || it.category == chip) &&
            (query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) || it.meta.contains(query.trim(), ignoreCase = true))
    }
    val trending = Templates.trending
    val showTrending = chip == "All" && query.isBlank()
    // Interleave carousel styles randomly through the main grid so they're also discoverable while scrolling
    val tiles = remember(list, trending, showTrending, shuffleSeed) {
        if (!showTrending || trending.isEmpty()) {
            list
        } else {
            val trendingIds = trending.mapTo(HashSet()) { it.id }
            val (carouselInList, rest) = list.partition { it.id in trendingIds }
            interleaveCarousel(rest, carouselInList, shuffleSeed)
        }
    }

    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Adaptive(150.dp),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = BottomBarSpace),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalItemSpacing = 12.dp,
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = StaggeredGridItemSpan.FullLine) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Pick a style", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                RoundButton(
                    if (searching) RIcons.Close else RIcons.Search,
                    if (searching) "Close search" else "Search styles",
                    onClick = {
                        searching = !searching
                        query = ""
                    },
                )
                CreditsChip(vm.credits, vm.unlimited != null, onClick = onGetCredits)
                ProfileButton(vm, onOpenProfile)
            }
        }

        if (searching) item(span = StaggeredGridItemSpan.FullLine) { SearchField(query) { query = it } }

        if (trending.isNotEmpty() && showTrending) {
            item(span = StaggeredGridItemSpan.FullLine) { TrendingCards(trending, onPick) }
        }

        if (Templates.categories.size > 1) item(span = StaggeredGridItemSpan.FullLine) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 20.dp),
                modifier = Modifier.padding(vertical = 4.dp).fillMaxWidth().layoutBleed(20.dp),
            ) {
                items(Templates.categories) { label ->
                    val on = chip == label
                    Surface(
                        selected = on,
                        onClick = { chip = label },
                        shape = RoundedCornerShape(50),
                        color = if (on) RColors.Ink else Color.Transparent,
                        contentColor = if (on) RColors.OnBrand else RColors.Ink,
                        border = BorderStroke(1.dp, if (on) RColors.Ink else RColors.Border),
                        modifier = Modifier.height(44.dp),
                    ) {
                        Box(Modifier.padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                            Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        if (Templates.all.isEmpty()) {
            item(span = StaggeredGridItemSpan.FullLine) {
                Column(Modifier.padding(vertical = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        when {
                            vm.catalogLoading -> "Loading styles…"
                            vm.catalogError != null -> vm.catalogError!!
                            else -> "No styles yet. Check back soon."
                        },
                        fontSize = 14.sp,
                        color = RColors.Muted,
                    )
                    if (!vm.catalogLoading) SecondaryButton("Try again", { vm.refresh() }, height = 44.dp)
                }
            }
        } else if (list.isEmpty()) {
            item(span = StaggeredGridItemSpan.FullLine) {
                Text(
                    "No styles match \"${query.trim()}\".",
                    fontSize = 14.sp,
                    color = RColors.Muted,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        }

        // tall and short tiles alternate, so neighbours never line up
        itemsIndexed(tiles, key = { _, t -> t.id }) { i, t ->
            TemplateTile(t, aspect = if (i % 4 == 0 || i % 4 == 3) 0.72f else 0.92f, onClick = { onPick(t) })
        }
    }
}

/**
 * Distributes [carousel] templates at random positions throughout [base] using [seed],
 * keeping the first few tiles non-carousel so they don't immediately repeat the hero strip.
 */
private fun interleaveCarousel(
    base: List<StyleTemplate>,
    carousel: List<StyleTemplate>,
    seed: Int,
): List<StyleTemplate> {
    if (carousel.isEmpty()) return base
    val rng = kotlin.random.Random(seed)
    val shuffled = carousel.shuffled(rng)
    if (base.isEmpty()) return shuffled
    val lead = minOf(2, base.size)
    val result = ArrayList<StyleTemplate>(base.size + shuffled.size)
    result.addAll(base.subList(0, lead))
    val tailCount = base.size - lead
    val buckets = Array(tailCount + 1) { mutableListOf<StyleTemplate>() }
    for ((idx, item) in shuffled.withIndex()) {
        val segStart = (idx * (tailCount + 1)) / shuffled.size
        val segEnd = maxOf(segStart + 1, ((idx + 1) * (tailCount + 1)) / shuffled.size)
        val slot = rng.nextInt(segStart, minOf(segEnd, tailCount + 1))
        buckets[slot].add(item)
    }
    for (i in 0..tailCount) {
        result.addAll(buckets[i])
        if (i < tailCount) result.add(base[lead + i])
    }
    return result
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    Row(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(RColors.Surface, RoundedCornerShape(50))
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(RIcons.Search, null, tint = RColors.Muted, modifier = Modifier.size(20.dp))
        BasicTextField(
            value = query,
            onValueChange = onChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = RColors.Ink),
            cursorBrush = SolidColor(RColors.Brand),
            modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "Search styles" },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text("Search styles", fontSize = 15.sp, color = RColors.Muted)
                    inner()
                }
            },
        )
    }
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
}

/** Lets a row scroll edge-to-edge inside padded content. */
private fun Modifier.layoutBleed(bleed: androidx.compose.ui.unit.Dp) = layout { measurable, constraints ->
    val extra = bleed.roundToPx() * 2
    val placeable = measurable.measure(
        constraints.copy(minWidth = constraints.maxWidth + extra, maxWidth = constraints.maxWidth + extra),
    )
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
}

/** What one image in a style costs, on its picture; the same bolt as the balance. Nothing when the plan covers it. */
@Composable
private fun CreditCost(t: StyleTemplate, modifier: Modifier = Modifier) {
    if (LocalCovered.current(t)) return
    val credits = t.credits
    Row(
        modifier
            .height(28.dp)
            .background(RColors.Scrim, RoundedCornerShape(50))
            .padding(horizontal = 10.dp)
            .semantics(mergeDescendants = true) { contentDescription = creditsLabel(credits) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(RIcons.Coin, null, tint = RColors.Brand, modifier = Modifier.size(14.dp))
        Text("$credits", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}

/** The trending styles, one card at a time: they move on by themselves, round and round, and can be swiped. */
@Composable
private fun TrendingCards(styles: List<StyleTemplate>, onPick: (StyleTemplate) -> Unit) {
    if (styles.size == 1) {
        TrendingCard(styles[0], onClick = { onPick(styles[0]) })
        return
    }
    key(styles.size) {
        // Far more pages than styles, starting in the middle, so there is always a next card either way
        val pager = rememberPagerState(initialPage = styles.size * TRENDING_ROUNDS / 2) { styles.size * TRENDING_ROUNDS }
        val dragged by pager.interactionSource.collectIsDraggedAsState()
        LaunchedEffect(pager.settledPage, dragged) {
            if (!dragged) {
                delay(TRENDING_MS)
                pager.animateScrollToPage(pager.settledPage + 1, animationSpec = tween(600))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            HorizontalPager(pager, pageSpacing = 12.dp, beyondViewportPageCount = 1) { page ->
                val t = styles[page % styles.size]
                TrendingCard(t, onClick = { onPick(t) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                styles.indices.forEach { i ->
                    val on = i == pager.currentPage % styles.size
                    val width by animateDpAsState(if (on) 20.dp else 6.dp, label = "dot")
                    Box(Modifier.size(width, 6.dp).background(if (on) RColors.Brand else RColors.BorderStrong, CircleShape))
                }
            }
        }
    }
}

private const val TRENDING_ROUNDS = 1000
private const val TRENDING_MS = 4000L

@Composable
private fun TrendingCard(t: StyleTemplate, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(28.dp),
        color = t.color,
        contentColor = Color.White,
        modifier = Modifier.fillMaxWidth().height(330.dp),
    ) {
        Box {
            if (t.coverUrl == null) HillsArt(Modifier.fillMaxSize(), sunRadiusFraction = 0.075f)
            StyleCover(t, Modifier.fillMaxSize(), moving = true, alignment = BiasAlignment(0f, -0.3f))
            CreditCost(t, Modifier.align(Alignment.TopEnd).padding(16.dp))
            Row(
                Modifier.align(Alignment.BottomStart).fillMaxWidth().background(PhotoShade).padding(start = 18.dp, end = 18.dp, top = 72.dp, bottom = 18.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Trending", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = RColors.Brand)
                    Text(t.name, style = MaterialTheme.typography.titleLarge)
                }
                // The whole card is the button
                Box(
                    Modifier.height(44.dp).background(RColors.Brand, RoundedCornerShape(50)).padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("Try it", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = RColors.OnBrand) }
            }
        }
    }
}

@Composable
private fun TemplateTile(t: StyleTemplate, aspect: Float, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        color = t.color,
        contentColor = Color.White,
        modifier = Modifier.fillMaxWidth().aspectRatio(aspect),
    ) {
        Box {
            Icon(RIcons.ImageThin, null, tint = Color.White.copy(alpha = 0.4f), modifier = Modifier.align(Alignment.Center).size(48.dp))
            StyleCover(t, Modifier.fillMaxSize(), moving = true, alignment = BiasAlignment(0f, -0.3f))
            if (t.isNew) {
                Pill("New", RColors.Red, RColors.OnBrand, Modifier.align(Alignment.TopStart).padding(12.dp), height = 24.dp)
            }
            CreditCost(t, Modifier.align(Alignment.TopEnd).padding(12.dp))
            Text(
                t.name,
                fontSize = 15.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().background(PhotoShade).padding(start = 14.dp, end = 14.dp, top = 40.dp, bottom = 12.dp),
            )
        }
    }
}

// ---------------------------------------------------------------- Travel (AI Passport)

@Composable
private fun TravelTab(
    vm: AppViewModel,
    onPick: (StyleTemplate) -> Unit,
    onGetCredits: () -> Unit,
    onOpenProfile: () -> Unit,
    onBrowseStyles: () -> Unit,
) {
    val hero = Templates.travelHero
    val destinations = Templates.travelDestinations
    val stamps = vm.creations.map { it.templateId }.distinct().count { id ->
        Templates.byId(id)?.let { it.travel || it.travelAnywhere } == true
    }

    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Adaptive(150.dp),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = BottomBarSpace),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalItemSpacing = 12.dp,
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = StaggeredGridItemSpan.FullLine) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Travel", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        if (stamps > 0) "Your AI Passport · $stamps ${if (stamps == 1) "stamp" else "stamps"}" else "Your AI Passport",
                        fontSize = 13.sp,
                        color = RColors.Muted,
                    )
                }
                CreditsChip(vm.credits, vm.unlimited != null, onClick = onGetCredits)
                ProfileButton(vm, onOpenProfile)
            }
        }

        if (hero != null) {
            item(span = StaggeredGridItemSpan.FullLine) {
                TravelAnywhereCard(hero, onClick = { onPick(hero) })
            }
        }

        if (destinations.isNotEmpty()) {
            item(span = StaggeredGridItemSpan.FullLine) {
                Text(
                    "Popular destinations",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            itemsIndexed(destinations, key = { _, t -> t.id }) { i, t ->
                TemplateTile(t, aspect = if (i % 4 == 0 || i % 4 == 3) 0.72f else 0.92f, onClick = { onPick(t) })
            }
        } else if (hero == null) {
            item(span = StaggeredGridItemSpan.FullLine) {
                Column(Modifier.padding(vertical = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        if (vm.catalogLoading) "Loading destinations…" else "Travel destinations are coming soon.",
                        fontSize = 14.sp,
                        color = RColors.Muted,
                    )
                    if (!vm.catalogLoading) SecondaryButton("Browse styles", onBrowseStyles, height = 44.dp)
                }
            }
        }
    }
}

@Composable
private fun TravelAnywhereCard(t: StyleTemplate, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(28.dp),
        color = t.color,
        contentColor = Color.White,
        modifier = Modifier.fillMaxWidth().height(330.dp),
    ) {
        Box {
            if (t.coverUrl == null) HillsArt(Modifier.fillMaxSize(), sunRadiusFraction = 0.075f)
            StyleCover(t, Modifier.fillMaxSize(), moving = true, alignment = BiasAlignment(0f, -0.5f))
            Pill(
                "Anywhere",
                RColors.Brand,
                RColors.OnBrand,
                icon = RIcons.MapPin,
                height = 28.dp,
                modifier = Modifier.align(Alignment.TopStart).padding(16.dp),
            )
            CreditCost(t, Modifier.align(Alignment.TopEnd).padding(16.dp))
            Row(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(PhotoShade)
                    .padding(start = 18.dp, end = 18.dp, top = 56.dp, bottom = 18.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(t.name, style = MaterialTheme.typography.titleLarge)
                    Text(
                        t.subtitle.ifBlank { "Type any city, landmark, or dream spot" },
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = Color.White.copy(alpha = 0.85f),
                        maxLines = 2,
                    )
                }
                Box(
                    Modifier.height(44.dp).background(RColors.Brand, RoundedCornerShape(50)).padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("Go now", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = RColors.OnBrand) }
            }
        }
    }
}

// ---------------------------------------------------------------- My creations

@Composable
private fun CreationsTab(
    vm: AppViewModel,
    onOpen: (Creation) -> Unit,
    onOpenProfile: () -> Unit,
    onBrowse: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Creations", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            ProfileButton(vm, onOpenProfile)
        }
        if (vm.creations.isEmpty()) {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(64.dp).background(RColors.Raised, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(RIcons.Image, null, tint = RColors.Brand, modifier = Modifier.size(26.dp))
                }
                Text("Nothing here yet", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 16.dp))
                Text(
                    "Images you make will show up here.",
                    fontSize = 14.sp,
                    color = RColors.Muted,
                    modifier = Modifier.padding(top = 4.dp, bottom = 20.dp),
                )
                SecondaryButton("Browse styles", onBrowse, height = 48.dp)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(150.dp),
                contentPadding = PaddingValues(top = 16.dp, bottom = BottomBarSpace),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(vm.creations, key = { it.id }) { c -> CreationTile(c, onClick = { onOpen(c) }) }
            }
        }
    }
}

private val thumbCache = mutableStateMapOf<String, ImageBitmap>()

@Composable
private fun CreationTile(c: Creation, onClick: () -> Unit) {
    val t = Templates.byId(c.templateId)
    var thumb by remember(c.id) { mutableStateOf(thumbCache[c.id]) }
    LaunchedEffect(c.id) {
        if (thumb == null) {
            thumb = withContext(Dispatchers.IO) {
                val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
                android.graphics.BitmapFactory.decodeFile(c.resultPath, opts)?.asImageBitmap()
            }?.also { thumbCache[c.id] = it }
        }
    }
    Column(
        Modifier.clip(RoundedCornerShape(22.dp)).clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(4f / 5f).clip(RoundedCornerShape(22.dp)).background(t?.color ?: RColors.Raised),
        ) {
            thumb?.let { Image(it, contentDescription = t?.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(bottom = 4.dp)) {
            Text(t?.name ?: "Creation", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                (if (c.videoPath != null) "Video" else c.ratio.label) + " · " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(c.createdAt)),
                fontSize = 12.sp,
                color = RColors.Muted,
            )
        }
    }
}

// ---------------------------------------------------------------- Profile

@Composable
fun ProfileScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onTopUp: () -> Unit,
    onSubscribe: () -> Unit,
    onCreations: () -> Unit,
    onLogout: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var confirmingCancel by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxSize()
            .background(RColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RoundButton(RIcons.ArrowBack, "Back", onBack)
            Text("Profile", style = MaterialTheme.typography.headlineSmall)
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
        ) {
        val user = vm.user
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(56.dp).background(RColors.Raised, CircleShape), contentAlignment = Alignment.Center) {
                Avatar(user?.initials)
            }
            Column(Modifier.weight(1f)) {
                when {
                    user?.email != null -> {
                        Text(user.name ?: "Google account", style = MaterialTheme.typography.titleLarge)
                        Text(user.email, fontSize = 14.sp, color = RColors.Muted)
                    }
                    user?.phone != null -> {
                        Text("${vm.countryCode} ${vm.displayPhone(user.phone)}", style = MaterialTheme.typography.titleLarge)
                        Text("Signed in with your mobile number", fontSize = 14.sp, color = RColors.Muted)
                    }
                }
            }
        }

        BalanceCard(vm, Modifier.padding(top = 20.dp, bottom = 12.dp))

        ProfileRow(RIcons.Image, "My creations", value = "${vm.creations.size}", onClick = onCreations)
        // Top-ups are offered only to active subscribers who have run out of coins
        if (vm.canUpgradeFromTrial) ProfileRow(RIcons.Sparkles, "Start full plan today", onClick = onSubscribe)
        if (vm.canUpgradeToUnlimited) ProfileRow(RIcons.Sparkles, "Go unlimited", onClick = onSubscribe)
        if (vm.canTopUp) ProfileRow(RIcons.Coin, "Top up coins", onClick = onTopUp)
        if (!vm.hasRenewingPlan) {
            ProfileRow(
                RIcons.Refresh,
                when {
                    vm.planName == null -> "Subscribe for coins"
                    vm.cancelAtPeriodEnd -> "Subscribe again"
                    else -> "Get more coins"
                },
                onClick = onSubscribe,
            )
        }
        val playUrl = vm.manageOnPlayUrl()
        if (playUrl != null) {
            // Play subscriptions are cancelled (and their payment method changed) on Play's page
            ProfileRow(RIcons.Refresh, "Manage on Google Play", onClick = {
                runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(playUrl))) }
            })
        } else if (vm.hasRenewingPlan) {
            ProfileRow(
                RIcons.Refresh,
                if (vm.cancelling) "Cancelling…" else "Cancel subscription",
                enabled = !vm.cancelling,
                onClick = { confirmingCancel = true },
            )
        }
        vm.cancelError?.let { Text(it, fontSize = 13.sp, color = RColors.Error, modifier = Modifier.padding(vertical = 8.dp)) }
        ProfileRow(RIcons.Logout, "Log out", last = true, onClick = { vm.logout(context); onLogout() })

        TextButton(
            onClick = { confirmingDelete = true },
            enabled = !vm.deleting,
            contentPadding = PaddingValues(horizontal = 4.dp),
            modifier = Modifier.padding(top = 8.dp).height(48.dp),
        ) {
            Text(
                if (vm.deleting) "Deleting…" else "Delete account",
                color = RColors.Error,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
            )
        }
        vm.deleteError?.let { Text(it, fontSize = 13.sp, color = RColors.Error) }
        }
    }

    if (confirmingCancel) {
        AlertDialog(
            onDismissRequest = { confirmingCancel = false },
            title = { Text("Cancel your subscription?") },
            text = { Text("It won't renew. Your plan and coins stay until ${longDate(vm.periodEnd)}.") },
            confirmButton = {
                TextButton(onClick = { confirmingCancel = false; vm.cancelSubscription() }) {
                    Text("Cancel subscription", color = RColors.Error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingCancel = false }) { Text("Keep it", color = RColors.Brand) }
            },
            containerColor = RColors.Raised,
        )
    }
    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete your account?") },
            text = {
                Text(
                    "Your coins and creations are removed, and this can't be undone." +
                        if (vm.hasRenewingPlan) " Your subscription is cancelled too." else "",
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmingDelete = false; vm.deleteAccount(context, onLogout) }) {
                    Text("Delete account", color = RColors.Error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) { Text("Keep it", color = RColors.Brand) }
            },
            containerColor = RColors.Raised,
        )
    }
}

/** The plan and the coins left, on the accent colour. */
@Composable
private fun BalanceCard(vm: AppViewModel, modifier: Modifier = Modifier) {
    val cancelledAndEmpty = vm.cancelAtPeriodEnd && vm.credits < vm.minStyleCredits
    val unlimited = vm.unlimited
    val header = when {
        unlimited != null -> "${vm.planName} plan"
        vm.planName == null || vm.cancelAtPeriodEnd -> "No active plan"
        vm.onTrial -> "${vm.planName} plan · trial"
        else -> "${vm.planName} plan"
    }
    Surface(color = RColors.Brand, contentColor = RColors.OnBrand, shape = RoundedCornerShape(28.dp), modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row {
                Text(
                    header,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (!vm.onTrial && (unlimited != null || !vm.cancelAtPeriodEnd)) {
                    vm.plan?.let { Text("${it.price}/${it.period}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (unlimited != null) "Unlimited" else "${vm.credits}",
                    fontFamily = Display,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (unlimited != null) 44.sp else 68.sp,
                    lineHeight = if (unlimited != null) 52.sp else 68.sp,
                    letterSpacing = (-1.5).sp,
                    modifier = Modifier.alignByBaseline(),
                )
                if (unlimited == null) Text(
                    if (vm.credits == 1) "coin left" else "coins left",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.alignByBaseline(),
                )
            }
            val total = vm.plan?.let { if (vm.onTrial) it.trialCredits else it.creditsPerMonth } ?: 0
            if (unlimited == null && total > 0 && !cancelledAndEmpty) {
                Box(Modifier.fillMaxWidth().height(8.dp).background(RColors.OnBrand.copy(alpha = 0.2f), RoundedCornerShape(50))) {
                    Box(
                        Modifier
                            .fillMaxWidth((vm.credits.toFloat() / total).coerceIn(0f, 1f))
                            .height(8.dp)
                            .background(RColors.OnBrand, RoundedCornerShape(50)),
                    )
                }
            }
            val footer = if (unlimited != null) {
                listOfNotNull(
                    unlimited.limits?.let { "$it." },
                    unlimitedLeft(unlimited),
                    if (vm.credits > 0) "You also have ${creditsLabel(vm.credits)}." else null,
                    when {
                        vm.cancelAtPeriodEnd -> "Ends on ${longDate(vm.periodEnd)} and won't renew."
                        vm.hasRenewingPlan -> "Renews automatically."
                        else -> null
                    },
                ).joinToString(" ").ifEmpty { null }
            } else if (cancelledAndEmpty) {
                "Subscribe to get fresh coins."
            } else {
                val renewal = when {
                    vm.subscriptionProvider != "razorpay" && vm.subscriptionProvider != "google_play" -> null
                    vm.cancelAtPeriodEnd -> "Ends on ${longDate(vm.periodEnd)} and won't renew."
                    else -> "Renews automatically."
                }
                listOfNotNull(imagesLeft(vm.credits), renewal).joinToString(" ").ifEmpty { null }
            }
            footer?.let {
                Text(it, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/** How many images [credits] buy when every style costs the same; null when prices differ. */
private fun imagesLeft(credits: Int): String? {
    val price = Templates.all.map { it.credits }.distinct().singleOrNull()?.takeIf { it > 0 } ?: return null
    return when (val n = credits / price) {
        0 -> "An image takes ${creditsLabel(price)}."
        1 -> "Enough for 1 more image."
        else -> "Enough for $n more images."
    }
}

@Composable
private fun ProfileRow(
    icon: ImageVector,
    text: String,
    value: String? = null,
    enabled: Boolean = true,
    last: Boolean = false,
    onClick: () -> Unit,
) {
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 58.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(icon, null, modifier = Modifier.size(20.dp))
            Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            value?.let { Text(it, fontSize = 15.sp, color = RColors.Muted) }
            Icon(RIcons.ChevronRight, null, tint = RColors.Muted, modifier = Modifier.size(18.dp))
        }
        if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(RColors.Border))
    }
}

/** "4 left right now.", or when the next is possible; null when the plan has no limit. */
internal fun unlimitedLeft(u: Unlimited): String? = when {
    u.left == null -> null
    u.left > 0 -> "${u.left} left right now."
    else -> clockTime(u.resetsAt)?.let { "You've reached the limit, more from $it." }
}

/** An ISO time still ahead, as "3:40 PM" or, on another day, "2 Jan, 3:40 PM", in the phone's time zone; null once past. */
internal fun clockTime(iso: String?): String? = runCatching {
    val at = java.time.OffsetDateTime.parse(iso).atZoneSameInstant(java.time.ZoneId.systemDefault())
    val now = java.time.ZonedDateTime.now()
    if (!at.isAfter(now)) return null
    val pattern = if (at.toLocalDate() == now.toLocalDate()) "h:mm a" else "d MMM, h:mm a"
    at.format(java.time.format.DateTimeFormatter.ofPattern(pattern, java.util.Locale.ENGLISH))
}.getOrNull()

/** "2026-12-28T…" -> "28 Dec 2026", in India time like the web app. */
internal fun longDate(iso: String?): String = runCatching {
    java.time.OffsetDateTime.parse(iso)
        .atZoneSameInstant(java.time.ZoneId.of("Asia/Kolkata"))
        .format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.forLanguageTag("en-IN")))
}.getOrDefault("the end of the paid period")

/** Initials, or a person icon when there's no name. */
@Composable
private fun Avatar(initials: String?) {
    if (initials.isNullOrBlank()) {
        Icon(RIcons.Person, null, modifier = Modifier.size(26.dp))
    } else {
        Text(initials, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}
