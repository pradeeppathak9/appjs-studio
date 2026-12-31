package com.appjs.mirra.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.appjs.mirra.AppViewModel
import com.appjs.mirra.data.PhotoSlot
import com.appjs.mirra.data.ShareApp
import com.appjs.mirra.data.ShareApps
import com.appjs.mirra.data.StyleOption
import com.appjs.mirra.data.StyleTemplate
import com.appjs.mirra.data.Templates
import com.appjs.mirra.data.creditsLabel
import com.appjs.mirra.ui.components.BeforeInset
import com.appjs.mirra.ui.components.GifPicture
import com.appjs.mirra.ui.components.LoopingVideo
import com.appjs.mirra.ui.components.Pill
import com.appjs.mirra.ui.components.PrimaryButton
import com.appjs.mirra.ui.components.RoundButton
import com.appjs.mirra.ui.components.SPLIT_MIN
import com.appjs.mirra.ui.components.SecondaryButton
import com.appjs.mirra.ui.components.SplitSlider
import com.appjs.mirra.ui.components.StyleCover
import com.appjs.mirra.ui.components.StylePreview
import com.appjs.mirra.ui.theme.MColors
import com.appjs.mirra.ui.theme.RIcons

// ---------------------------------------------------------------- 04 Add photo

@Composable
fun UploadScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onGetCredits: () -> Unit,
    onGenerated: () -> Unit,
) {
    val t = vm.template
    val single = t.slots.size == 1
    val photo = if (single) vm.photo(0) else null
    val hasBackdrop = photo != null || t.coverUrl != null
    var pendingCameraUri by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSlot by rememberSaveable { mutableIntStateOf(0) } // the slot the gallery or camera is open for
    var choosing by rememberSaveable { mutableStateOf<Int?>(null) } // the slot tapped in a style with several
    var switchingStyle by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.clearError() } // not another screen's error

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { vm.loadPhoto(it, pendingSlot) }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pendingCameraUri
        if (ok && uri != null) vm.loadPhoto(Uri.parse(uri), pendingSlot)
    }

    BackHandler(enabled = vm.generating) { /* wait for generation to finish */ }

    val openGalleryFor = { slot: Int ->
        pendingSlot = slot
        gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    val openCameraFor = { slot: Int ->
        pendingSlot = slot
        val uri = vm.newCameraUri()
        pendingCameraUri = uri.toString()
        camera.launch(uri)
    }
    val openGallery = { openGalleryFor(0) }
    val openCamera = { openCameraFor(0) }

    Box(Modifier.fillMaxSize().background(MColors.Background)) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            // ---- top visual: clean style preview (before picking) or the user's photo (after picking)
            Box(Modifier.fillMaxWidth().weight(1f)) {
                if (single && photo != null) {
                    Image(
                        remember(photo) { photo.asImageBitmap() },
                        contentDescription = "Your photo",
                        contentScale = ContentScale.Crop,
                        alignment = BiasAlignment(0f, -0.4f),
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)),
                    )
                } else if (t.coverUrl != null) {
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)).background(t.color)) {
                        StylePreview(t, Modifier.fillMaxSize())
                        if (!t.samePose && t.beforeUrl != null) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(96.dp)
                                    .align(Alignment.BottomCenter)
                                    .background(Brush.verticalGradient(listOf(Color.Transparent, MColors.Scrim))),
                            )
                            BeforeInset(t, 76.dp, Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 16.dp))
                        }
                    }
                } else {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .padding(top = 64.dp, start = 20.dp, end = 20.dp, bottom = 12.dp)
                            .dashedBorder(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(RIcons.ImageThin, null, tint = MColors.Muted, modifier = Modifier.size(40.dp))
                            Text("Add a clear, well-lit photo", fontSize = 14.sp, color = MColors.Muted)
                        }
                    }
                }
                if (hasBackdrop) StatusBarShade()
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RoundButton(RIcons.ArrowBack, "Back to styles", onBack, onPhoto = hasBackdrop)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (single && photo != null) {
                            Surface(
                                onClick = { choosing = 0 },
                                enabled = !vm.generating,
                                shape = RoundedCornerShape(50),
                                color = MColors.Scrim,
                                contentColor = MColors.White,
                                modifier = Modifier.height(44.dp),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(RIcons.Camera, null, modifier = Modifier.size(16.dp))
                                    Text("Change", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        Surface(
                            onClick = { if (!vm.canAfford) onGetCredits() },
                            enabled = !vm.generating && !vm.canAfford,
                            shape = RoundedCornerShape(50),
                            color = MColors.Scrim,
                            contentColor = MColors.White,
                            modifier = Modifier
                                .height(44.dp)
                                .semantics { contentDescription = if (vm.covers(t)) "Unlimited" else creditsLabel(vm.credits) },
                        ) {
                            Row(
                                Modifier.padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(RIcons.Coin, null, tint = MColors.Brand, modifier = Modifier.size(16.dp))
                                Text(if (vm.covers(t)) "Unlimited" else creditsLabel(vm.credits), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            if (single && photo == null) {
                // ---- State 1 (single photo): focused photo picker
                Column(
                    Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 20.dp)
                        .padding(top = 20.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            t.name,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (t.category.isNotBlank()) Pill(t.category, MColors.Raised, MColors.Muted)
                    }
                    if (t.subtitle.isNotBlank()) {
                        Text(
                            t.subtitle,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = MColors.Muted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    vm.error?.let { Text(it, fontSize = 13.sp, lineHeight = 18.sp, color = MColors.Error) }
                    PrimaryButton(
                        if (t.modelStudio) "Upload your selfie" else "Upload your photo",
                        onClick = openGallery,
                        icon = RIcons.Image,
                    )
                    SecondaryButton(
                        if (t.modelStudio) "Take a selfie" else "Take a mirror photo",
                        onClick = openCamera,
                        modifier = Modifier.fillMaxWidth(),
                        icon = RIcons.Camera,
                        height = 48.dp,
                    )
                }
            } else {
                // ---- State 2 (single photo picked) or multi-photo flow: style row, slots/options, and active CTA
                val share = if (t.options.isEmpty()) 0.38f else 0.48f
                Column(
                    Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxWidth()
                        .heightIn(max = (LocalConfiguration.current.screenHeightDp * share).dp)
                        .verticalScroll(rememberScrollState())
                        .padding(top = 16.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    StyleHeaderRow(
                        t = t,
                        showSwitch = !t.modelStudio,
                        onSwitch = { if (!vm.generating) switchingStyle = true },
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                    if (!single) {
                        PhotoSlots(
                            slots = t.slots,
                            photo = vm::photo,
                            onTap = { if (!vm.generating) choosing = it },
                        )
                    }
                    if (single || vm.photosReady) {
                        t.options.forEach { o -> OptionPicker(o, vm.option(o)) { vm.setOption(o, it) } }
                    }
                }

                Box(
                    Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 20.dp)
                        .padding(top = 4.dp, bottom = 16.dp),
                ) {
                    val nextMissingSlot = if (!single) {
                        t.slots.indices.firstOrNull { t.slots[it].required && vm.photo(it) == null }
                    } else {
                        null
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        vm.error?.let { Text(it, fontSize = 13.sp, lineHeight = 18.sp, color = MColors.Error) }
                        if (nextMissingSlot != null) {
                            val missingSlot = t.slots[nextMissingSlot]
                            val ctaText = if (missingSlot.name == "outfit") {
                                "Pick an outfit screenshot"
                            } else {
                                "Add ${missingSlot.label.lowercase()}"
                            }
                            PrimaryButton(
                                text = ctaText,
                                onClick = { choosing = nextMissingSlot },
                                icon = RIcons.Image,
                            )
                        } else if (vm.canAfford) {
                            val actionLabel = when {
                                t.modelStudio -> "Create Studio Model"
                                t.video -> "Create video"
                                else -> "Try On"
                            }
                            PrimaryButton(
                                text = if (vm.covers(t)) actionLabel else "$actionLabel · ${creditsLabel(t.credits)}",
                                onClick = { vm.generate(onGenerated) },
                                enabled = vm.photosReady,
                            )
                            // The server decides; this says why it would refuse, and until when
                            vm.unlimited?.takeIf { vm.covers(t) }?.let(::unlimitedLeft)?.let {
                                Text(
                                    it,
                                    fontSize = 13.sp,
                                    color = MColors.Muted,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        } else {
                            PrimaryButton(
                                text = when {
                                    vm.canUpgradeFromTrial -> "Get more images"
                                    vm.canUpgradeToUnlimited -> "Go unlimited"
                                    vm.canTopUpForTemplate -> "Top up coins"
                                    else -> "Subscribe to create"
                                },
                                onClick = onGetCredits,
                            )
                            Text(
                                "Needs ${creditsLabel(t.credits)} · you have ${vm.credits}",
                                fontSize = 13.sp,
                                color = MColors.Muted,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }

        choosing?.let { slot ->
            PhotoSourceSheet(
                title = t.slots.getOrNull(slot)?.label.orEmpty(),
                hasPhoto = vm.photo(slot) != null,
                onCamera = { choosing = null; openCameraFor(slot) },
                onGallery = { choosing = null; openGalleryFor(slot) },
                onRemove = { choosing = null; vm.clearPhoto(slot) },
                onDismiss = { choosing = null },
            )
        }
        if (switchingStyle) {
            StylePickerSheet(
                selectedId = t.id,
                onPick = {
                    vm.selectTemplate(it)
                    switchingStyle = false
                },
                onDismiss = { switchingStyle = false },
            )
        }
        if (vm.generating) GeneratingOverlay(t.name, t.video)
    }
}

/** Compact selected-style card with a Switch button to open the style picker sheet. */
@Composable
private fun StyleHeaderRow(
    t: StyleTemplate,
    onSwitch: () -> Unit,
    modifier: Modifier = Modifier,
    showSwitch: Boolean = true,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MColors.Surface,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(t.color)) {
                StyleCover(t, Modifier.fillMaxSize())
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(t.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (t.category.isNotBlank()) {
                    Text(t.category, style = MaterialTheme.typography.bodySmall, color = MColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (showSwitch) {
                Surface(
                    onClick = onSwitch,
                    shape = RoundedCornerShape(50),
                    color = MColors.Raised,
                    contentColor = MColors.Ink,
                    modifier = Modifier.height(34.dp),
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(RIcons.Grid, null, modifier = Modifier.size(14.dp))
                        Text("Switch", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/** Visual "You + Outfit" formula for 2-slot Try-On, or compact slot tiles for other multi-slot styles. */
@Composable
private fun PhotoSlots(slots: List<PhotoSlot>, photo: (Int) -> Bitmap?, onTap: (Int) -> Unit, modifier: Modifier = Modifier) {
    if (slots.size == 2 && slots[1].name == "outfit") {
        Row(
            modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            listOf(
                Triple(0, "You", "My Model"),
                Triple(1, "Outfit", "Any photo or screenshot"),
            ).forEachIndexed { idx, (slotIndex, title, hint) ->
                if (idx == 1) {
                    Text("+", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = MColors.Brand)
                }
                val picture = photo(slotIndex)
                val shape = RoundedCornerShape(20.dp)
                Column(
                    Modifier
                        .weight(1f)
                        .clip(shape)
                        .clickable(role = Role.Button) { onTap(slotIndex) }
                        .semantics(mergeDescendants = true) {
                            contentDescription = "$title, ${if (picture == null) "add photo" else "change photo"}"
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(128.dp)
                            .clip(shape)
                            .background(MColors.Surface)
                            .border(1.5.dp, if (picture == null) MColors.BorderStrong else MColors.Brand, shape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (picture == null) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 8.dp),
                            ) {
                                Icon(RIcons.Plus, null, tint = MColors.Brand, modifier = Modifier.size(26.dp))
                                Text(
                                    if (slotIndex == 1) "Add outfit\nscreenshot" else "Add your\nphoto",
                                    fontSize = 12.sp,
                                    lineHeight = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MColors.Ink,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        } else {
                            Image(
                                remember(picture) { picture.asImageBitmap() },
                                null,
                                Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                                alignment = BiasAlignment(0f, -0.4f),
                            )
                            Text(
                                if (slotIndex == 0) "My Model" else "Outfit",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MColors.White,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 6.dp)
                                    .background(MColors.Scrim, RoundedCornerShape(50))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MColors.Ink)
                    Text(hint, fontSize = 11.sp, color = MColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        return
    }
    LazyRow(
        modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
    ) {
        items(slots.size) { i ->
            val picture = photo(i)
            val label = slots[i].label
            val shape = RoundedCornerShape(20.dp)
            Column(
                Modifier
                    .width(108.dp)
                    .clip(shape)
                    .clickable(role = Role.Button) { onTap(i) }
                    .semantics(mergeDescendants = true) { contentDescription = "$label, ${if (picture == null) "add photo" else "change photo"}" },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier.size(width = 108.dp, height = 120.dp).clip(shape).background(MColors.Surface).border(1.5.dp, if (picture == null) MColors.BorderStrong else MColors.Brand, shape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (picture == null) {
                        Icon(RIcons.Plus, null, tint = MColors.Ink, modifier = Modifier.size(28.dp))
                    } else {
                        Image(
                            remember(picture) { picture.asImageBitmap() },
                            null,
                            Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                            alignment = BiasAlignment(0f, -0.4f),
                        )
                    }
                }
                Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (slots.any { !it.required }) {
                    Text(if (slots[i].required) "Needed" else "Optional", fontSize = 12.sp, color = MColors.Muted)
                }
            }
        }
    }
}

/** Where to get the photo for one slot. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhotoSourceSheet(
    title: String,
    hasPhoto: Boolean,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MColors.Surface) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Text("A clear, well-lit photo of a face works best.", fontSize = 14.sp, color = MColors.Muted)
            SecondaryButton("Camera", onCamera, Modifier.fillMaxWidth(), icon = RIcons.Camera)
            SecondaryButton("Gallery", onGallery, Modifier.fillMaxWidth(), icon = RIcons.Image)
            if (hasPhoto) TextButton(onClick = onRemove, Modifier.fillMaxWidth()) { Text("Remove photo", color = MColors.Error) }
        }
    }
}

/** Bottom sheet to switch the active style without cluttering the upload screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StylePickerSheet(selectedId: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MColors.Surface) {
        Column(
            Modifier.fillMaxWidth().padding(bottom = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Switch style", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 20.dp))
            StyleStrip(selectedId = selectedId, onPick = onPick)
        }
    }
}

/** One of the style's options: pills for short choices, a selector + sheet for long/many choices, or a text field. */
@Composable
private fun OptionPicker(option: StyleOption, value: String, onChange: (String) -> Unit) {
    val shortChoices = option.choices.isNotEmpty() && option.choices.size <= 4 && option.choices.all { it.length <= 16 }
    if (option.choices.isEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(option.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp))
            OutlinedTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).semantics { contentDescription = option.label },
            )
        }
    } else if (shortChoices) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(option.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp))
            LazyRow(
                Modifier.selectableGroup(),
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(option.choices) { choice ->
                    val on = choice == value
                    Box(
                        Modifier
                            .height(44.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (on) MColors.Ink else Color.Transparent)
                            .border(1.dp, if (on) MColors.Ink else MColors.Border, RoundedCornerShape(50))
                            .selectable(selected = on, role = Role.RadioButton, onClick = { onChange(choice) })
                            .padding(horizontal = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(choice, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (on) MColors.OnBrand else MColors.Ink)
                    }
                }
            }
        }
    } else {
        var open by rememberSaveable(option.name) { mutableStateOf(false) }
        val displayValue = value.ifBlank { option.choices.firstOrNull().orEmpty() }
        Surface(
            onClick = { open = true },
            shape = RoundedCornerShape(16.dp),
            color = MColors.Surface,
            border = BorderStroke(1.dp, MColors.Border),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .semantics { contentDescription = "${option.label}: $displayValue" },
        ) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(option.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MColors.Muted)
                    Text(
                        displayValue,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MColors.Ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(RIcons.ChevronDown, null, tint = MColors.Muted, modifier = Modifier.size(20.dp))
            }
        }
        if (open) {
            OptionChoicesSheet(
                title = option.label,
                choices = option.choices,
                selected = displayValue,
                onPick = {
                    open = false
                    onChange(it)
                },
                onDismiss = { open = false },
            )
        }
    }
}

/** Bottom sheet listing full readable option values. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OptionChoicesSheet(
    title: String,
    choices: List<String>,
    selected: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MColors.Surface) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
                .navigationBarsPadding()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 4.dp))
            choices.forEach { choice ->
                val on = choice == selected
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (on) MColors.Selected else MColors.Raised,
                    border = BorderStroke(1.dp, if (on) MColors.Brand else MColors.Border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .selectable(selected = on, role = Role.RadioButton, onClick = { onPick(choice) }),
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            choice,
                            fontSize = 15.sp,
                            lineHeight = 20.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            color = MColors.Ink,
                            modifier = Modifier.weight(1f),
                        )
                        if (on) Icon(RIcons.Check, null, tint = MColors.Brand, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

/** Keeps the white clock and status icons readable over a picture at the top of the screen. */
@Composable
internal fun StatusBarShade() {
    Box(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent)))
            .statusBarsPadding()
            .height(40.dp),
    )
}

private fun Modifier.dashedBorder() = drawBehind {
    drawRoundRect(
        color = MColors.BorderStrong,
        cornerRadius = CornerRadius(28.dp.toPx()),
        style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()))),
    )
}

/** Every style as a small picture; the chosen one is ringed. */
@Composable
private fun StyleStrip(selectedId: String, onPick: (String) -> Unit) {
    val state = rememberLazyListState(Templates.all.indexOfFirst { it.id == selectedId }.coerceAtLeast(0))
    LazyRow(
        state = state,
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.selectableGroup(),
    ) {
        items(Templates.all, key = { it.id }) { t ->
            val on = t.id == selectedId
            Column(
                // wider than the picture, so a long word such as "Pre-Wedding" fits on one line
                Modifier.width(90.dp).selectable(selected = on, role = Role.RadioButton, onClick = { onPick(t.id) }),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .size(74.dp)
                        .border(3.dp, if (on) MColors.Brand else Color.Transparent, RoundedCornerShape(22.dp))
                        .padding(6.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(t.color),
                ) { StyleCover(t, Modifier.fillMaxSize()) }
                Text(
                    t.name,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (on) MColors.Ink else MColors.Muted,
                    textAlign = TextAlign.Center,
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun GeneratingOverlay(styleName: String, video: Boolean) {
    Box(
        Modifier
            .fillMaxSize()
            .background(MColors.Background.copy(alpha = 0.92f))
            .then(Modifier.clickableNoRipple()),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            CircularProgressIndicator(color = MColors.Brand, strokeWidth = 3.dp, modifier = Modifier.size(48.dp))
            Text("Applying $styleName…", style = MaterialTheme.typography.titleLarge)
            Text(if (video) "A video takes a few minutes. Keep the app open." else "This usually takes a few seconds.", fontSize = 14.sp, color = MColors.Muted)
        }
    }
}

/** Swallows touches so the screen underneath can't be used during generation. */
@Composable
private fun Modifier.clickableNoRipple(): Modifier {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    return this.then(Modifier.selectable(selected = false, interactionSource = source, indication = null, onClick = {}))
}

// ---------------------------------------------------------------- 05 Result

@Composable
fun ResultScreen(
    vm: AppViewModel,
    onClose: () -> Unit,
    onRegenerate: () -> Unit,
    onTryStyle: (String) -> Unit,
) {
    val context = LocalContext.current
    val c = vm.current
    if (c == null) {
        androidx.compose.runtime.LaunchedEffect(Unit) { onClose() }
        return
    }
    val t = Templates.byId(c.templateId) ?: Templates.first
    var saving by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
    val after = vm.currentResult
    // a video keeps the shape it was made in; a picture has the one that was asked for
    val shape = if (c.videoPath != null && after != null) after.width.toFloat() / after.height else c.ratio.w.toFloat() / c.ratio.h
    val others = Templates.lookbooks(vm.stylePreference).filter { it.id != t.id }.ifEmpty { Templates.all.filter { it.id != t.id } }
    // looked up again on coming back, in case one was installed or removed
    var shareApps by remember { mutableStateOf(emptyList<ShareApp>()) }
    LifecycleResumeEffect(Unit) {
        shareApps = ShareApps.find(context)
        onPauseOrDispose {}
    }

    Column(
        Modifier.fillMaxSize().background(MColors.Background),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .aspectRatio(shape, matchHeightConstraintsFirst = shape < 0.7f)
                    .clip(RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp))
                    .background(t.color),
                contentAlignment = Alignment.Center,
            ) {
                val gif = c.gifPath
                if (after != null && c.videoPath != null) {
                    Image(remember(after) { after.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    LoopingVideo(c.videoPath, "Your video in ${t.name}", Modifier.fillMaxSize())
                } else if (gif != null && vm.showGif) {
                    GifPicture(gif, "Your GIF in ${t.name}", Modifier.fillMaxSize())
                } else if (after != null) {
                    // made from several photos: one of them is no "before"
                    CompareSlider(vm.currentOriginal.takeIf { t.slots.size == 1 }, after, "Your photo in ${t.name}", Modifier.fillMaxSize())
                } else {
                    CircularProgressIndicator(color = MColors.Brand, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                }
                if (vm.canMakeGif || gif != null) {
                    GifSwitch(
                        made = gif != null,
                        making = vm.makingGif,
                        on = vm.showGif,
                        onMake = { vm.makeGif { Toast.makeText(context, "Couldn't make the GIF. Try again.", Toast.LENGTH_SHORT).show() } },
                        onSwitch = { vm.showGif = it },
                        Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
                    )
                }
            }
            StatusBarShade()
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                RoundButton(RIcons.Close, "Close", onClose, onPhoto = true)
                if (c.jobId != null) RoundButton(RIcons.Flag, "Report this image", { reporting = true }, onPhoto = true)
            }
        }

        Column(
            Modifier.widthIn(max = 600.dp).navigationBarsPadding().padding(top = 18.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(t.name, style = MaterialTheme.typography.titleLarge)
                Text(
                    vm.unlimited?.let { unlimitedLeft(it) ?: "Unlimited" } ?: "${creditsLabel(vm.credits)} left",
                    fontSize = 14.sp,
                    color = MColors.Muted,
                )
            }
            if (t.modelStudio && after != null) {
                PrimaryButton(
                    "Use as My Model",
                    onClick = {
                        vm.setMyModel(after)
                        Toast.makeText(context, "Saved as My Model", Toast.LENGTH_SHORT).show()
                        onClose()
                    },
                    icon = RIcons.Person,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
            Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (t.modelStudio && after != null) {
                    SecondaryButton(
                        "Share",
                        onClick = { vm.shareIntent()?.let(context::startActivity) },
                        icon = RIcons.Share,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    PrimaryButton(
                        "Share",
                        onClick = { vm.shareIntent()?.let(context::startActivity) },
                        icon = RIcons.Share,
                        modifier = Modifier.weight(1f),
                    )
                }
                RoundButton(
                    RIcons.Download,
                    if (saving) "Saving" else "Save to phone",
                    onClick = {
                        saving = true
                        vm.saveCurrent { ok ->
                            saving = false
                            Toast.makeText(
                                context,
                                if (!ok) "Couldn't save it" else if (c.videoPath != null) "Saved to Movies/Drapix" else "Saved to Pictures/Drapix",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    size = 56.dp,
                    enabled = !saving,
                )
                RoundButton(RIcons.Refresh, "Make another version", onRegenerate, size = 56.dp)
            }
            if (shareApps.isNotEmpty()) {
                ShareRow(shareApps) { app ->
                    // an app that was removed or won't take the picture: Android's own list instead
                    runCatching { vm.shareIntent(app)?.let(context::startActivity) }
                        .onFailure { vm.shareIntent()?.let(context::startActivity) }
                }
            }
            if (others.isNotEmpty()) {
                Text(
                    if (t.modelStudio) "Try your new Model in a look" else "Same photo, new style",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(others, key = { it.id }) { o ->
                        Column(
                            Modifier
                                .width(80.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(role = Role.Button) {
                                    if (t.modelStudio && after != null) vm.setMyModel(after)
                                    onTryStyle(o.id)
                                }
                                .semantics(mergeDescendants = true) { contentDescription = "Try ${o.name}" },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(76.dp)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(o.color),
                            ) { StyleCover(o, Modifier.fillMaxSize()) }
                            Text(
                                o.name,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = MColors.Muted,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        if (reporting) {
            ReportDialog(
                onDismiss = { reporting = false },
                onSend = { reason, note ->
                    reporting = false
                    vm.reportCurrent(reason, note) { ok ->
                        Toast.makeText(
                            context,
                            if (ok) "Thanks. We'll review this image." else "Couldn't send the report. Try again.",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
            )
        }
    }
}

/** Over the picture: "Make it a GIF", then once there is one, a choice of which of the two to see, save and share. */
@Composable
private fun GifSwitch(
    made: Boolean,
    making: Boolean,
    on: Boolean,
    onMake: () -> Unit,
    onSwitch: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!made) {
        Surface(onClick = onMake, enabled = !making, shape = RoundedCornerShape(50), color = MColors.Scrim, contentColor = MColors.White, modifier = modifier.height(44.dp)) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (making) {
                    CircularProgressIndicator(color = MColors.Brand, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                } else {
                    Icon(RIcons.Sparkles, null, tint = MColors.Brand, modifier = Modifier.size(18.dp))
                }
                Text(if (making) "Making your GIF…" else "Make it a GIF", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        return
    }
    Row(modifier.height(44.dp).background(MColors.Scrim, RoundedCornerShape(50)).padding(4.dp).selectableGroup()) {
        listOf("Photo" to false, "GIF" to true).forEach { (label, gif) ->
            Box(
                Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (on == gif) MColors.Brand else Color.Transparent)
                    .selectable(selected = on == gif, role = Role.RadioButton, onClick = { onSwitch(gif) })
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (on == gif) MColors.OnBrand else MColors.White) }
        }
    }
}

/** One tap to each app on this phone that takes pictures; the Share button above has the rest. */
@Composable
private fun ShareRow(apps: List<ShareApp>, onShare: (ShareApp) -> Unit) {
    val context = LocalContext.current
    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp)) {
        items(apps, key = { it.packageName }) { app ->
            val icon = remember(app.packageName) { appIcon(context, app.packageName) }
            Column(
                Modifier
                    .width(76.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(onClickLabel = "Share to ${app.label}", role = Role.Button) { onShare(app) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                icon?.let { Image(it, null, Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))) }
                Text(app.label, fontSize = 12.sp, color = MColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * The result over the original photo, with a line to drag between them. It opens on the photo and wipes
 * to the result. Until the original has loaded (or if it's gone) it's just the result.
 */
@Composable
private fun CompareSlider(before: Bitmap?, after: Bitmap, description: String, modifier: Modifier = Modifier) {
    val afterPainter = remember(after) { BitmapPainter(after.asImageBitmap()) }
    if (before == null) {
        Image(afterPainter, description, modifier, contentScale = ContentScale.Crop)
        return
    }
    val beforePainter = remember(before) { BitmapPainter(before.asImageBitmap()) }
    val split = rememberSaveable { mutableFloatStateOf(1f) }
    var opened by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!opened) {
            animate(1f, SPLIT_MIN, animationSpec = tween(900, delayMillis = 350)) { v, _ -> if (!opened) split.floatValue = v }
            opened = true
        }
    }
    SplitSlider(beforePainter, afterPainter, split, "$description. Slide to compare with your photo", modifier) { opened = true }
}

private val REPORT_REASONS = listOf(
    "sexual" to "Sexual or nude",
    "violent" to "Violent or gory",
    "hateful" to "Hateful or harassing",
    "illegal" to "Illegal, or misuses someone's likeness",
    "other" to "Something else",
)

/** Report a generated image (Google Play's AI-Generated Content policy): a reason and an optional note. */
@Composable
private fun ReportDialog(onDismiss: () -> Unit, onSend: (reason: String, note: String) -> Unit) {
    var reason by rememberSaveable { mutableStateOf<String?>(null) }
    var note by rememberSaveable { mutableStateOf("") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Report this image") },
        text = {
            Column(Modifier.selectableGroup()) {
                Text("What's wrong with it?", fontSize = 14.sp, color = MColors.Muted)
                REPORT_REASONS.forEach { (value, label) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = reason == value, role = Role.RadioButton, onClick = { reason = value })
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.RadioButton(selected = reason == value, onClick = null)
                        Text(label, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
                    }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(1000) },
                    placeholder = { Text("Add details (optional)", fontSize = 14.sp) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    minLines = 2,
                    maxLines = 4,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { reason?.let { onSend(it, note) } }, enabled = reason != null) {
                Text("Send report", color = if (reason != null) MColors.Error else MColors.Muted)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = MColors.Brand) }
        },
        containerColor = MColors.Raised,
    )
}
