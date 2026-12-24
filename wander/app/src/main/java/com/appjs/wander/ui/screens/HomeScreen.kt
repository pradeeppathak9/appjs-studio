package com.appjs.wander.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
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
import com.appjs.wander.AppViewModel
import com.appjs.wander.data.Creation
import com.appjs.wander.data.StyleTemplate
import com.appjs.wander.data.Templates
import com.appjs.wander.data.creditsLabel
import com.appjs.wander.ui.components.CreditsChip
import com.appjs.wander.ui.components.Pill
import com.appjs.wander.ui.components.RoundButton
import com.appjs.wander.ui.components.SecondaryButton
import com.appjs.wander.ui.components.StyleCover
import com.appjs.wander.ui.theme.Display
import com.appjs.wander.ui.theme.FootShape
import com.appjs.wander.ui.theme.StoneShape
import com.appjs.wander.ui.theme.WColors
import com.appjs.wander.ui.theme.WIcons
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class HomeTab(val label: String) { Templates("Places"), Creations("My album"), Profile("Profile") }

@Composable
fun HomeScreen(
    vm: AppViewModel,
    tab: HomeTab,
    onTabChange: (HomeTab) -> Unit,
    onPickTemplate: (StyleTemplate) -> Unit,
    onOpenCreation: (Creation) -> Unit,
    onGetCredits: () -> Unit,
    onLogout: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(WColors.Background)) {
        Box(Modifier.fillMaxSize().statusBarsPadding()) {
            when (tab) {
                HomeTab.Templates -> TemplatesTab(vm, onPickTemplate, onGetCredits)
                HomeTab.Creations -> CreationsTab(vm, onOpenCreation, onBrowse = { onTabChange(HomeTab.Templates) })
                HomeTab.Profile -> ProfileTab(vm, onGetCredits, onCreations = { onTabChange(HomeTab.Creations) }, onLogout)
            }
        }
        HomeTabs(tab, onTabChange, Modifier.align(Alignment.BottomCenter))
    }
}

/** Kept free under each tab's content for the tab bar. */
private val BottomBarSpace = 120.dp

@Composable
private fun HomeTabs(tab: HomeTab, onTabChange: (HomeTab) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .background(WColors.Surface)
            .drawBehind { drawLine(WColors.Border, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .selectableGroup(),
    ) {
        HomeTab.entries.forEach { t ->
            val on = tab == t
            val icon = when (t) {
                HomeTab.Templates -> WIcons.Pin
                HomeTab.Creations -> WIcons.Image
                HomeTab.Profile -> WIcons.Person
            }
            val color = if (on) WColors.Brand else WColors.Muted
            Column(
                Modifier
                    .weight(1f)
                    .height(56.dp)
                    .clip(FootShape)
                    .selectable(selected = on, role = Role.Tab, onClick = { onTabChange(t) }),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            ) {
                Icon(icon, null, tint = color, modifier = Modifier.size(24.dp))
                Text(t.label, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold, color = color)
            }
        }
    }
}

// ---------------------------------------------------------------- 03 Styles

@Composable
private fun TemplatesTab(vm: AppViewModel, onPick: (StyleTemplate) -> Unit, onGetCredits: () -> Unit) {
    var chip by rememberSaveable { mutableStateOf("All") }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    val list = Templates.all.filter {
        (chip == "All" || it.category == chip) &&
            (query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) || it.meta.contains(query.trim(), ignoreCase = true))
    }
    val trending = Templates.trending
    val showTrending = chip == "All" && query.isBlank()
    // The big card already shows the trending style
    val tiles = if (showTrending) list.filter { it.id != trending.id } else list

    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Adaptive(150.dp),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = BottomBarSpace),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalItemSpacing = 12.dp,
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = StaggeredGridItemSpan.FullLine) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Where to next?", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                RoundButton(
                    if (searching) WIcons.Close else WIcons.Search,
                    if (searching) "Close search" else "Search places",
                    onClick = {
                        searching = !searching
                        query = ""
                    },
                )
                CreditsChip(vm.credits, onClick = onGetCredits)
            }
        }

        if (searching) item(span = StaggeredGridItemSpan.FullLine) { SearchField(query) { query = it } }

        if (Templates.all.isNotEmpty() && showTrending) {
            item(span = StaggeredGridItemSpan.FullLine) { TrendingCard(trending, onClick = { onPick(trending) }) }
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
                        shape = FootShape,
                        color = if (on) WColors.Selected else WColors.Surface,
                        contentColor = if (on) WColors.OnSelected else WColors.Ink,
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
                            vm.catalogLoading -> "Loading places…"
                            vm.catalogError != null -> vm.catalogError!!
                            else -> "No places yet. Check back soon."
                        },
                        fontSize = 14.sp,
                        color = WColors.Muted,
                    )
                    if (!vm.catalogLoading) SecondaryButton("Try again", { vm.refresh() }, height = 44.dp)
                }
            }
        } else if (list.isEmpty()) {
            item(span = StaggeredGridItemSpan.FullLine) {
                Text(
                    "No places match \"${query.trim()}\".",
                    fontSize = 14.sp,
                    color = WColors.Muted,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        }

        // tall and short tiles alternate, so neighbours never line up
        itemsIndexed(tiles, key = { _, t -> t.id }) { i, t ->
            TemplateTile(t, aspect = if (i % 4 == 0 || i % 4 == 3) 0.76f else 0.88f, onClick = { onPick(t) })
        }
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    Row(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(WColors.Surface, FootShape)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(WIcons.Search, null, tint = WColors.Muted, modifier = Modifier.size(20.dp))
        BasicTextField(
            value = query,
            onValueChange = onChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = WColors.Ink),
            cursorBrush = SolidColor(WColors.Brand),
            modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "Search places" },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text("Search places", fontSize = 15.sp, color = WColors.Muted)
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

/** What one image costs; the same bolt as the balance. */
@Composable
private fun CreditCost(credits: Int, modifier: Modifier = Modifier) {
    Row(
        modifier.semantics(mergeDescendants = true) { contentDescription = creditsLabel(credits) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(WIcons.Bolt, null, modifier = Modifier.size(14.dp))
        Text("$credits", fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

/** The stripe between the picture and the plate, coloured by kind as India colours its milestones by road. */
private fun stripe(category: String): Color = when (category) {
    "World" -> WColors.Blue
    "My trip" -> WColors.Orange
    else -> WColors.Brand
}

/** The first template, as one large milestone. */
@Composable
private fun TrendingCard(t: StyleTemplate, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = StoneShape, color = WColors.Brand, contentColor = WColors.OnBrand, modifier = Modifier.fillMaxWidth()) {
        Column {
            StyleCover(t, Modifier.fillMaxWidth().height(300.dp).background(t.color))
            Row(
                Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(t.name, style = MaterialTheme.typography.titleLarge)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(t.meta, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                        CreditCost(t.credits)
                    }
                }
                // The whole card is the button
                Box(
                    Modifier.height(44.dp).background(WColors.Surface, FootShape).padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("Go", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = WColors.Brand) }
            }
        }
    }
}

/** A milestone: the picture under the round top, the name on the plate below. [aspect] is the picture's. */
@Composable
private fun TemplateTile(t: StyleTemplate, aspect: Float, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = StoneShape, color = WColors.Surface, contentColor = WColors.Ink, modifier = Modifier.fillMaxWidth()) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(aspect).background(t.color)) {
                StyleCover(t, Modifier.fillMaxSize())
                if (t.isNew) Pill("New", WColors.Surface, WColors.Ink, Modifier.align(Alignment.BottomStart).padding(10.dp), height = 24.dp)
            }
            Box(Modifier.fillMaxWidth().height(7.dp).background(stripe(t.category)))
            Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 12.dp)) {
                Text(t.name, fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 25.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t.meta, fontSize = 13.sp, lineHeight = 18.sp, color = WColors.Muted, modifier = Modifier.weight(1f))
                    CreditCost(t.credits)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- My creations

@Composable
private fun CreationsTab(vm: AppViewModel, onOpen: (Creation) -> Unit, onBrowse: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Text("My album", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
        if (vm.creations.isEmpty()) {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(64.dp).background(WColors.Raised, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(WIcons.Image, null, tint = WColors.Brand, modifier = Modifier.size(26.dp))
                }
                Text("Nothing here yet", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 16.dp))
                Text(
                    "Your trips will show up here.",
                    fontSize = 14.sp,
                    color = WColors.Muted,
                    modifier = Modifier.padding(top = 4.dp, bottom = 20.dp),
                )
                SecondaryButton("Browse places", onBrowse, height = 48.dp)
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
        Modifier.clip(StoneShape).clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(4f / 5f).clip(StoneShape).background(t?.color ?: WColors.Raised),
        ) {
            thumb?.let { Image(it, contentDescription = t?.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(bottom = 4.dp)) {
            Text(t?.name ?: "Creation", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "${c.ratio.label} · " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(c.createdAt)),
                fontSize = 12.sp,
                color = WColors.Muted,
            )
        }
    }
}

// ---------------------------------------------------------------- Profile

@Composable
private fun ProfileTab(vm: AppViewModel, onGetCredits: () -> Unit, onCreations: () -> Unit, onLogout: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var confirmingCancel by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = BottomBarSpace),
    ) {
        val user = vm.user
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(56.dp).background(WColors.BrandTint, CircleShape), contentAlignment = Alignment.Center) {
                Avatar(user?.initials)
            }
            Column(Modifier.weight(1f)) {
                when {
                    user?.email != null -> {
                        Text(user.name ?: "Google account", style = MaterialTheme.typography.titleLarge)
                        Text(user.email, fontSize = 14.sp, color = WColors.Muted)
                    }
                    user?.phone != null -> {
                        Text("${vm.countryCode} ${vm.displayPhone(user.phone)}", style = MaterialTheme.typography.titleLarge)
                        Text("Signed in with your mobile number", fontSize = 14.sp, color = WColors.Muted)
                    }
                }
            }
        }

        BalanceCard(vm, Modifier.padding(top = 20.dp, bottom = 12.dp))

        ProfileRow(WIcons.Image, "My album", value = "${vm.creations.size}", onClick = onCreations)
        ProfileRow(WIcons.Bolt, if (vm.planName == null) "Subscribe for credits" else "Get more credits", onClick = onGetCredits)
        val playUrl = vm.manageOnPlayUrl()
        if (playUrl != null) {
            // Play subscriptions are cancelled (and their payment method changed) on Play's page
            ProfileRow(WIcons.Refresh, "Manage on Google Play", onClick = {
                runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(playUrl))) }
            })
        } else if (vm.hasRenewingPlan) {
            ProfileRow(
                WIcons.Refresh,
                if (vm.cancelling) "Cancelling…" else "Cancel subscription",
                enabled = !vm.cancelling,
                onClick = { confirmingCancel = true },
            )
        }
        vm.cancelError?.let { Text(it, fontSize = 13.sp, color = WColors.Error, modifier = Modifier.padding(vertical = 8.dp)) }
        ProfileRow(WIcons.Logout, "Log out", last = true, onClick = { vm.logout(context); onLogout() })

        TextButton(
            onClick = { confirmingDelete = true },
            enabled = !vm.deleting,
            contentPadding = PaddingValues(horizontal = 4.dp),
            modifier = Modifier.padding(top = 8.dp).height(48.dp),
        ) {
            Text(
                if (vm.deleting) "Deleting…" else "Delete account",
                color = WColors.Error,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
            )
        }
        vm.deleteError?.let { Text(it, fontSize = 13.sp, color = WColors.Error) }
    }

    if (confirmingCancel) {
        AlertDialog(
            onDismissRequest = { confirmingCancel = false },
            title = { Text("Cancel your subscription?") },
            text = { Text("It won't renew. Your plan and credits stay until ${longDate(vm.periodEnd)}.") },
            confirmButton = {
                TextButton(onClick = { confirmingCancel = false; vm.cancelSubscription() }) {
                    Text("Cancel subscription", color = WColors.Error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingCancel = false }) { Text("Keep it", color = WColors.Brand) }
            },
            containerColor = WColors.Raised,
        )
    }
    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete your account?") },
            text = {
                Text(
                    "Your credits and creations are removed, and this can't be undone." +
                        if (vm.hasRenewingPlan) " Your subscription is cancelled too." else "",
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmingDelete = false; vm.deleteAccount(context, onLogout) }) {
                    Text("Delete account", color = WColors.Error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) { Text("Keep it", color = WColors.Brand) }
            },
            containerColor = WColors.Raised,
        )
    }
}

/** The plan and what's left of its credits, on the accent colour. */
@Composable
private fun BalanceCard(vm: AppViewModel, modifier: Modifier = Modifier) {
    Surface(color = WColors.Brand, contentColor = WColors.OnBrand, shape = RoundedCornerShape(12.dp), modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row {
                Text(
                    vm.planName?.let { "$it plan" + if (vm.onTrial) " · trial" else "" } ?: "No plan yet",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (!vm.onTrial) vm.plan?.let { Text("${it.price}/${it.period}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "${vm.credits}",
                    fontFamily = Display,
                    fontWeight = FontWeight.Bold,
                    fontSize = 80.sp,
                    lineHeight = 76.sp,
                    modifier = Modifier.alignByBaseline(),
                )
                Text(
                    if (vm.credits == 1) "credit left" else "credits left",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.alignByBaseline(),
                )
            }
            val total = vm.plan?.let { if (vm.onTrial) it.trialCredits else it.creditsPerMonth } ?: 0
            if (total > 0) {
                Box(Modifier.fillMaxWidth().height(8.dp).background(WColors.OnBrand.copy(alpha = 0.2f), FootShape)) {
                    Box(
                        Modifier
                            .fillMaxWidth((vm.credits.toFloat() / total).coerceIn(0f, 1f))
                            .height(8.dp)
                            .background(WColors.OnBrand, FootShape),
                    )
                }
            }
            val renewal = when {
                vm.subscriptionProvider != "razorpay" && vm.subscriptionProvider != "google_play" -> null
                vm.cancelAtPeriodEnd -> "Ends on ${longDate(vm.periodEnd)} and won't renew."
                else -> "Renews automatically."
            }
            listOfNotNull(imagesLeft(vm.credits), renewal).takeIf { it.isNotEmpty() }?.let {
                Text(it.joinToString(" "), fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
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
            value?.let { Text(it, fontSize = 15.sp, color = WColors.Muted) }
            Icon(WIcons.ChevronRight, null, tint = WColors.Muted, modifier = Modifier.size(18.dp))
        }
        if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(WColors.Border))
    }
}

/** "2026-12-28T…" -> "28 Dec 2026", in India time like the web app. */
private fun longDate(iso: String?): String = runCatching {
    java.time.OffsetDateTime.parse(iso)
        .atZoneSameInstant(java.time.ZoneId.of("Asia/Kolkata"))
        .format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.forLanguageTag("en-IN")))
}.getOrDefault("the end of the paid period")

/** Initials, or a person icon when there's no name. */
@Composable
private fun Avatar(initials: String?) {
    if (initials.isNullOrBlank()) {
        Icon(WIcons.Person, null, modifier = Modifier.size(26.dp))
    } else {
        Text(initials, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}
