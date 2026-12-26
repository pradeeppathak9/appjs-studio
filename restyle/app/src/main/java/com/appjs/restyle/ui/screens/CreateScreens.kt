package com.appjs.restyle.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.appjs.restyle.AppViewModel
import com.appjs.restyle.data.OutputRatio
import com.appjs.restyle.data.PhotoSlot
import com.appjs.restyle.data.ShareApp
import com.appjs.restyle.data.ShareApps
import com.appjs.restyle.data.StyleOption
import com.appjs.restyle.data.StyleTemplate
import com.appjs.restyle.data.Templates
import com.appjs.restyle.data.creditsLabel
import com.appjs.restyle.ui.components.BeforeInset
import com.appjs.restyle.ui.components.GifPicture
import com.appjs.restyle.ui.components.LoopingVideo
import com.appjs.restyle.ui.components.PhotoShade
import com.appjs.restyle.ui.components.PrimaryButton
import com.appjs.restyle.ui.components.RoundButton
import com.appjs.restyle.ui.components.SPLIT_MIN
import com.appjs.restyle.ui.components.SecondaryButton
import com.appjs.restyle.ui.components.SplitSlider
import com.appjs.restyle.ui.components.StyleCover
import com.appjs.restyle.ui.components.StylePreview
import com.appjs.restyle.ui.theme.RColors
import com.appjs.restyle.ui.theme.RIcons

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
    var pendingCameraUri by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSlot by rememberSaveable { mutableIntStateOf(0) } // the slot the gallery or camera is open for
    var choosing by rememberSaveable { mutableStateOf<Int?>(null) } // the slot tapped in a style with several
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.clearError() } // not another screen's error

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

    Box(Modifier.fillMaxSize().background(RColors.Background)) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            // ---- the photo, or where to get one
            Box(Modifier.fillMaxWidth().weight(1f)) {
                val photo = if (single) vm.photo(0) else null
                if (!single) {
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)).background(t.color)) {
                        PreviewWithPicker(t, roomFrom = 470.dp) {
                            PhotoSlots(
                                t.slots,
                                vm::photo,
                                onTap = { if (!vm.generating) choosing = it },
                                Modifier.fillMaxWidth().background(PhotoShade).padding(top = 64.dp, bottom = 20.dp),
                            )
                        }
                    }
                } else if (photo == null && t.coverUrl != null) {
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp))) {
                        PreviewWithPicker(t, roomFrom = 410.dp) {
                            AddPhoto(
                                openCamera,
                                openGallery,
                                Modifier.fillMaxWidth().background(PhotoShade).padding(top = 64.dp, start = 20.dp, end = 20.dp, bottom = 20.dp),
                            )
                        }
                    }
                } else if (photo == null) {
                    AddPhoto(
                        openCamera,
                        openGallery,
                        Modifier.fillMaxSize().statusBarsPadding().padding(top = 60.dp, start = 20.dp, end = 20.dp, bottom = 4.dp).dashedBorder().padding(20.dp),
                    )
                } else {
                    Image(
                        remember(photo) { photo.asImageBitmap() },
                        contentDescription = "Your photo",
                        contentScale = ContentScale.Crop,
                        alignment = BiasAlignment(0f, -0.4f),
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)),
                    )
                }
                if (photo != null || t.coverUrl != null || !single) StatusBarShade()
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    RoundButton(RIcons.ArrowBack, "Back to styles", onBack, onPhoto = photo != null || t.coverUrl != null || !single)
                    if (photo != null) {
                        Surface(
                            onClick = { vm.clearPhoto(0) },
                            enabled = !vm.generating,
                            shape = RoundedCornerShape(50),
                            color = RColors.Scrim,
                            contentColor = RColors.Ink,
                            modifier = Modifier.height(44.dp),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(RIcons.Camera, null, modifier = Modifier.size(18.dp))
                                Text("Change photo", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            // ---- style, its options and size: scrolls when there's a lot, so the picture and the button stay in view
            val share = if (t.options.isEmpty()) 0.42f else 0.5f // room for about two options before it scrolls
            Column(
                Modifier
                    .widthIn(max = 600.dp)
                    .heightIn(max = (LocalConfiguration.current.screenHeightDp * share).dp)
                    .verticalScroll(rememberScrollState())
                    .padding(top = 20.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(t.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).alignByBaseline())
                    Text(t.category, fontSize = 14.sp, color = RColors.Muted, modifier = Modifier.alignByBaseline())
                }
                StyleStrip(selectedId = t.id, onPick = vm::selectTemplate)
                t.options.forEach { o -> OptionPicker(o, vm.option(o)) { vm.setOption(o, it) } }
                if (!t.video) RatioPicker(vm.ratio, { vm.ratio = it }, Modifier.padding(horizontal = 20.dp))
            }

            // ---- the button
            Box(Modifier.widthIn(max = 600.dp).navigationBarsPadding().imePadding().padding(bottom = 16.dp)) {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    vm.error?.let { Text(it, fontSize = 13.sp, lineHeight = 18.sp, color = RColors.Error) }
                    if (vm.canAfford) {
                        PrimaryButton(
                            text = "${if (t.video) "Create video" else "Create"} · ${creditsLabel(t.credits)}",
                            onClick = { vm.generate(onGenerated) },
                            enabled = vm.photosReady,
                        )
                    } else {
                        PrimaryButton(
                            text = if (vm.hasPlan && vm.topUpOffer != null) "Top up coins" else "Subscribe to create",
                            onClick = onGetCredits,
                        )
                    }
                    Text(
                        if (vm.canAfford) {
                            "You have ${creditsLabel(vm.credits)}"
                        } else {
                            "This style takes ${creditsLabel(t.credits)}. You have ${vm.credits}."
                        },
                        fontSize = 13.sp,
                        color = RColors.Muted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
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
        if (vm.generating) GeneratingOverlay(t.name, t.video)
    }
}

/**
 * The style's preview with [picker], the place to add photos, along the bottom. A style whose two pictures
 * don't line up has its before photo small over the cover: above the picker on the left, or, when the
 * preview is lower than [roomFrom] (a style with options, a short phone), at the top across from Back.
 */
@Composable
private fun PreviewWithPicker(t: StyleTemplate, roomFrom: Dp, picker: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val roomy = maxHeight >= roomFrom
        StylePreview(t, Modifier.fillMaxSize())
        Column(Modifier.align(Alignment.BottomCenter), verticalArrangement = Arrangement.spacedBy((-48).dp)) {
            if (!t.samePose && roomy) BeforeInset(t, 104.dp, Modifier.zIndex(1f).padding(start = 20.dp))
            picker()
        }
        if (!t.samePose && !roomy) {
            BeforeInset(t, 72.dp, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp))
        }
    }
}

@Composable
private fun AddPhoto(onCamera: () -> Unit, onGallery: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Add your photo", style = MaterialTheme.typography.titleLarge)
        Text(
            "A clear, well-lit photo of a face or scene works best.",
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = RColors.Muted,
            textAlign = TextAlign.Center,
        )
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Camera", onCamera, icon = RIcons.Camera, height = 48.dp)
            SecondaryButton("Gallery", onGallery, icon = RIcons.Image, height = 48.dp)
        }
    }
}

/** One tile per photo the style takes, each with its label; tapping one asks where to get it. */
@Composable
private fun PhotoSlots(slots: List<PhotoSlot>, photo: (Int) -> Bitmap?, onTap: (Int) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Add your photos", style = MaterialTheme.typography.titleLarge)
        LazyRow(
            Modifier.fillMaxWidth(),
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
                        Modifier.size(width = 108.dp, height = 120.dp).clip(shape).background(RColors.Surface).border(1.5.dp, if (picture == null) RColors.BorderStrong else RColors.Brand, shape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (picture == null) {
                            Icon(RIcons.Plus, null, tint = RColors.Ink, modifier = Modifier.size(28.dp))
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
                        Text(if (slots[i].required) "Needed" else "Optional", fontSize = 12.sp, color = RColors.Muted)
                    }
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
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = RColors.Surface) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Text("A clear, well-lit photo of a face works best.", fontSize = 14.sp, color = RColors.Muted)
            SecondaryButton("Camera", onCamera, Modifier.fillMaxWidth(), icon = RIcons.Camera)
            SecondaryButton("Gallery", onGallery, Modifier.fillMaxWidth(), icon = RIcons.Image)
            if (hasPhoto) TextButton(onClick = onRemove, Modifier.fillMaxWidth()) { Text("Remove photo", color = RColors.Error) }
        }
    }
}

/** One of the style's options: a row of choices, or a text field when it has none. */
@Composable
private fun OptionPicker(option: StyleOption, value: String, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(option.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp))
        if (option.choices.isEmpty()) {
            OutlinedTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).semantics { contentDescription = option.label },
            )
        } else {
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
                            .background(if (on) RColors.Ink else Color.Transparent)
                            .border(1.dp, if (on) RColors.Ink else RColors.Border, RoundedCornerShape(50))
                            .selectable(selected = on, role = Role.RadioButton, onClick = { onChange(choice) })
                            .padding(horizontal = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(choice, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (on) RColors.OnBrand else RColors.Ink)
                    }
                }
            }
        }
    }
}

/** Keeps the white clock and status icons readable over a picture at the top of the screen. */
@Composable
internal fun StatusBarShade() {
    Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(RColors.Scrim, Color.Transparent))).statusBarsPadding().height(24.dp))
}

private fun Modifier.dashedBorder() = drawBehind {
    drawRoundRect(
        color = RColors.BorderStrong,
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
                        .border(3.dp, if (on) RColors.Brand else Color.Transparent, RoundedCornerShape(22.dp))
                        .padding(6.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(t.color),
                ) { StyleCover(t, Modifier.fillMaxSize()) }
                Text(
                    t.name,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (on) RColors.Ink else RColors.Muted,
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
private fun RatioPicker(ratio: OutputRatio, onPick: (OutputRatio) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().background(RColors.Surface, RoundedCornerShape(20.dp)).padding(4.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        OutputRatio.entries.forEach { r ->
            val on = ratio == r
            val c = if (on) RColors.Ink else RColors.Muted
            Row(
                Modifier
                    .weight(1f)
                    .height(50.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (on) RColors.Selected else Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onPick(r) })
                    .semantics { contentDescription = "${r.hint}, ${r.label}" },
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // the shape itself, 18dp tall at most
                val h = if (r.h > r.w) 18f else 14f
                Box(Modifier.size((h * r.w / r.h).dp, h.dp).border(2.dp, c, RoundedCornerShape(3.dp)))
                Text(r.hint, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c)
            }
        }
    }
}

@Composable
private fun GeneratingOverlay(styleName: String, video: Boolean) {
    Box(
        Modifier
            .fillMaxSize()
            .background(RColors.Background.copy(alpha = 0.92f))
            .then(Modifier.clickableNoRipple()),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            CircularProgressIndicator(color = RColors.Brand, strokeWidth = 3.dp, modifier = Modifier.size(48.dp))
            Text("Applying $styleName…", style = MaterialTheme.typography.titleLarge)
            Text(if (video) "A video takes a few minutes. Keep the app open." else "This usually takes a few seconds.", fontSize = 14.sp, color = RColors.Muted)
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
    val others = Templates.all.filter { it.id != t.id }
    // looked up again on coming back, in case one was installed or removed
    var shareApps by remember { mutableStateOf(emptyList<ShareApp>()) }
    LifecycleResumeEffect(Unit) {
        shareApps = ShareApps.find(context)
        onPauseOrDispose {}
    }

    Column(
        Modifier.fillMaxSize().background(RColors.Background),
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
                    CircularProgressIndicator(color = RColors.Brand, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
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
                Text("${creditsLabel(vm.credits)} left", fontSize = 14.sp, color = RColors.Muted)
            }
            Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(
                    "Share",
                    onClick = { vm.shareIntent()?.let(context::startActivity) },
                    icon = RIcons.Share,
                    modifier = Modifier.weight(1f),
                )
                RoundButton(
                    RIcons.Download,
                    if (saving) "Saving" else "Save to phone",
                    onClick = {
                        saving = true
                        vm.saveCurrent { ok ->
                            saving = false
                            Toast.makeText(
                                context,
                                if (!ok) "Couldn't save it" else if (c.videoPath != null) "Saved to Movies/Rangpix" else "Saved to Pictures/Rangpix",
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
                Text("Same photo, new style", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp))
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(others, key = { it.id }) { o ->
                        Surface(
                            onClick = { onTryStyle(o.id) },
                            shape = RoundedCornerShape(20.dp),
                            color = o.color,
                            modifier = Modifier.size(76.dp).semantics { contentDescription = "Try ${o.name}" },
                        ) { StyleCover(o, Modifier.fillMaxSize()) }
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
        Surface(onClick = onMake, enabled = !making, shape = RoundedCornerShape(50), color = RColors.Scrim, contentColor = RColors.Ink, modifier = modifier.height(44.dp)) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (making) {
                    CircularProgressIndicator(color = RColors.Brand, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                } else {
                    Icon(RIcons.Sparkles, null, tint = RColors.Brand, modifier = Modifier.size(18.dp))
                }
                Text(if (making) "Making your GIF…" else "Make it a GIF", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        return
    }
    Row(modifier.height(44.dp).background(RColors.Scrim, RoundedCornerShape(50)).padding(4.dp).selectableGroup()) {
        listOf("Photo" to false, "GIF" to true).forEach { (label, gif) ->
            Box(
                Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (on == gif) RColors.Brand else Color.Transparent)
                    .selectable(selected = on == gif, role = Role.RadioButton, onClick = { onSwitch(gif) })
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (on == gif) RColors.OnBrand else RColors.Ink) }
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
                Text(app.label, fontSize = 12.sp, color = RColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                Text("What's wrong with it?", fontSize = 14.sp, color = RColors.Muted)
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
                Text("Send report", color = if (reason != null) RColors.Error else RColors.Muted)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = RColors.Brand) }
        },
        containerColor = RColors.Raised,
    )
}
