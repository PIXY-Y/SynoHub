package com.synohub.feature.photos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import okhttp3.Call

@Composable
internal fun NativePhotoVideoPlayer(item: PhotoItem, baseUrl: String, viewModel: PhotosViewModel) {
    val url = viewModel.originalUrl(item, baseUrl)
    var play by remember(url) { mutableStateOf(false) }
    if (play) {
        val calls = remember(viewModel) { viewModel.repository.client.mediaCallFactory() }
        key(url) { NativeVideoSurface(url, calls) }
    } else Button(onClick = { play = true }) {
        Icon(Icons.Outlined.PlayCircle, null)
        Spacer(Modifier.width(6.dp))
        Text("播放视频")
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
                override fun onPlayerError(e: PlaybackException) { error = "视频播放失败（${e.errorCodeName}）" }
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
