package com.appjs.mirra.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.appjs.mirra.AppViewModel
import com.appjs.mirra.data.Creation
import com.appjs.mirra.data.StylePreference
import com.appjs.mirra.data.StyleTemplate
import com.appjs.mirra.data.Templates
import com.appjs.mirra.data.Unlimited
import com.appjs.mirra.data.creditsLabel
import com.appjs.mirra.ui.components.CreditsChip
import com.appjs.mirra.ui.components.HillsArt
import com.appjs.mirra.ui.components.Pill
import com.appjs.mirra.ui.components.PrimaryButton
import com.appjs.mirra.ui.components.RoundButton
import com.appjs.mirra.ui.components.SecondaryButton
import com.appjs.mirra.ui.components.StyleCover
import com.appjs.mirra.ui.theme.Display
import com.appjs.mirra.ui.theme.MColors
import com.appjs.mirra.ui.theme.RIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** Whether the user's unlimited plan covers a style, so its price in coins isn't shown. */
val LocalCovered = staticCompositionLocalOf<(StyleTemplate) -> Boolean> { { false } }

enum class HomeTab(val label: String) {
    TryOn("Try On"),
    Wardrobe("Wardrobe"),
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
    Box(Modifier.fillMaxSize().background(MColors.Background)) {
        if (!vm.onboardingDone) {
            WelcomeSetupScreen(vm)
            return
        }
        Box(Modifier.fillMaxSize().statusBarsPadding()) {
            when (tab) {
                HomeTab.TryOn -> TryOnTab(vm, onPickTemplate, onGetCredits, onOpenProfile)
                HomeTab.Wardrobe -> WardrobeTab(
                    vm = vm,
                    onOpen = onOpenCreation,
                    onOpenProfile = onOpenProfile,
                    onBrowse = { onTabChange(HomeTab.TryOn) },
                )
            }
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(BottomBarSpace)
                .background(Brush.verticalGradient(listOf(Color.Transparent, MColors.Background))),
        )
        HomeTabs(tab, onTabChange, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp))
    }
}

private val BottomBarSpace = 120.dp

@Composable
private fun HomeTabs(tab: HomeTab, onTabChange: (HomeTab) -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MColors.Surface,
        border = BorderStroke(1.dp, MColors.Border),
        shadowElevation = 10.dp,
        modifier = modifier,
    ) {
        Row(
            Modifier.padding(6.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HomeTab.entries.forEach { t ->
                val on = tab == t
                val icon = when (t) {
                    HomeTab.TryOn -> RIcons.Sparkles
                    HomeTab.Wardrobe -> RIcons.Image
                }
                Row(
                    Modifier
                        .height(46.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (on) MColors.HeroBg else Color.Transparent)
                        .selectable(selected = on, role = Role.Tab, onClick = { onTabChange(t) })
                        .semantics { contentDescription = t.label }
                        .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(icon, null, tint = if (on) MColors.HeroInk else MColors.Muted, modifier = Modifier.size(20.dp))
                    Text(
                        t.label,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (on) MColors.HeroInk else MColors.Muted,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileButton(vm: AppViewModel, onClick: () -> Unit) {
    val initials = vm.user?.initials
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MColors.Surface,
        contentColor = MColors.Ink,
        border = BorderStroke(1.dp, MColors.Border),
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

// ---------------------------------------------------------------- Try On (Home)

@Composable
private fun TryOnTab(
    vm: AppViewModel,
    onPick: (StyleTemplate) -> Unit,
    onGetCredits: () -> Unit,
    onOpenProfile: () -> Unit,
) {
    var occasion by rememberSaveable { mutableStateOf("All") }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var showModelSheet by rememberSaveable { mutableStateOf(false) }

    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.setMyModel(uri)
    }

    val pref = vm.stylePreference
    val categories = remember(Templates.all, pref) { Templates.categoriesFor(pref) }
    LaunchedEffect(categories) {
        if (occasion !in categories) occasion = "All"
    }

    val lookbooks = remember(Templates.all, pref, occasion, query) {
        Templates.lookbooks(pref).filter { t ->
            (occasion == "All" || t.category == occasion) &&
                (query.isBlank() || t.name.contains(query.trim(), ignoreCase = true) || t.meta.contains(query.trim(), ignoreCase = true))
        }
    }
    val hero = vm.tryOnTemplate

    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Fixed(2),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = BottomBarSpace),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalItemSpacing = 14.dp,
        modifier = Modifier.fillMaxSize(),
    ) {
        // Editorial header: Mirra AI wordmark + search + coins + profile
        item(span = StaggeredGridItemSpan.FullLine) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Drapix", style = MaterialTheme.typography.headlineSmall, color = MColors.Ink)
                    Text("Try it on before you buy.", fontSize = 12.sp, color = MColors.Muted)
                }
                RoundButton(
                    if (searching) RIcons.Close else RIcons.Search,
                    if (searching) "Close search" else "Search lookbooks",
                    onClick = {
                        searching = !searching
                        query = ""
                    },
                )
                CreditsChip(vm.credits, vm.unlimited != null, onClick = onGetCredits)
                ProfileButton(vm, onOpenProfile)
            }
        }

        if (searching) {
            item(span = StaggeredGridItemSpan.FullLine) { SearchField(query) { query = it } }
        }

        // Saved "My Model" quick bar — upload once, 1-tap try-on everywhere
        item(span = StaggeredGridItemSpan.FullLine) {
            MyModelBanner(
                modelBitmap = vm.myModelBitmap,
                onPickModel = { showModelSheet = true },
            )
        }

        // Hero "Try Any Outfit" editorial dark card
        if (hero != null && query.isBlank()) {
            item(span = StaggeredGridItemSpan.FullLine) {
                TryAnyOutfitHeroCard(hero, onClick = { onPick(hero) })
            }
        }

        // Women / Men / All style preference switcher
        item(span = StaggeredGridItemSpan.FullLine) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    // The title gives way, not the switcher: it is measured last and may wrap.
                    Text(
                        "Curated Lookbook",
                        style = MaterialTheme.typography.titleLarge,
                        color = MColors.Ink,
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                    StylePreferenceToggle(pref, onChange = vm::selectStylePreference)
                }
                if (categories.size > 1) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        modifier = Modifier.fillMaxWidth().layoutBleed(20.dp),
                    ) {
                        items(categories) { label ->
                            val on = occasion == label
                            Surface(
                                selected = on,
                                onClick = { occasion = label },
                                shape = RoundedCornerShape(50),
                                color = if (on) MColors.HeroBg else MColors.Surface,
                                contentColor = if (on) MColors.HeroInk else MColors.Ink,
                                border = BorderStroke(1.dp, if (on) MColors.HeroBg else MColors.Border),
                                modifier = Modifier.height(40.dp),
                            ) {
                                Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                                    Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (lookbooks.isEmpty()) {
            item(span = StaggeredGridItemSpan.FullLine) {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        when {
                            vm.catalogError != null -> vm.catalogError!!
                            Templates.all.isEmpty() -> "Loading lookbook…"
                            else -> "No outfits match this filter"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MColors.Muted,
                    )
                    if (vm.catalogError != null) {
                        SecondaryButton("Try again", onClick = vm::refresh, modifier = Modifier.fillMaxWidth(0.55f))
                    }
                }
            }
        } else {
            items(lookbooks, key = { it.id }) { t ->
                LookbookCard(t, onClick = { onPick(t) })
            }
        }
    }

    if (showModelSheet) {
        ModelSetupSheet(
            hasModel = vm.myModelBitmap != null,
            studioTemplate = vm.modelStudioTemplate,
            onCreateStudioModel = { t ->
                showModelSheet = false
                onPick(t)
            },
            onUploadPhoto = {
                showModelSheet = false
                modelPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onRemoveModel = {
                showModelSheet = false
                vm.clearMyModel()
            },
            onDismiss = { showModelSheet = false },
        )
    }
}

@Composable
private fun MyModelBanner(
    modelBitmap: android.graphics.Bitmap?,
    onPickModel: () -> Unit,
) {
    Surface(
        onClick = onPickModel,
        shape = RoundedCornerShape(20.dp),
        color = MColors.Surface,
        border = BorderStroke(1.dp, MColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(MColors.BrandTint)
                    .border(1.5.dp, MColors.Brand, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (modelBitmap != null) {
                    Image(
                        remember(modelBitmap) { modelBitmap.asImageBitmap() },
                        contentDescription = "My Model",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(RIcons.Person, null, tint = MColors.Brand, modifier = Modifier.size(22.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    if (modelBitmap != null) "My Model ready" else "Set your Model photo",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MColors.Ink,
                )
                Text(
                    if (modelBitmap != null) "Auto-applied for 1-tap try-ons · Tap to change"
                    else "Upload a photo or create an AI Studio Model",
                    fontSize = 12.sp,
                    color = MColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = if (modelBitmap != null) MColors.Raised else MColors.Brand,
                contentColor = if (modelBitmap != null) MColors.Ink else MColors.OnBrand,
            ) {
                Text(
                    if (modelBitmap != null) "Change" else "Add",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelSetupSheet(
    hasModel: Boolean,
    studioTemplate: StyleTemplate?,
    onCreateStudioModel: (StyleTemplate) -> Unit,
    onUploadPhoto: () -> Unit,
    onRemoveModel: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MColors.Surface) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                if (hasModel) "Update your Model photo" else "Set up your Model photo",
                style = MaterialTheme.typography.headlineSmall,
                color = MColors.Ink,
            )
            Text(
                "Used automatically across every lookbook & try-on.",
                fontSize = 13.sp,
                color = MColors.Muted,
            )

            if (studioTemplate != null) {
                Surface(
                    onClick = { onCreateStudioModel(studioTemplate) },
                    shape = RoundedCornerShape(22.dp),
                    color = MColors.HeroBg,
                    contentColor = MColors.HeroInk,
                    border = BorderStroke(1.5.dp, MColors.Brand),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            Modifier.size(46.dp).clip(CircleShape).background(MColors.Brand.copy(alpha = 0.22f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(RIcons.Sparkles, null, tint = Color(0xFFF3B7A4), modifier = Modifier.size(22.dp))
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    "Create Studio Model from selfie",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MColors.HeroInk,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                            }
                            Text(
                                "Turn any selfie into a full-body model · adjust framing, pose & build",
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = MColors.HeroMuted,
                            )
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MColors.Brand,
                                contentColor = MColors.OnBrand,
                                modifier = Modifier.padding(top = 4.dp),
                            ) {
                                Text(
                                    if (LocalCovered.current(studioTemplate)) "On your plan" else creditsLabel(studioTemplate.credits),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                        Icon(RIcons.ChevronRight, null, tint = MColors.HeroMuted, modifier = Modifier.size(20.dp))
                    }
                }
            }

            Surface(
                onClick = onUploadPhoto,
                shape = RoundedCornerShape(22.dp),
                color = MColors.Raised,
                contentColor = MColors.Ink,
                border = BorderStroke(1.dp, MColors.Border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        Modifier.size(46.dp).clip(CircleShape).background(MColors.Surface),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(RIcons.Image, null, tint = MColors.Ink, modifier = Modifier.size(22.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            "Upload an existing photo",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MColors.Ink,
                        )
                        Text(
                            "Use a clear waist-up or full-body photo from gallery",
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = MColors.Muted,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MColors.Surface,
                        border = BorderStroke(1.dp, MColors.Border),
                    ) {
                        Text(
                            "Free",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MColors.Ink,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            if (hasModel) {
                TextButton(
                    onClick = onRemoveModel,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Remove saved model", color = MColors.Error, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun TryAnyOutfitHeroCard(hero: StyleTemplate, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(26.dp),
        color = MColors.HeroBg,
        contentColor = MColors.HeroInk,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MColors.Brand.copy(alpha = 0.24f),
                    contentColor = Color(0xFFF3B7A4),
                ) {
                    Text(
                        "VIRTUAL TRY-ON",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
                Text(
                    "Try any outfit on yourself",
                    fontFamily = Display,
                    fontSize = 22.sp,
                    lineHeight = 26.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MColors.HeroInk,
                )
                Text(
                    "Upload or share any outfit photo or screenshot.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = MColors.HeroMuted,
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MColors.Brand,
                    contentColor = MColors.OnBrand,
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(RIcons.Sparkles, null, modifier = Modifier.size(14.dp))
                        Text(if (LocalCovered.current(hero)) "Try an outfit" else "Try an outfit · ${creditsLabel(hero.credits)}", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Box(
                Modifier
                    .size(width = 104.dp, height = 134.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MColors.Raised),
            ) {
                StyleCover(hero, Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun StylePreferenceToggle(current: StylePreference, onChange: (StylePreference) -> Unit) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MColors.Raised,
        border = BorderStroke(1.dp, MColors.Border),
    ) {
        Row(Modifier.padding(3.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            StylePreference.entries.forEach { pref ->
                val on = pref == current
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (on) MColors.Surface else Color.Transparent)
                        .selectable(selected = on, role = Role.Tab, onClick = { onChange(pref) })
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        pref.label,
                        fontSize = 12.sp,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                        color = if (on) MColors.Ink else MColors.Muted,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun LookbookCard(t: StyleTemplate, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        color = MColors.Surface,
        border = BorderStroke(1.dp, MColors.Border),
    ) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(4f / 5f)) {
                StyleCover(t, Modifier.fillMaxSize())
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(90.dp)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, MColors.Scrim))),
                )
                if (t.isNew || t.trending) {
                    Pill(
                        if (t.trending) "Trending" else "New",
                        background = if (t.trending) MColors.HeroBg.copy(alpha = 0.85f) else MColors.Brand,
                        content = MColors.White,
                        modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                    )
                }
                if (!LocalCovered.current(t)) Text(
                    creditsLabel(t.credits),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MColors.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                        .background(MColors.Scrim, RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(t.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(t.category, fontSize = 12.sp, color = MColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Surface(
        shape = RoundedCornerShape(50),
        color = MColors.Surface,
        border = BorderStroke(1.dp, MColors.BorderStrong),
        modifier = Modifier.fillMaxWidth().height(46.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(RIcons.Search, null, tint = MColors.Muted, modifier = Modifier.size(18.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) Text("Search sarees, blazers, streetwear…", fontSize = 14.sp, color = MColors.Muted)
                BasicTextField(
                    value = query,
                    onValueChange = onChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MColors.Ink),
                    cursorBrush = SolidColor(MColors.Brand),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
        }
    }
}

private fun Modifier.layoutBleed(horizontal: androidx.compose.ui.unit.Dp) = layout { measurable, constraints ->
    val extra = horizontal.roundToPx() * 2
    val placeable = measurable.measure(constraints.copy(maxWidth = constraints.maxWidth + extra))
    layout(placeable.width - extra, placeable.height) {
        placeable.place(-extra / 2, 0)
    }
}

// ---------------------------------------------------------------- Wardrobe (Saved Looks + A vs B Compare)

@Composable
private fun WardrobeTab(
    vm: AppViewModel,
    onOpen: (Creation) -> Unit,
    onOpenProfile: () -> Unit,
    onBrowse: () -> Unit,
) {
    val context = LocalContext.current
    var compareMode by remember { mutableStateOf(false) }
    val selectedForCompare = remember { mutableStateListOf<String>() }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Wardrobe", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            if (vm.creations.size >= 2) {
                Surface(
                    onClick = {
                        compareMode = !compareMode
                        selectedForCompare.clear()
                    },
                    shape = RoundedCornerShape(50),
                    color = if (compareMode) MColors.Brand else MColors.Surface,
                    contentColor = if (compareMode) MColors.OnBrand else MColors.Ink,
                    border = BorderStroke(1.dp, if (compareMode) MColors.Brand else MColors.Border),
                ) {
                    Text(
                        if (compareMode) "Done" else "Compare A/B",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
            ProfileButton(vm, onOpenProfile)
        }

        if (compareMode) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MColors.BrandTint,
                border = BorderStroke(1.dp, MColors.Brand.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        when (selectedForCompare.size) {
                            0 -> "Tap 2 looks to create an A vs B poll card"
                            1 -> "Pick 1 more look for B"
                            else -> "Ready to share A vs B!"
                        },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MColors.Ink,
                        modifier = Modifier.weight(1f),
                    )
                    if (selectedForCompare.size == 2) {
                        Surface(
                            onClick = {
                                val a = vm.creations.firstOrNull { it.id == selectedForCompare[0] }
                                val b = vm.creations.firstOrNull { it.id == selectedForCompare[1] }
                                if (a != null && b != null) {
                                    vm.shareCompare(a, b) { intent ->
                                        runCatching { context.startActivity(intent) }
                                    }
                                }
                            },
                            shape = RoundedCornerShape(50),
                            color = MColors.Brand,
                            contentColor = MColors.OnBrand,
                        ) {
                            Text(
                                "Share Poll",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }
        }

        if (vm.creations.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().weight(1f).padding(bottom = BottomBarSpace),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                HillsArt(Modifier.size(88.dp))
                Text("Your wardrobe is empty", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 14.dp))
                Text(
                    "Every outfit you try on will be saved here so you can compare looks.",
                    fontSize = 14.sp,
                    color = MColors.Muted,
                    modifier = Modifier.padding(top = 6.dp, bottom = 20.dp),
                )
                PrimaryButton("Explore Lookbooks", onClick = onBrowse, modifier = Modifier.fillMaxWidth(0.65f))
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(bottom = BottomBarSpace),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(vm.creations, key = { it.id }) { c ->
                    val badge = when (selectedForCompare.indexOf(c.id)) {
                        0 -> "A"
                        1 -> "B"
                        else -> null
                    }
                    WardrobeCard(
                        c = c,
                        vm = vm,
                        badge = badge,
                        onClick = {
                            if (compareMode) {
                                if (c.id in selectedForCompare) {
                                    selectedForCompare.remove(c.id)
                                } else if (selectedForCompare.size < 2) {
                                    selectedForCompare.add(c.id)
                                }
                            } else {
                                onOpen(c)
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun WardrobeCard(c: Creation, vm: AppViewModel, badge: String?, onClick: () -> Unit) {
    val t = Templates.byId(c.templateId)
    var thumb by remember(c.resultPath) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(c.resultPath) {
        thumb = withContext(Dispatchers.IO) {
            c.resultPath.takeIf { it.isNotBlank() }?.let(android.graphics.BitmapFactory::decodeFile)?.asImageBitmap()
        }
    }
    Column(
        Modifier.clip(RoundedCornerShape(22.dp)).clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 5f)
                .clip(RoundedCornerShape(22.dp))
                .background(MColors.Raised)
                .then(if (badge != null) Modifier.border(2.5.dp, MColors.Brand, RoundedCornerShape(22.dp)) else Modifier),
        ) {
            thumb?.let { Image(it, contentDescription = t?.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            if (badge != null) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                        .size(30.dp)
                        .background(MColors.Brand, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(badge, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MColors.OnBrand)
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(bottom = 4.dp)) {
            Text(t?.name ?: "Try-On", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(c.createdAt)),
                fontSize = 12.sp,
                color = MColors.Muted,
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
    onPickTemplate: (StyleTemplate) -> Unit,
    onLogout: () -> Unit,
) {
    val context = LocalContext.current
    var confirmingCancel by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var showModelSheet by rememberSaveable { mutableStateOf(false) }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.setMyModel(uri)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MColors.Background)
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
                Box(Modifier.size(56.dp).background(MColors.Raised, CircleShape), contentAlignment = Alignment.Center) {
                    Avatar(user?.initials)
                }
                Column(Modifier.weight(1f)) {
                    when {
                        user?.email != null -> {
                            Text(user.name ?: "Google account", style = MaterialTheme.typography.titleLarge)
                            Text(user.email, fontSize = 14.sp, color = MColors.Muted)
                        }
                        user?.phone != null -> {
                            Text("${vm.countryCode} ${vm.displayPhone(user.phone)}", style = MaterialTheme.typography.titleLarge)
                            Text("Signed in with your mobile number", fontSize = 14.sp, color = MColors.Muted)
                        }
                    }
                }
            }

            // My Model photo card
            Box(Modifier.padding(top = 18.dp)) {
                MyModelBanner(
                    modelBitmap = vm.myModelBitmap,
                    onPickModel = { showModelSheet = true },
                )
            }

            // Style preference row
            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "Lookbook preference",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MColors.Ink,
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                )
                StylePreferenceToggle(vm.stylePreference, onChange = vm::selectStylePreference)
            }

            BalanceCard(vm, Modifier.padding(top = 18.dp, bottom = 12.dp))

            ProfileRow(RIcons.Image, "My wardrobe", value = "${vm.creations.size}", onClick = onCreations)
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
                ProfileRow(RIcons.Refresh, "Manage on Google Play", onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(playUrl))) }
                })
            } else if (vm.hasRenewingPlan) {
                ProfileRow(
                    RIcons.Refresh,
                    if (vm.cancelling) "Cancelling…" else "Cancel subscription",
                    enabled = !vm.cancelling,
                    onClick = { confirmingCancel = true },
                )
            }
            vm.cancelError?.let { Text(it, fontSize = 13.sp, color = MColors.Error, modifier = Modifier.padding(vertical = 8.dp)) }
            ProfileRow(RIcons.Logout, "Log out", last = true, onClick = { vm.logout(context); onLogout() })

            TextButton(
                onClick = { confirmingDelete = true },
                enabled = !vm.deleting,
                contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.padding(top = 8.dp).height(48.dp),
            ) {
                Text(
                    if (vm.deleting) "Deleting…" else "Delete account",
                    color = MColors.Error,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
            }
            vm.deleteError?.let { Text(it, fontSize = 13.sp, color = MColors.Error) }
        }
    }

    if (confirmingCancel) {
        AlertDialog(
            onDismissRequest = { confirmingCancel = false },
            title = { Text("Cancel your subscription?") },
            text = { Text("It won't renew. Your plan and coins stay until ${longDate(vm.periodEnd)}.") },
            confirmButton = {
                TextButton(onClick = { confirmingCancel = false; vm.cancelSubscription() }) {
                    Text("Cancel subscription", color = MColors.Error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingCancel = false }) { Text("Keep it", color = MColors.Brand) }
            },
            containerColor = MColors.Surface,
        )
    }
    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete your account?") },
            text = {
                Text(
                    "Your coins and wardrobe looks are removed, and this can't be undone." +
                        if (vm.hasRenewingPlan) " Your subscription is cancelled too." else "",
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmingDelete = false; vm.deleteAccount(context, onLogout) }) {
                    Text("Delete account", color = MColors.Error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) { Text("Keep it", color = MColors.Brand) }
            },
            containerColor = MColors.Surface,
        )
    }
    if (showModelSheet) {
        ModelSetupSheet(
            hasModel = vm.myModelBitmap != null,
            studioTemplate = vm.modelStudioTemplate,
            onCreateStudioModel = { t ->
                showModelSheet = false
                onPickTemplate(t)
            },
            onUploadPhoto = {
                showModelSheet = false
                modelPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onRemoveModel = {
                showModelSheet = false
                vm.clearMyModel()
            },
            onDismiss = { showModelSheet = false },
        )
    }
}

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
    Surface(color = MColors.HeroBg, contentColor = MColors.HeroInk, shape = RoundedCornerShape(26.dp), modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row {
                Text(header, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (!vm.onTrial && (unlimited != null || !vm.cancelAtPeriodEnd)) {
                    vm.plan?.let { Text("${it.price}/${it.period}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (unlimited != null) "Unlimited" else "${vm.credits}",
                    fontFamily = Display,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (unlimited != null) 44.sp else 60.sp,
                    lineHeight = if (unlimited != null) 52.sp else 60.sp,
                    letterSpacing = (-1.2).sp,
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
                Box(Modifier.fillMaxWidth().height(7.dp).background(MColors.HeroInk.copy(alpha = 0.2f), RoundedCornerShape(50))) {
                    Box(
                        Modifier
                            .fillMaxWidth((vm.credits.toFloat() / total).coerceIn(0f, 1f))
                            .height(7.dp)
                            .background(MColors.Brand, RoundedCornerShape(50)),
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
            footer?.let { Text(it, fontSize = 13.sp, lineHeight = 19.sp, color = MColors.HeroMuted) }
        }
    }
}

private fun imagesLeft(credits: Int): String? {
    val price = Templates.all.map { it.credits }.distinct().singleOrNull()?.takeIf { it > 0 } ?: return null
    return when (val n = credits / price) {
        0 -> "A try-on takes ${creditsLabel(price)}."
        1 -> "Enough for 1 more try-on."
        else -> "Enough for $n more try-ons."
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
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(icon, null, modifier = Modifier.size(20.dp))
            Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            value?.let { Text(it, fontSize = 15.sp, color = MColors.Muted) }
            Icon(RIcons.ChevronRight, null, tint = MColors.Muted, modifier = Modifier.size(18.dp))
        }
        if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(MColors.Border))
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

internal fun longDate(iso: String?): String = runCatching {
    java.time.OffsetDateTime.parse(iso)
        .atZoneSameInstant(java.time.ZoneId.of("Asia/Kolkata"))
        .format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.forLanguageTag("en-IN")))
}.getOrDefault("the end of the paid period")

@Composable
private fun Avatar(initials: String?) {
    if (initials.isNullOrBlank()) {
        Icon(RIcons.Person, null, modifier = Modifier.size(26.dp))
    } else {
        Text(initials, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

// ---------------------------------------------------------------- Welcome Setup (First-Launch Guided Flow)

@Composable
private fun WelcomeSetupScreen(vm: AppViewModel) {
    var pickedPref by remember {
        mutableStateOf(if (vm.stylePreference == StylePreference.ALL) StylePreference.WOMEN else vm.stylePreference)
    }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.setMyModel(uri)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text("Drapix", style = MaterialTheme.typography.headlineSmall, color = MColors.Ink)
                Text("Try it on before you buy.", fontSize = 12.sp, color = MColors.Muted)
            }
            TextButton(onClick = {
                vm.selectStylePreference(StylePreference.ALL)
                vm.completeOnboarding()
            }) {
                Text("Skip", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MColors.Muted)
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Personalise your mirror",
                style = MaterialTheme.typography.displaySmall,
                color = MColors.Ink,
            )
            Text(
                "Pick your wardrobe style so every lookbook is tailored to you.",
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = MColors.Muted,
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(
                Triple(StylePreference.WOMEN, "Women", "Sarees, lehengas, blazers & evening wear"),
                Triple(StylePreference.MEN, "Men", "Sherwanis, bandhgalas, tailoring & streetwear"),
            ).forEach { (pref, title, subtitle) ->
                val selected = pickedPref == pref
                Surface(
                    onClick = { pickedPref = pref },
                    shape = RoundedCornerShape(22.dp),
                    color = if (selected) MColors.HeroBg else MColors.Surface,
                    contentColor = if (selected) MColors.HeroInk else MColors.Ink,
                    border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) MColors.Brand else MColors.Border),
                    modifier = Modifier.weight(1f),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(title, fontFamily = Display, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            subtitle,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = if (selected) MColors.HeroMuted else MColors.Muted,
                        )
                    }
                }
            }
        }

        // Optional Step 2: Set My Model photo once
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Add your Model photo (optional)", style = MaterialTheme.typography.titleMedium, color = MColors.Ink)
            Text(
                "Upload 1 waist-up or full-body photo in good lighting. We'll reuse it automatically so every try-on takes 1 tap.",
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = MColors.Muted,
            )
            MyModelBanner(
                modelBitmap = vm.myModelBitmap,
                onPickModel = {
                    modelPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
            )
        }

        Box(Modifier.weight(1f))

        PrimaryButton(
            text = "Enter Drapix",
            onClick = {
                vm.selectStylePreference(pickedPref)
                vm.completeOnboarding()
            },
        )
    }
}
