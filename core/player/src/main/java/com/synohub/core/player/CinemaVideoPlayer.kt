package com.synohub.core.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.BrightnessHigh
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import com.synohub.core.dsm.AppLocale
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.bi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs

data class CinemaMediaItem(
    val id: String,
    val title: String,
    val streamUrl: String,
    val nasFolderPath: String? = null,
    val downloadAction: (() -> Unit)? = null,
    val externalOpenAction: (() -> Unit)? = null
)

@OptIn(UnstableApi::class)
private enum class VideoScaleMode(val resizeMode: Int, val labelZh: String, val labelEn: String) {
    FIT(AspectRatioFrameLayout.RESIZE_MODE_FIT, "适应", "Fit"),
    FILL(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, "填充", "Fill"),
    STRETCH(AspectRatioFrameLayout.RESIZE_MODE_FILL, "拉伸", "Stretch");

    fun next(): VideoScaleMode = entries[(ordinal + 1) % entries.size]
    fun displayLabel(): String = bi(labelZh, labelEn)
}

private enum class SubtitleTextSize(val fraction: Float, val labelZh: String, val labelEn: String) {
    SMALL(0.044f, "小", "S"),
    MEDIUM(0.056f, "标准", "M"),
    LARGE(0.072f, "大", "L");

    fun displayLabel(): String = bi(labelZh, labelEn)
}

private enum class PlayerPanel {
    NONE, SPEED, SUBTITLE, PLAYLIST
}

private enum class DragGestureAxis {
    NONE, SEEK, BRIGHTNESS, VOLUME
}

private data class MountedExternalSubtitle(
    val sourcePath: String,
    val displayName: String,
    val mimeType: String,
    val extension: String,
    val utf8Text: String,
    val cacheFile: File
)

private data class EmbeddedTrackChoice(
    val groupIndex: Int,
    val trackIndex: Int,
    private val rawLabel: String,
    private val audio: Boolean,
    private val number: Int,
    val selected: Boolean
) {
    val label get() = rawLabel.ifBlank { if (audio) bi("音轨 $number", "Audio $number") else bi("字幕轨 $number", "Subtitle $number") }
}

private val SPEED_OPTIONS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f)

@OptIn(UnstableApi::class)
@Composable
fun CinemaVideoPlayerDialog(
    playlist: List<CinemaMediaItem>,
    initialIndex: Int = 0,
    dsmClient: DsmClient,
    baseUrl: String,
    onDismiss: () -> Unit
) {
    if (playlist.isEmpty()) {
        onDismiss()
        return
    }
    val isEnglish by AppLocale.isEnglishFlow.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val appContext = context.applicationContext
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(appContext) {
        appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    val progressStore = remember(appContext) { PlaybackProgressStore(appContext) }
    val subtitleRepo = remember(dsmClient) { NasSubtitleRepository(dsmClient) }
    val scope = rememberCoroutineScope()

    var activeIndex by remember(playlist) {
        mutableIntStateOf(initialIndex.coerceIn(0, playlist.lastIndex))
    }
    val currentItem = playlist[activeIndex]

    var isLandscape by remember { mutableStateOf(false) }
    var isLocked by remember { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(true) }
    var activePanel by remember { mutableStateOf(PlayerPanel.NONE) }
    var showNasBrowser by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var currentPosMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var bufferedPosMs by remember { mutableLongStateOf(0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPosMs by remember { mutableLongStateOf(0L) }

    var scaleMode by remember { mutableStateOf(VideoScaleMode.FIT) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var isLongPressSpeed by remember { mutableStateOf(false) }
    var subSize by remember { mutableStateOf(SubtitleTextSize.MEDIUM) }
    var subOffsetMs by remember { mutableLongStateOf(0L) }

    var mountedSub by remember { mutableStateOf<MountedExternalSubtitle?>(null) }
    var siblingSubs by remember { mutableStateOf<List<NasSubtitleEntry>>(emptyList()) }
    var audioTracks by remember { mutableStateOf<List<EmbeddedTrackChoice>>(emptyList()) }
    var embeddedSubTracks by remember { mutableStateOf<List<EmbeddedTrackChoice>>(emptyList()) }
    var isSubLoading by remember { mutableStateOf(false) }
    var subtitleStatusNotice by remember { mutableStateOf<String?>(null) }
    var resumePromptPosMs by remember { mutableStateOf<Long?>(null) }

    var doubleTapHint by remember { mutableStateOf<String?>(null) }
    var dragAxis by remember { mutableStateOf(DragGestureAxis.NONE) }
    var dragHudText by remember { mutableStateOf<String?>(null) }

    val exoPlayer = remember(appContext, dsmClient) {
        val httpFactory = OkHttpDataSource.Factory(dsmClient.mediaCallFactory())
        val dataSourceFactory = DefaultDataSource.Factory(appContext, httpFactory)
        ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
            .apply {
                setAudioAttributes(AudioAttributes.DEFAULT, true)
                setHandleAudioBecomingNoisy(true)
            }
    }

    var lastLoadedMediaId by remember { mutableStateOf<String?>(null) }
    var lastLoadedSubKey by remember { mutableStateOf<String?>(null) }

    fun saveCurrentProgress() {
        val pos = exoPlayer.currentPosition
        val dur = exoPlayer.duration
        if (dur > 0L) {
            progressStore.savePosition(currentItem.id, pos, dur)
        }
    }

    fun closePlayer() {
        saveCurrentProgress()
        onDismiss()
    }

    fun mountSubtitleContent(
        sourcePath: String,
        fileName: String,
        rawBytes: ByteArray,
        offsetMs: Long = 0L,
        autoNotice: Boolean = false
    ) {
        val mime = subtitleMimeType(fileName)
        if (mime == null) {
            subtitleStatusNotice = bi("不支持的字幕格式：$fileName", "Unsupported subtitle: $fileName")
            return
        }
        val text = decodeSubtitleText(rawBytes)
        if (text.isBlank()) {
            subtitleStatusNotice = bi("字幕文件内容为空", "Subtitle file is empty")
            return
        }
        val ext = fileName.substringAfterLast('.', "srt").lowercase(Locale.ROOT)
        val cacheFile = writeSubtitleCacheFile(appContext.cacheDir, fileName, text, offsetMs)
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()
        mountedSub = MountedExternalSubtitle(
            sourcePath = sourcePath,
            displayName = fileName,
            mimeType = mime,
            extension = ext,
            utf8Text = text,
            cacheFile = cacheFile
        )
        subOffsetMs = offsetMs
        subtitleStatusNotice = if (autoNotice) {
            bi("已自动挂载字幕：$fileName", "Auto-loaded subtitle: $fileName")
        } else {
            bi("已挂载字幕：$fileName", "Mounted subtitle: $fileName")
        }
    }

    fun shiftExternalSubtitle(deltaMs: Long) {
        val current = mountedSub ?: return
        val nextOffset = if (deltaMs == 0L) 0L else (subOffsetMs + deltaMs).coerceIn(-60_000L, 60_000L)
        if (nextOffset == subOffsetMs) return
        val updatedFile = writeSubtitleCacheFile(appContext.cacheDir, current.displayName, current.utf8Text, nextOffset)
        mountedSub = current.copy(cacheFile = updatedFile)
        subOffsetMs = nextOffset
    }

    fun mountNasSubtitle(entry: NasSubtitleEntry, autoNotice: Boolean = false) {
        scope.launch {
            isSubLoading = true
            try {
                val bytes = withContext(Dispatchers.IO) {
                    subtitleRepo.downloadSubtitleBytes(entry.path, baseUrl)
                }
                mountSubtitleContent(entry.path, entry.name, bytes, offsetMs = 0L, autoNotice = autoNotice)
            } catch (e: Exception) {
                subtitleStatusNotice = bi("字幕加载失败：", "Subtitle load failed: ") + (e.message ?: "")
            } finally {
                isSubLoading = false
            }
        }
    }

    val localSubtitleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isSubLoading = true
            try {
                val (name, bytes) = withContext(Dispatchers.IO) {
                    val fileName = resolveDocumentName(appContext, uri)
                    val data = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error(bi("无法读取字幕文件", "Unable to read subtitle file"))
                    fileName to data
                }
                mountSubtitleContent(uri.toString(), name, bytes, offsetMs = 0L)
            } catch (e: Exception) {
                subtitleStatusNotice = bi("字幕加载失败：", "Subtitle load failed: ") + (e.message ?: "")
            } finally {
                isSubLoading = false
            }
        }
    }

    fun selectEmbeddedTrack(type: Int, choice: EmbeddedTrackChoice) {
        val group = exoPlayer.currentTracks.groups.getOrNull(choice.groupIndex) ?: return
        if (type == C.TRACK_TYPE_TEXT) {
            mountedSub = null
        }
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(type, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, choice.trackIndex))
            .build()
    }

    fun disableSubtitles() {
        mountedSub = null
        subOffsetMs = 0L
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        subtitleStatusNotice = bi("已关闭字幕", "Subtitles off")
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    durationMs = exoPlayer.duration.coerceAtLeast(0L)
                } else if (playbackState == Player.STATE_ENDED) {
                    progressStore.clearPosition(currentItem.id)
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                audioTracks = extractTrackChoices(tracks, C.TRACK_TYPE_AUDIO, mountedSub?.displayName)
                embeddedSubTracks = extractTrackChoices(tracks, C.TRACK_TYPE_TEXT, mountedSub?.displayName)
            }

            override fun onPlayerError(error: PlaybackException) {
                playbackError = bi(
                    "视频播放失败（${error.errorCodeName}）",
                    "Playback failed (${error.errorCodeName})"
                )
                isBuffering = false
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            saveCurrentProgress()
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(currentItem.id) {
        if (lastLoadedMediaId != null && lastLoadedMediaId != currentItem.id) {
            val dur = exoPlayer.duration
            if (dur > 0L) {
                progressStore.savePosition(lastLoadedMediaId!!, exoPlayer.currentPosition, dur)
            }
        }
        lastLoadedMediaId = currentItem.id
        mountedSub = null
        subOffsetMs = 0L
        siblingSubs = emptyList()
        playbackError = null
        isBuffering = true
        lastLoadedSubKey = ""

        val savedPos = progressStore.getSavedPosition(currentItem.id)
        resumePromptPosMs = if (savedPos > 5_000L) savedPos else null
        exoPlayer.setMediaItem(buildCinemaMediaItem(currentItem, null), savedPos)
        exoPlayer.playWhenReady = true
        exoPlayer.prepare()

        val folder = currentItem.nasFolderPath
        if (!folder.isNullOrBlank()) {
            runCatching {
                withContext(Dispatchers.IO) { subtitleRepo.listFolder(folder) }
            }.onSuccess { entries ->
                val subs = entries.filter { !it.isDir && isSubtitleFileName(it.name) }
                siblingSubs = subs
                val autoMatch = findMatchingSubtitle(currentItem.title, subs)
                if (autoMatch != null && mountedSub == null) {
                    mountNasSubtitle(autoMatch, autoNotice = true)
                }
            }
        }
    }

    val subCacheKey = mountedSub?.cacheFile?.absolutePath.orEmpty()
    LaunchedEffect(currentItem.id, subCacheKey) {
        if (lastLoadedMediaId == currentItem.id && lastLoadedSubKey != null && lastLoadedSubKey != subCacheKey) {
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            val wasPlaying = exoPlayer.playWhenReady
            exoPlayer.setMediaItem(buildCinemaMediaItem(currentItem, mountedSub), pos)
            exoPlayer.prepare()
            exoPlayer.playWhenReady = wasPlaying
        }
        lastLoadedSubKey = subCacheKey
    }

    LaunchedEffect(playbackSpeed, isLongPressSpeed) {
        exoPlayer.setPlaybackSpeed(if (isLongPressSpeed) 2.0f else playbackSpeed)
    }

    LaunchedEffect(exoPlayer, currentItem.id) {
        while (true) {
            if (!isScrubbing) {
                currentPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            }
            durationMs = exoPlayer.duration.coerceAtLeast(0L)
            bufferedPosMs = exoPlayer.bufferedPosition.coerceAtLeast(0L)
            delay(400L)
        }
    }

    LaunchedEffect(showControls, isPlaying, activePanel, showNasBrowser, isLocked) {
        if (showControls && isPlaying && activePanel == PlayerPanel.NONE && !showNasBrowser && !isLocked) {
            delay(4000L)
            showControls = false
        }
    }

    LaunchedEffect(subtitleStatusNotice) {
        if (subtitleStatusNotice != null) {
            delay(2800L)
            subtitleStatusNotice = null
        }
    }

    LaunchedEffect(resumePromptPosMs) {
        if (resumePromptPosMs != null) {
            delay(4500L)
            resumePromptPosMs = null
        }
    }

    LaunchedEffect(doubleTapHint) {
        if (doubleTapHint != null) {
            delay(900L)
            doubleTapHint = null
        }
    }

    LaunchedEffect(isLandscape) {
        activity?.requestedOrientation = if (isLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    Dialog(
        onDismissRequest = ::closePlayer,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val dialogView = LocalView.current
        DisposableEffect(dialogView, activity) {
            val dialogWindow = (dialogView.parent as? DialogWindowProvider)?.window
            dialogWindow?.let { win ->
                win.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                win.setBackgroundDrawable(ColorDrawable(AndroidColor.BLACK))
                win.setDimAmount(0f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    win.attributes = win.attributes.apply {
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                hideSystemBars(win, dialogView)
            }
            onDispose {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                activity?.window?.let { win ->
                    val attrs = win.attributes
                    attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    win.attributes = attrs
                    showSystemBars(win, win.decorView)
                }
            }
        }

        DisposableEffect(isPlaying, dialogView) {
            dialogView.keepScreenOn = isPlaying
            onDispose { dialogView.keepScreenOn = false }
        }

        BackHandler {
            when {
                showNasBrowser -> showNasBrowser = false
                activePanel != PlayerPanel.NONE -> activePanel = PlayerPanel.NONE
                else -> closePlayer()
            }
        }

        var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }
        var dragStartPosMs by remember { mutableLongStateOf(0L) }
        var dragStartX by remember { mutableFloatStateOf(0f) }
        var dragAccumulatedX by remember { mutableFloatStateOf(0f) }
        var dragStartVolume by remember { mutableFloatStateOf(0f) }
        var dragStartBrightness by remember { mutableFloatStateOf(0.5f) }
        var dragVerticalAccum by remember { mutableFloatStateOf(0f) }

        Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .onSizeChanged { canvasSize = it }
            ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        setBackgroundColor(AndroidColor.BLACK)
                        subtitleView?.apply {
                            setApplyEmbeddedStyles(false)
                            setApplyEmbeddedFontSizes(false)
                            setStyle(
                                CaptionStyleCompat(
                                    AndroidColor.WHITE,
                                    AndroidColor.TRANSPARENT,
                                    AndroidColor.TRANSPARENT,
                                    CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                                    AndroidColor.BLACK,
                                    null
                                )
                            )
                            setBottomPaddingFraction(0.08f)
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = { it.player = null },
                update = { pv ->
                    pv.player = exoPlayer
                    pv.resizeMode = scaleMode.resizeMode
                    pv.subtitleView?.setFractionalTextSize(subSize.fraction)
                }
            )

            // Gesture Layer
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(isLocked) {
                        detectTapGestures(
                            onPress = {
                                if (isLocked) return@detectTapGestures
                                val longPressJob = scope.launch {
                                    delay(viewConfiguration.longPressTimeoutMillis)
                                    isLongPressSpeed = true
                                }
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    longPressJob.cancel()
                                    isLongPressSpeed = false
                                }
                            },
                            onTap = {
                                if (activePanel != PlayerPanel.NONE) {
                                    activePanel = PlayerPanel.NONE
                                } else {
                                    showControls = !showControls
                                }
                            },
                            onDoubleTap = { offset ->
                                if (isLocked) return@detectTapGestures
                                val w = canvasSize.width.toFloat().coerceAtLeast(1f)
                                when {
                                    offset.x < w * 0.30f -> {
                                        val next = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                                        exoPlayer.seekTo(next)
                                        doubleTapHint = "-10s"
                                    }
                                    offset.x > w * 0.70f -> {
                                        val maxDur = exoPlayer.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                                        val next = (exoPlayer.currentPosition + 10_000L).coerceAtMost(maxDur)
                                        exoPlayer.seekTo(next)
                                        doubleTapHint = "+10s"
                                    }
                                    else -> {
                                        if (exoPlayer.isPlaying) {
                                            exoPlayer.pause()
                                            doubleTapHint = bi("已暂停", "Paused")
                                        } else {
                                            exoPlayer.play()
                                            doubleTapHint = bi("继续播放", "Playing")
                                        }
                                    }
                                }
                            }
                        )
                    }
                    .pointerInput(isLocked, durationMs) {
                        if (isLocked) return@pointerInput
                        detectDragGestures(
                            onDragStart = { startOffset ->
                                isLongPressSpeed = false
                                dragStartX = startOffset.x
                                dragStartPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                                dragAccumulatedX = 0f
                                dragVerticalAccum = 0f
                                val curWin = activity?.window
                                val rawBright = curWin?.attributes?.screenBrightness ?: -1f
                                dragStartBrightness = if (rawBright in 0f..1f) rawBright else 0.5f
                                val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                dragStartVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol
                                dragAxis = DragGestureAxis.NONE
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val w = canvasSize.width.toFloat().coerceAtLeast(1f)
                                val h = canvasSize.height.toFloat().coerceAtLeast(1f)
                                if (dragAxis == DragGestureAxis.NONE) {
                                    dragAxis = when {
                                        abs(dragAmount.x) >= abs(dragAmount.y) -> DragGestureAxis.SEEK
                                        dragStartX < w * 0.5f -> DragGestureAxis.BRIGHTNESS
                                        else -> DragGestureAxis.VOLUME
                                    }
                                }
                                when (dragAxis) {
                                    DragGestureAxis.SEEK -> {
                                        if (durationMs > 0L) {
                                            isScrubbing = true
                                            dragAccumulatedX += dragAmount.x
                                            val deltaMs = ((dragAccumulatedX / w) * 90_000f).toLong()
                                            val target = (dragStartPosMs + deltaMs).coerceIn(0L, durationMs)
                                            scrubPosMs = target
                                            currentPosMs = target
                                            val sign = if (deltaMs >= 0) "+" else ""
                                            dragHudText = "${formatPlayerTime(target)} / ${formatPlayerTime(durationMs)} ($sign${deltaMs / 1000}s)"
                                        }
                                    }
                                    DragGestureAxis.BRIGHTNESS -> {
                                        dragVerticalAccum -= dragAmount.y
                                        val nextB = (dragStartBrightness + dragVerticalAccum / (h * 0.7f)).coerceIn(0.05f, 1.0f)
                                        activity?.window?.let { win ->
                                            val attrs = win.attributes
                                            attrs.screenBrightness = nextB
                                            win.attributes = attrs
                                        }
                                        dragHudText = bi("亮度", "Brightness") + " ${(nextB * 100).toInt()}%"
                                    }
                                    DragGestureAxis.VOLUME -> {
                                        dragVerticalAccum -= dragAmount.y
                                        val nextV = (dragStartVolume + dragVerticalAccum / (h * 0.7f)).coerceIn(0f, 1f)
                                        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (nextV * maxVol).toInt(), 0)
                                        dragHudText = bi("音量", "Volume") + " ${(nextV * 100).toInt()}%"
                                    }
                                    DragGestureAxis.NONE -> Unit
                                }
                            },
                            onDragEnd = {
                                if (dragAxis == DragGestureAxis.SEEK && isScrubbing) {
                                    exoPlayer.seekTo(scrubPosMs)
                                }
                                isScrubbing = false
                                dragAxis = DragGestureAxis.NONE
                                dragHudText = null
                            },
                            onDragCancel = {
                                isScrubbing = false
                                dragAxis = DragGestureAxis.NONE
                                dragHudText = null
                            }
                        )
                    }
            )

            // Long-press 2.0x indicator
            AnimatedVisibility(
                visible = isLongPressSpeed,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 18.dp)
            ) {
                HudPill(text = bi("2.0x 倍速播放中", "2.0x Speed"), icon = Icons.Outlined.Speed)
            }

            // Transient gesture HUD (seek / brightness / volume / double-tap)
            val centerBadgeText = dragHudText ?: doubleTapHint
            if (centerBadgeText != null) {
                val hudIcon = when (dragAxis) {
                    DragGestureAxis.BRIGHTNESS -> Icons.Outlined.BrightnessHigh
                    DragGestureAxis.VOLUME -> Icons.AutoMirrored.Outlined.VolumeUp
                    else -> null
                }
                Box(modifier = Modifier.align(Alignment.Center)) {
                    HudPill(text = centerBadgeText, icon = hudIcon)
                }
            }

            // Subtitle toast
            subtitleStatusNotice?.let { notice ->
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = if (showControls) 96.dp else 28.dp)
                ) {
                    HudPill(text = notice, icon = Icons.Outlined.Subtitles)
                }
            }

            // Resume progress toast
            resumePromptPosMs?.let { saved ->
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xD9161616),
                    border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .navigationBarsPadding()
                        .padding(start = 16.dp, bottom = if (showControls) 96.dp else 24.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            bi("已从 ${formatPlayerTime(saved)} 继续", "Resumed at ${formatPlayerTime(saved)}"),
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium
                        )
                        TextButton(
                            onClick = {
                                exoPlayer.seekTo(0L)
                                currentPosMs = 0L
                                progressStore.clearPosition(currentItem.id)
                                resumePromptPosMs = null
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                        ) {
                            Text(bi("从头播放", "Restart"), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            // Buffering & Error
            if (isBuffering && playbackError == null && dragHudText == null && doubleTapHint == null) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.align(Alignment.Center).size(36.dp)
                )
            }

            playbackError?.let { err ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xE6141414),
                    border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                    modifier = Modifier.align(Alignment.Center).padding(24.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(err, color = Color.White, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = {
                                    playbackError = null
                                    exoPlayer.prepare()
                                    exoPlayer.playWhenReady = true
                                },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                                border = BorderStroke(1.dp, Color(0x66FFFFFF))
                            ) {
                                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(bi("重试", "Retry"))
                            }
                            currentItem.externalOpenAction?.let { openExt ->
                                FilledTonalButton(onClick = openExt) {
                                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(bi("外部播放", "External"))
                                }
                            }
                        }
                    }
                }
            }

            // Locked floating unlock button
            if (isLocked && showControls) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xCC141414),
                    border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 18.dp)
                ) {
                    IconButton(onClick = { isLocked = false }) {
                        Icon(Icons.Outlined.Lock, contentDescription = bi("解锁屏幕", "Unlock"), tint = Color.White)
                    }
                }
            }

            // Controls Overlay
            AnimatedVisibility(
                visible = showControls && !isLocked,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(Modifier.fillMaxSize()) {
                    // Top Gradient Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)))
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = ::closePlayer) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = bi("退出播放", "Back"), tint = Color.White)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                            Text(
                                currentItem.title,
                                color = Color.White,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val subActiveLabel = mountedSub?.displayName
                                ?: embeddedSubTracks.firstOrNull { it.selected }?.label
                            if (subActiveLabel != null) {
                                Text(
                                    "CC · $subActiveLabel",
                                    color = Color(0xB3FFFFFF),
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        TextButton(
                            onClick = { scaleMode = scaleMode.next() },
                            colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) {
                            Icon(Icons.Outlined.AspectRatio, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(scaleMode.displayLabel(), style = MaterialTheme.typography.labelMedium)
                        }
                        IconButton(onClick = {
                            activePanel = if (activePanel == PlayerPanel.SUBTITLE) PlayerPanel.NONE else PlayerPanel.SUBTITLE
                        }) {
                            Icon(Icons.Outlined.Subtitles, contentDescription = bi("字幕与音轨", "Subtitles & Audio"), tint = Color.White)
                        }
                        if (playlist.size > 1 || currentItem.downloadAction != null || currentItem.externalOpenAction != null) {
                            Box {
                                IconButton(onClick = { showOverflowMenu = true }) {
                                    Icon(Icons.Outlined.MoreVert, contentDescription = bi("更多选项", "More"), tint = Color.White)
                                }
                                DropdownMenu(expanded = showOverflowMenu, onDismissRequest = { showOverflowMenu = false }) {
                                    if (playlist.size > 1) {
                                        DropdownMenuItem(
                                            text = { Text(bi("选集 / 播放列表 (${playlist.size})", "Playlist (${playlist.size})")) },
                                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.PlaylistPlay, contentDescription = null) },
                                            onClick = {
                                                showOverflowMenu = false
                                                activePanel = PlayerPanel.PLAYLIST
                                            }
                                        )
                                    }
                                    currentItem.downloadAction?.let { dl ->
                                        DropdownMenuItem(
                                            text = { Text(bi("下载到本地", "Download")) },
                                            leadingIcon = { Icon(Icons.Outlined.Download, contentDescription = null) },
                                            onClick = {
                                                showOverflowMenu = false
                                                dl()
                                            }
                                        )
                                    }
                                    currentItem.externalOpenAction?.let { ext ->
                                        DropdownMenuItem(
                                            text = { Text(bi("使用外部播放器打开", "Open Externally")) },
                                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null) },
                                            onClick = {
                                                showOverflowMenu = false
                                                exoPlayer.pause()
                                                ext()
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Left Lock Toggle
                    Surface(
                        shape = CircleShape,
                        color = Color(0x88141414),
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 16.dp)
                    ) {
                        IconButton(onClick = {
                            isLocked = true
                            activePanel = PlayerPanel.NONE
                        }) {
                            Icon(Icons.Outlined.LockOpen, contentDescription = bi("锁定屏幕", "Lock"), tint = Color.White)
                        }
                    }

                    // Center Transport Row (hidden when buffering/error overlays center)
                    if (!isBuffering && playbackError == null && dragHudText == null && doubleTapHint == null) {
                        Row(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalArrangement = Arrangement.spacedBy(28.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(shape = CircleShape, color = Color(0x88141414)) {
                                IconButton(
                                    onClick = {
                                        val next = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                                        exoPlayer.seekTo(next)
                                    },
                                    modifier = Modifier.size(46.dp)
                                ) {
                                    Icon(Icons.Outlined.Replay10, contentDescription = "-10s", tint = Color.White)
                                }
                            }
                            Surface(
                                shape = CircleShape,
                                color = Color(0xCC141414),
                                border = BorderStroke(1.dp, Color(0x4DFFFFFF))
                            ) {
                                IconButton(
                                    onClick = { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() },
                                    modifier = Modifier.size(62.dp)
                                ) {
                                    Icon(
                                        if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        contentDescription = if (isPlaying) bi("暂停", "Pause") else bi("播放", "Play"),
                                        tint = Color.White,
                                        modifier = Modifier.size(34.dp)
                                    )
                                }
                            }
                            Surface(shape = CircleShape, color = Color(0x88141414)) {
                                IconButton(
                                    onClick = {
                                        val maxDur = exoPlayer.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                                        val next = (exoPlayer.currentPosition + 10_000L).coerceAtMost(maxDur)
                                        exoPlayer.seekTo(next)
                                    },
                                    modifier = Modifier.size(46.dp)
                                ) {
                                    Icon(Icons.Outlined.Forward10, contentDescription = "+10s", tint = Color.White)
                                }
                            }
                        }
                    }

                    // Bottom Gradient Controller
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                            .navigationBarsPadding()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        val sliderMax = durationMs.coerceAtLeast(1L).toFloat()
                        val displayPos = if (isScrubbing) scrubPosMs else currentPosMs
                        val progressFraction = (displayPos.toFloat() / sliderMax).coerceIn(0f, 1f)
                        val bufferedFraction = (bufferedPosMs.toFloat() / sliderMax).coerceIn(0f, 1f)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                formatPlayerTime(displayPos),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.width(46.dp)
                            )
                            ThinPlayerSlider(
                                value = displayPos.coerceIn(0L, durationMs.coerceAtLeast(1L)).toFloat(),
                                maxValue = sliderMax,
                                progressFraction = progressFraction,
                                bufferedFraction = bufferedFraction,
                                onValueChange = { value ->
                                    isScrubbing = true
                                    scrubPosMs = value.toLong()
                                },
                                onValueChangeFinished = {
                                    exoPlayer.seekTo(scrubPosMs)
                                    currentPosMs = scrubPosMs
                                    isScrubbing = false
                                },
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                formatPlayerTime(durationMs),
                                color = Color(0xCCFFFFFF),
                                style = MaterialTheme.typography.labelSmall,
                                textAlign = TextAlign.End,
                                modifier = Modifier.width(46.dp)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (playlist.size > 1) {
                                IconButton(
                                    enabled = activeIndex > 0,
                                    onClick = { if (activeIndex > 0) activeIndex-- },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        Icons.Outlined.SkipPrevious,
                                        contentDescription = bi("上一集", "Previous"),
                                        tint = if (activeIndex > 0) Color.White else Color(0x4DFFFFFF)
                                    )
                                }
                                IconButton(
                                    enabled = activeIndex < playlist.lastIndex,
                                    onClick = { if (activeIndex < playlist.lastIndex) activeIndex++ },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        Icons.Outlined.SkipNext,
                                        contentDescription = bi("下一集", "Next"),
                                        tint = if (activeIndex < playlist.lastIndex) Color.White else Color(0x4DFFFFFF)
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        contentDescription = if (isPlaying) bi("暂停", "Pause") else bi("播放", "Play"),
                                        tint = Color.White
                                    )
                                }
                            }

                            Spacer(Modifier.weight(1f))

                            TextButton(
                                onClick = {
                                    activePanel = if (activePanel == PlayerPanel.SPEED) PlayerPanel.NONE else PlayerPanel.SPEED
                                },
                                colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                                contentPadding = PaddingValues(horizontal = 10.dp)
                            ) {
                                Text(
                                    formatSpeedLabel(playbackSpeed),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            TextButton(
                                onClick = {
                                    activePanel = if (activePanel == PlayerPanel.SUBTITLE) PlayerPanel.NONE else PlayerPanel.SUBTITLE
                                },
                                colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                                contentPadding = PaddingValues(horizontal = 10.dp)
                            ) {
                                Text(
                                    bi("字幕", "CC"),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            IconButton(
                                onClick = { isLandscape = !isLandscape },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    if (isLandscape) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                                    contentDescription = if (isLandscape) bi("退出横屏", "Portrait") else bi("横屏全屏", "Landscape"),
                                    tint = Color.White
                                )
                            }
                        }
                    }
                }
            }

            // Side / Bottom In-Player Panel
            if (activePanel != PlayerPanel.NONE) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x66000000))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { activePanel = PlayerPanel.NONE }
                ) {
                    val screenHeightDp = LocalConfiguration.current.screenHeightDp
                    val panelAlignment = if (isLandscape) Alignment.CenterEnd else Alignment.BottomCenter
                    val panelModifier = if (isLandscape) {
                        Modifier
                            .align(panelAlignment)
                            .fillMaxHeight()
                            .widthIn(min = 310.dp, max = 390.dp)
                    } else {
                        Modifier
                            .align(panelAlignment)
                            .fillMaxWidth()
                            .heightIn(max = (screenHeightDp * 0.72f).dp)
                    }
                    Surface(
                        color = Color(0xF2141414),
                        shape = if (isLandscape) {
                            RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp)
                        } else {
                            RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                        },
                        border = BorderStroke(1.dp, Color(0x26FFFFFF)),
                        modifier = panelModifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {}
                    ) {
                        when (activePanel) {
                            PlayerPanel.SPEED -> SpeedPanelContent(
                                currentSpeed = playbackSpeed,
                                onSelectSpeed = {
                                    playbackSpeed = it
                                    activePanel = PlayerPanel.NONE
                                },
                                onClose = { activePanel = PlayerPanel.NONE }
                            )

                            PlayerPanel.SUBTITLE -> SubtitleAndAudioPanelContent(
                                mountedSub = mountedSub,
                                siblingSubs = siblingSubs,
                                embeddedSubTracks = embeddedSubTracks,
                                audioTracks = audioTracks,
                                subSize = subSize,
                                subOffsetMs = subOffsetMs,
                                isLoading = isSubLoading,
                                onMountSibling = { mountNasSubtitle(it) },
                                onBrowseNas = { showNasBrowser = true },
                                onPickLocal = { localSubtitleLauncher.launch(arrayOf("*/*")) },
                                onDisableSub = ::disableSubtitles,
                                onSelectEmbeddedSub = { selectEmbeddedTrack(C.TRACK_TYPE_TEXT, it) },
                                onSelectAudio = { selectEmbeddedTrack(C.TRACK_TYPE_AUDIO, it) },
                                onChangeSize = { subSize = it },
                                onShiftOffset = ::shiftExternalSubtitle,
                                onClose = { activePanel = PlayerPanel.NONE }
                            )

                            PlayerPanel.PLAYLIST -> PlaylistPanelContent(
                                playlist = playlist,
                                activeIndex = activeIndex,
                                onSelect = {
                                    activeIndex = it
                                    activePanel = PlayerPanel.NONE
                                },
                                onClose = { activePanel = PlayerPanel.NONE }
                            )

                            PlayerPanel.NONE -> Unit
                        }
                    }
                }
            }

            // In-player NAS Subtitle Folder Browser Overlay
            if (showNasBrowser) {
                NasSubtitlePickerOverlay(
                    repository = subtitleRepo,
                    initialFolder = currentItem.nasFolderPath.orEmpty(),
                    onPickSubtitle = { entry ->
                        showNasBrowser = false
                        mountNasSubtitle(entry)
                    },
                    onDismiss = { showNasBrowser = false }
                )
            }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeedPanelContent(
    currentSpeed: Float,
    onSelectSpeed: (Float) -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .navigationBarsPadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        PanelHeader(title = bi("播放倍速", "Playback Speed"), onClose = onClose)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SPEED_OPTIONS.forEach { spd ->
                val selected = abs(currentSpeed - spd) < 0.01f
                DarkChoiceChip(
                    label = formatSpeedLabel(spd),
                    selected = selected,
                    onClick = { onSelectSpeed(spd) }
                )
            }
        }
        Text(
            bi("提示：播放画面长按可临时 2.0x 快进，松手恢复当前倍速", "Tip: Long-press video for 2.0x speed"),
            color = Color(0x99FFFFFF),
            style = MaterialTheme.typography.labelSmall
        )
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubtitleAndAudioPanelContent(
    mountedSub: MountedExternalSubtitle?,
    siblingSubs: List<NasSubtitleEntry>,
    embeddedSubTracks: List<EmbeddedTrackChoice>,
    audioTracks: List<EmbeddedTrackChoice>,
    subSize: SubtitleTextSize,
    subOffsetMs: Long,
    isLoading: Boolean,
    onMountSibling: (NasSubtitleEntry) -> Unit,
    onBrowseNas: () -> Unit,
    onPickLocal: () -> Unit,
    onDisableSub: () -> Unit,
    onSelectEmbeddedSub: (EmbeddedTrackChoice) -> Unit,
    onSelectAudio: (EmbeddedTrackChoice) -> Unit,
    onChangeSize: (SubtitleTextSize) -> Unit,
    onShiftOffset: (Long) -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PanelHeader(title = bi("字幕与音轨", "Subtitles & Audio"), onClose = onClose)

        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onBrowseNas,
                    enabled = !isLoading,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    border = BorderStroke(1.dp, Color(0x4DFFFFFF)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(bi("NAS 选字幕", "Browse NAS"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onPickLocal,
                    enabled = !isLoading,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    border = BorderStroke(1.dp, Color(0x4DFFFFFF)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(bi("本地字幕", "Local File"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            if (isLoading) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Text(bi("正在加载字幕...", "Loading subtitle..."), color = Color(0xB3FFFFFF), style = MaterialTheme.typography.labelMedium)
                }
            }

            mountedSub?.let { sub ->
                Surface(
                    color = Color(0x1FFFFFFF),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Outlined.Subtitles, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            bi("当前外挂：${sub.displayName}", "External: ${sub.displayName}"),
                            color = Color.White,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        TextButton(onClick = onDisableSub, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
                            Text(bi("关闭", "Off"))
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val secText = String.format(Locale.US, "%+.1fs", subOffsetMs / 1000f)
                    Text(
                        bi("时间轴微调 ($secText)", "Sync Offset ($secText)"),
                        color = Color(0xCCFFFFFF),
                        style = MaterialTheme.typography.labelMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DarkChoiceChip("-0.5s", selected = false) { onShiftOffset(-500L) }
                        DarkChoiceChip("0.0s", selected = subOffsetMs == 0L) { onShiftOffset(0L) }
                        DarkChoiceChip("+0.5s", selected = false) { onShiftOffset(500L) }
                    }
                }
            }

            if (siblingSubs.isNotEmpty()) {
                Text(bi("同目录字幕", "Folder Subtitles"), color = Color(0x99FFFFFF), style = MaterialTheme.typography.labelMedium)
                siblingSubs.forEach { entry ->
                    val selected = mountedSub?.sourcePath == entry.path
                    DarkTrackRow(
                        label = entry.name,
                        selected = selected,
                        onClick = { onMountSibling(entry) }
                    )
                }
            }

            Text(bi("内嵌字幕轨道", "Embedded Subtitles"), color = Color(0x99FFFFFF), style = MaterialTheme.typography.labelMedium)
            if (embeddedSubTracks.isEmpty()) {
                Text(
                    bi("当前视频未检测到内嵌字幕，可通过上方挂载 .srt / .ass / .vtt", "No embedded subtitles found; mount .srt / .ass / .vtt above"),
                    color = Color(0x80FFFFFF),
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                embeddedSubTracks.forEach { choice ->
                    DarkTrackRow(
                        label = choice.label,
                        selected = mountedSub == null && choice.selected,
                        onClick = { onSelectEmbeddedSub(choice) }
                    )
                }
            }

            if (mountedSub != null || embeddedSubTracks.any { it.selected }) {
                DarkTrackRow(
                    label = bi("关闭所有字幕", "Disable Subtitles"),
                    selected = false,
                    onClick = onDisableSub
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(bi("字幕字号", "Text Size"), color = Color(0xCCFFFFFF), style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SubtitleTextSize.entries.forEach { sz ->
                        DarkChoiceChip(sz.displayLabel(), selected = subSize == sz) { onChangeSize(sz) }
                    }
                }
            }

            if (audioTracks.isNotEmpty()) {
                HorizontalDivider(color = Color(0x26FFFFFF))
                Text(bi("音轨 (${audioTracks.size})", "Audio Tracks (${audioTracks.size})"), color = Color(0x99FFFFFF), style = MaterialTheme.typography.labelMedium)
                audioTracks.forEach { choice ->
                    DarkTrackRow(
                        label = choice.label,
                        selected = choice.selected,
                        onClick = { onSelectAudio(choice) }
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun PlaylistPanelContent(
    playlist: List<CinemaMediaItem>,
    activeIndex: Int,
    onSelect: (Int) -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .navigationBarsPadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PanelHeader(title = bi("播放列表 (${playlist.size})", "Playlist (${playlist.size})"), onClose = onClose)
        LazyColumn(
            modifier = Modifier.height(260.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            itemsIndexed(playlist) { idx, item ->
                DarkTrackRow(
                    label = item.title,
                    selected = idx == activeIndex,
                    onClick = { onSelect(idx) }
                )
            }
        }
    }
}

@Composable
private fun NasSubtitlePickerOverlay(
    repository: NasSubtitleRepository,
    initialFolder: String,
    onPickSubtitle: (NasSubtitleEntry) -> Unit,
    onDismiss: () -> Unit
) {
    var currentPath by remember { mutableStateOf(initialFolder) }
    var entries by remember { mutableStateOf<List<NasSubtitleEntry>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(currentPath) {
        isLoading = true
        error = null
        try {
            entries = withContext(Dispatchers.IO) {
                if (currentPath.isBlank()) repository.listShares() else repository.listFolder(currentPath)
            }
        } catch (e: Exception) {
            error = e.message ?: bi("读取目录失败", "Failed to load folder")
        } finally {
            isLoading = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xE60D0D0D))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = {
                    if (currentPath.isBlank()) {
                        onDismiss()
                    } else {
                        val parent = currentPath.substringBeforeLast('/', "")
                        currentPath = if (parent.count { it == '/' } == 0) "" else parent
                    }
                }) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = bi("上一级", "Up"), tint = Color.White)
                }
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(
                        bi("从 NAS 选择字幕 (.srt / .ass / .vtt)", "Select Subtitle from NAS"),
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        currentPath.ifBlank { bi("共享文件夹", "Shared Folders") },
                        color = Color(0x99FFFFFF),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = bi("关闭", "Close"), tint = Color.White)
                }
            }
            HorizontalDivider(color = Color(0x26FFFFFF))

            when {
                isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White)
                }
                error != null -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(error.orEmpty(), color = Color(0xFFFFB4AB))
                }
                entries.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        bi("当前目录下没有子文件夹或字幕文件", "No subfolders or subtitle files here"),
                        color = Color(0x99FFFFFF)
                    )
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(entries, key = { it.path }) { entry ->
                        Surface(
                            color = Color(0x1AFFFFFF),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (entry.isDir) currentPath = entry.path else onPickSubtitle(entry)
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    if (entry.isDir) Icons.Outlined.Folder else Icons.Outlined.Subtitles,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    entry.name,
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelHeader(title: String, onClose: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Outlined.Close, contentDescription = bi("关闭", "Close"), tint = Color.White)
        }
    }
}

@Composable
private fun DarkChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (selected) Color.White else Color(0x26FFFFFF),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
    ) {
        Text(
            label,
            color = if (selected) Color(0xFF111111) else Color.White,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun DarkTrackRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) Color(0x2EFFFFFF) else Color(0x14FFFFFF),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                label,
                color = Color.White,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (selected) {
                Icon(Icons.Outlined.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun HudPill(text: String, icon: ImageVector? = null) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = Color(0xD9161616),
        border = BorderStroke(1.dp, Color(0x33FFFFFF))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
            Text(text, color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
        }
    }
}

@OptIn(UnstableApi::class)
private fun buildCinemaMediaItem(
    item: CinemaMediaItem,
    externalSub: MountedExternalSubtitle?
): MediaItem {
    val builder = MediaItem.Builder()
        .setMediaId(item.id)
        .setUri(item.streamUrl)
    if (externalSub != null) {
        val subCfg = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(externalSub.cacheFile))
            .setMimeType(externalSub.mimeType)
            .setLabel(externalSub.displayName)
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build()
        builder.setSubtitleConfigurations(listOf(subCfg))
    }
    return builder.build()
}

@OptIn(UnstableApi::class)
private fun extractTrackChoices(
    tracks: Tracks,
    trackType: Int,
    mountedSubName: String?
): List<EmbeddedTrackChoice> {
    val choices = mutableListOf<EmbeddedTrackChoice>()
    tracks.groups.forEachIndexed { groupIdx, group ->
        if (group.type != trackType) return@forEachIndexed
        for (i in 0 until group.length) {
            if (!group.isTrackSupported(i)) continue
            val fmt = group.getTrackFormat(i)
            if (trackType == C.TRACK_TYPE_TEXT && mountedSubName != null && fmt.label == mountedSubName) {
                continue
            }
            val rawLabel = listOfNotNull(fmt.label, fmt.language)
                .filter { it.isNotBlank() && it != "und" }
                .distinct()
                .joinToString(" · ")
            choices += EmbeddedTrackChoice(
                groupIndex = groupIdx,
                trackIndex = i,
                rawLabel = rawLabel,
                audio = trackType == C.TRACK_TYPE_AUDIO,
                number = choices.size + 1,
                selected = group.isTrackSelected(i)
            )
        }
    }
    return choices
}

private fun resolveDocumentName(context: Context, uri: Uri): String {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) {
                cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "subtitle.srt"
}

private fun formatSpeedLabel(speed: Float): String =
    when {
        abs(speed - 1.0f) < 0.01f -> "1.0x"
        abs(speed - 2.0f) < 0.01f -> "2.0x"
        abs(speed - 3.0f) < 0.01f -> "3.0x"
        else -> "${speed}x"
    }

private fun formatPlayerTime(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSec = ms / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThinPlayerSlider(
    value: Float,
    maxValue: Float,
    progressFraction: Float,
    bufferedFraction: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    Slider(
        value = value,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        valueRange = 0f..maxValue.coerceAtLeast(1f),
        thumb = {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .background(Color.White, CircleShape)
            )
        },
        track = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0x38FFFFFF))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(bufferedFraction.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(Color(0x70FFFFFF))
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progressFraction.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(Color.White)
                )
            }
        },
        modifier = modifier.height(26.dp)
    )
}

private fun hideSystemBars(window: Window, decorView: android.view.View) {
    WindowInsetsControllerCompat(window, decorView).apply {
        hide(WindowInsetsCompat.Type.systemBars())
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }
}

private fun showSystemBars(window: Window, decorView: android.view.View) {
    WindowInsetsControllerCompat(window, decorView).show(WindowInsetsCompat.Type.systemBars())
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
