package com.appjs.restyle.ui.components

import android.graphics.ImageDecoder
import android.graphics.SurfaceTexture
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import android.widget.ImageView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.appjs.restyle.ui.theme.RIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The GIF at [path], playing for as long as it's on screen. Without a [description] screen readers skip it. */
@Composable
fun GifPicture(path: String, description: String?, modifier: Modifier = Modifier) {
    var gif by remember(path) { mutableStateOf<Drawable?>(null) }
    LaunchedEffect(path) {
        gif = withContext(Dispatchers.IO) { runCatching { ImageDecoder.decodeDrawable(ImageDecoder.createSource(File(path))) }.getOrNull() }
    }
    DisposableEffect(gif) {
        val moving = gif as? AnimatedImageDrawable
        moving?.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
        moving?.start()
        onDispose { moving?.stop() }
    }
    AndroidView(
        factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.CENTER_CROP } },
        update = { it.setImageDrawable(gif) },
        modifier = if (description == null) modifier.clearAndSetSemantics {} else modifier.semantics { contentDescription = description },
    )
}

/**
 * The video at [path], over and over, stretched to this box (give it the video's own shape). It starts silent; one
 * that has sound gets a button for it. See-through until its first frame is ready, so a still can go underneath.
 */
@Composable
fun LoopingVideo(path: String, description: String, modifier: Modifier = Modifier) {
    var player by remember(path) { mutableStateOf<MediaPlayer?>(null) } // once it's ready to play
    var hasSound by remember(path) { mutableStateOf(false) }
    var sound by remember(path) { mutableStateOf(false) }
    LifecycleResumeEffect(player) {
        player?.start()
        onPauseOrDispose { runCatching { player?.pause() } } // it may be released already
    }
    LaunchedEffect(player, sound) {
        val volume = if (sound) 1f else 0f
        runCatching { player?.setVolume(volume, volume) }
    }
    Box(modifier) {
        AndroidView(
            factory = { context ->
                TextureView(context).apply {
                    isOpaque = false
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        private var opened: MediaPlayer? = null
                        private var surface: Surface? = null

                        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                            val output = Surface(texture).also { surface = it }
                            opened = MediaPlayer().also { mp ->
                                runCatching {
                                    mp.setDataSource(path)
                                    mp.setSurface(output)
                                    mp.isLooping = true
                                    mp.setVolume(0f, 0f)
                                    mp.setOnPreparedListener { ready ->
                                        hasSound = ready.trackInfo.any { it.trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO }
                                        player = ready
                                    }
                                    mp.prepareAsync()
                                } // a file it can't open leaves the still showing
                            }
                        }

                        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                            player = null
                            opened?.release()
                            opened = null
                            surface?.release()
                            return true
                        }

                        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
                        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                    }
                }
            },
            modifier = Modifier.fillMaxSize().semantics { contentDescription = description },
        )
        if (hasSound) {
            RoundButton(
                if (sound) RIcons.SoundOn else RIcons.SoundOff,
                if (sound) "Turn sound off" else "Turn sound on",
                { sound = !sound },
                Modifier.align(Alignment.BottomEnd).padding(16.dp),
                onPhoto = true,
            )
        }
    }
}
