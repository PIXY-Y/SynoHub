package com.synohub.feature.photos

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import com.synohub.core.dsm.AppLocale
import com.synohub.core.dsm.bi
import com.synohub.core.player.CinemaMediaItem
import com.synohub.core.player.CinemaVideoPlayerDialog
import okhttp3.Call

@Composable
internal fun NativePhotoVideoPlayer(
    item: PhotoItem,
    baseUrl: String,
    viewModel: PhotosViewModel,
    controlsVisible: Boolean = true
) {
    val isEnglish by AppLocale.isEnglishFlow.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var play by remember(item.id, item.space, item.albumId, baseUrl) { mutableStateOf(false) }

    val openExternal: () -> Unit = remember(item, baseUrl, viewModel, context) {
        {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(viewModel.originalUrl(item, baseUrl)), "video/*")
            }
            context.startActivity(Intent.createChooser(intent, bi("选择外部播放器", "Open in External Player")))
        }
    }

    if (play) {
        val url = viewModel.originalUrl(item, baseUrl)
        val mediaItem = remember(item.id, url, baseUrl) {
            CinemaMediaItem(
                id = "photo:${item.space.name}:${item.id}",
                title = item.filename,
                streamUrl = url,
                downloadAction = { viewModel.downloadItem(item, baseUrl) },
                externalOpenAction = openExternal
            )
        }
        CinemaVideoPlayerDialog(
            playlist = listOf(mediaItem),
            initialIndex = 0,
            dsmClient = viewModel.repository.client,
            baseUrl = baseUrl,
            onDismiss = { play = false }
        )
    } else {
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(140))
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = { play = true },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = Color(0xCC161616),
                        contentColor = Color.White
                    ),
                    border = BorderStroke(1.dp, Color(0x4DFFFFFF))
                ) {
                    Icon(Icons.Outlined.PlayCircle, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(bi("播放视频", "Play Video"))
                }
                Surface(
                    shape = CircleShape,
                    color = Color(0xCC161616),
                    border = BorderStroke(1.dp, Color(0x4DFFFFFF))
                ) {
                    IconButton(onClick = openExternal) {
                        Icon(
                            Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = bi("外部播放器打开", "Open Externally"),
                            tint = Color.White
                        )
                    }
                }
            }
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun NativeVideoSurface(url: String, calls: Call.Factory) {
    val context = LocalContext.current.applicationContext
    var position by remember(url) { mutableLongStateOf(0L) }
    var resume by remember(url) { mutableStateOf(true) }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var error by remember(url) { mutableStateOf<String?>(null) }
    LifecycleStartEffect(url, calls) {
        val source = ProgressiveMediaSource.Factory(OkHttpDataSource.Factory(calls))
            .createMediaSource(MediaItem.fromUri(url))
        val active = ExoPlayer.Builder(context).build().apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
            addListener(object : Player.Listener {
                override fun onPlayerError(e: PlaybackException) { error = bi("视频播放失败（${e.errorCodeName}）", "Video playback failed (${e.errorCodeName})") }
            })
            setMediaSource(source, position)
            playWhenReady = resume
            prepare()
        }
        error = null
        player = active
        onStopOrDispose {
            position = active.currentPosition
            resume = active.playWhenReady
            player = null
            active.release()
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { PlayerView(it).apply { setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING) } },
            modifier = Modifier.fillMaxSize(),
            onRelease = { it.player = null },
            update = { it.player = player }
        )
        error?.let { Text(it, color = Color.White, modifier = Modifier.padding(16.dp)) }
    }
}
