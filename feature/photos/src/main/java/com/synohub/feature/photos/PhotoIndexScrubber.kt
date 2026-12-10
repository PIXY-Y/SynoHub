package com.synohub.feature.photos

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.synohub.core.dsm.AppLocale
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.NeonTokens
import com.synohub.core.dsm.bi
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val SCRUB_EN_DATE = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)
private val SCRUB_ZH_DATE = DateTimeFormatter.ofPattern("yyyy年MM月dd日")

internal data class PhotoIndexEntry(
    val key: String,
    val label: String,
    val subtitle: String? = null,
    val gridIndex: Int? = null,
    val timelineDay: TimelineDay? = null
)

internal fun formatTimelineDateHeading(date: LocalDate): String =
    (if (AppLocale.isEnglish) SCRUB_EN_DATE else SCRUB_ZH_DATE).format(date)

internal fun mergeTimelineIndex(
    serverDays: List<TimelineDay>,
    loadedItems: List<PhotoItem>
): List<TimelineDay> {
    if (serverDays.isEmpty() && loadedItems.isEmpty()) return emptyList()
    val counts = sortedMapOf<LocalDate, Int>(reverseOrder())
    for (day in serverDays) {
        counts[day.date] = maxOf(counts[day.date] ?: 0, day.count)
    }
    val loadedPerDay = mutableMapOf<LocalDate, Int>()
    for (item in loadedItems) {
        if (item.timeEpochSec > 0L) {
            val d = Instant.ofEpochSecond(item.timeEpochSec).atZone(ZoneOffset.UTC).toLocalDate()
            loadedPerDay[d] = (loadedPerDay[d] ?: 0) + 1
        }
    }
    for ((date, loadedCount) in loadedPerDay) {
        counts[date] = maxOf(counts[date] ?: 0, loadedCount)
    }
    var offset = 0
    return counts.map { (date, count) ->
        TimelineDay(date = date, count = count, offset = offset).also { offset += count }
    }
}

internal fun buildTimelineIndexEntries(
    mergedDays: List<TimelineDay>,
    grouped: List<Any>,
    headerOffset: Int,
    isAlbum: Boolean
): List<PhotoIndexEntry> {
    val headingGridIndex = LinkedHashMap<String, Int>()
    grouped.forEachIndexed { idx, entry ->
        if (entry is String && entry !in headingGridIndex) {
            headingGridIndex[entry] = idx + headerOffset
        }
    }
    if (!isAlbum && mergedDays.isNotEmpty()) {
        val list = ArrayList<PhotoIndexEntry>(mergedDays.size + 1)
        for (day in mergedDays) {
            val heading = formatTimelineDateHeading(day.date)
            val gIdx = headingGridIndex[heading]
            list += PhotoIndexEntry(
                key = "day-${day.date}",
                label = heading,
                gridIndex = gIdx,
                timelineDay = if (gIdx == null) day else null
            )
        }
        val unknownHeading = bi("未知日期", "Unknown date")
        headingGridIndex[unknownHeading]?.let { idx ->
            list += PhotoIndexEntry(key = "day-unknown", label = unknownHeading, gridIndex = idx)
        }
        return list
    }
    return headingGridIndex.entries.mapIndexed { i, (heading, gridIdx) ->
        PhotoIndexEntry(key = "hdr-$i-$heading", label = heading, gridIndex = gridIdx)
    }
}

internal fun buildFavoriteIndexEntries(rows: List<FavoriteGridRow>): List<PhotoIndexEntry> =
    rows.mapIndexedNotNull { idx, row ->
        (row as? FavoriteGridRow.Heading)?.let {
            PhotoIndexEntry(
                key = it.key,
                label = it.label,
                subtitle = it.parent,
                gridIndex = idx
            )
        }
    }

/**
 * Easy-to-grab right-edge vertical index scrubber supporting touch-down + drag,
 * Android back-gesture exclusion, and live floating Date/Folder callout bubbles.
 */
@Composable
internal fun PhotoIndexScrubber(
    entries: List<PhotoIndexEntry>,
    activeEntryIndex: Int,
    visible: Boolean,
    bottomClearance: Dp,
    onScrubTo: (PhotoIndexEntry) -> Unit,
    onReleaseOn: (PhotoIndexEntry) -> Unit = {},
    modifier: Modifier = Modifier
) {
    if (!visible || entries.isEmpty()) return
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val isNeon = visualStyle.isNeon
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    var dragging by remember { mutableStateOf(false) }
    var dragIndex by remember { mutableIntStateOf(activeEntryIndex.coerceIn(0, entries.lastIndex)) }
    val currentEntries by rememberUpdatedState(entries)
    val onScrubLatest by rememberUpdatedState(onScrubTo)
    val onReleaseLatest by rememberUpdatedState(onReleaseOn)

    val displayedIdx = (if (dragging) dragIndex else activeEntryIndex).coerceIn(0, entries.lastIndex)
    val fraction = if (entries.size <= 1) 0f
    else displayedIdx.toFloat() / (entries.size - 1).toFloat()

    val pillWidth by animateDpAsState(
        targetValue = if (dragging) 30.dp else 26.dp,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
        label = "scrubberWidth"
    )
    val pillHeight by animateDpAsState(
        targetValue = if (dragging) 52.dp else 44.dp,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
        label = "scrubberHeight"
    )
    val trackAlpha by animateFloatAsState(
        targetValue = if (dragging) 1f else 0.72f,
        animationSpec = tween(160),
        label = "scrubberAlpha"
    )

    val pillBg = when {
        dragging && isNeon && isDark -> Color(NeonTokens.FILAMENT_ORANGE)
        dragging && isNeon -> Color(NeonTokens.LIGHT_FILAMENT_ORANGE)
        dragging -> MaterialTheme.colorScheme.primary
        isNeon && isDark -> Color(0xFF1A1715).copy(alpha = 0.92f)
        isNeon -> Color(NeonTokens.LIGHT_SURFACE_IVORY).copy(alpha = 0.96f)
        isDark -> Color(0xFF23242B).copy(alpha = 0.90f)
        else -> Color.White.copy(alpha = 0.94f)
    }
    val pillBorder = when {
        dragging -> Color.White.copy(alpha = 0.35f)
        isNeon && isDark -> Color(NeonTokens.FILAMENT_ORANGE).copy(alpha = 0.34f)
        isNeon -> Color(NeonTokens.LIGHT_BORDER_SAND)
        isDark -> Color.White.copy(alpha = 0.16f)
        else -> Color(0xFFE0E2E8)
    }
    val pillIconTint = when {
        dragging -> Color.White
        isNeon && isDark -> Color(NeonTokens.FILAMENT_AMBER)
        isNeon -> Color(NeonTokens.LIGHT_FILAMENT_ORANGE)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(top = 14.dp, bottom = bottomClearance, end = 4.dp)
    ) {
        val maxThumbOffset = (maxHeight - pillHeight).coerceAtLeast(0.dp)
        val thumbTop = maxThumbOffset * fraction
        val thumbTopPx = with(density) { thumbTop.toPx() }
        val pillHeightPx = with(density) { pillHeight.toPx() }

        // Floating Date / Folder callout bubble tracking the thumb
        val currentEntry = entries[displayedIdx]
        AnimatedVisibility(
            visible = dragging && currentEntry.label.isNotBlank(),
            enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.88f, animationSpec = tween(120)),
            exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.92f, animationSpec = tween(180)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(x = 0, y = thumbTopPx.roundToInt()) }
                .padding(end = 50.dp)
        ) {
            val bubbleBg = when {
                isNeon && isDark -> Color(0xFF141110).copy(alpha = 0.96f)
                isNeon -> Color(NeonTokens.LIGHT_SURFACE_IVORY).copy(alpha = 0.97f)
                isDark -> Color(0xFF1F2026).copy(alpha = 0.95f)
                else -> Color.White.copy(alpha = 0.96f)
            }
            val bubbleBorder = when {
                isNeon && isDark -> Color(NeonTokens.FILAMENT_ORANGE).copy(alpha = 0.42f)
                isNeon -> Color(NeonTokens.LIGHT_FILAMENT_ORANGE).copy(alpha = 0.36f)
                isDark -> Color.White.copy(alpha = 0.18f)
                else -> Color(0xFFE5E7EB)
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = bubbleBg,
                border = BorderStroke(1.dp, bubbleBorder),
                modifier = Modifier
                    .widthIn(min = 96.dp, max = 200.dp)
                    .shadow(12.dp, RoundedCornerShape(16.dp), clip = false)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = currentEntry.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        currentEntry.subtitle?.takeIf { it.isNotBlank() }?.let { sub ->
                            Text(
                                text = sub,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Wide 44.dp touch rail protected from Android system edge-back gesture
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .width(44.dp)
                .fillMaxHeight()
                .systemGestureExclusion()
                .pointerInput(currentEntries.size) {
                    val touchRailPad = with(density) { 12.dp.toPx() }
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val list = currentEntries
                        if (list.isEmpty()) return@awaitEachGesture
                        fun pickForY(y: Float): Int {
                            val usable = (size.height - pillHeightPx - touchRailPad).coerceAtLeast(1f)
                            val f = ((y - pillHeightPx / 2f) / usable).coerceIn(0f, 1f)
                            return (f * list.lastIndex).roundToInt().coerceIn(0, list.lastIndex)
                        }
                        var idx = pickForY(down.position.y)
                        dragging = true
                        dragIndex = idx
                        down.consume()
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onScrubLatest(list[idx])

                        var released = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                released = true
                                break
                            }
                            change.consume()
                            val nextIdx = pickForY(change.position.y)
                            if (nextIdx != idx) {
                                idx = nextIdx
                                dragIndex = idx
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onScrubLatest(list[idx])
                            }
                        }
                        dragging = false
                        if (released) {
                            onReleaseLatest(list[idx])
                        }
                    }
                }
        ) {
            // Subtle vertical guide track while dragging
            if (dragging) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 11.dp)
                        .width(3.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.22f))
                )
            }
            // Grab pill thumb
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = pillBg,
                border = BorderStroke(1.dp, pillBorder),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(y = thumbTop)
                    .width(pillWidth)
                    .height(pillHeight)
                    .alpha(trackAlpha)
                    .shadow(
                        elevation = if (dragging) 10.dp else 4.dp,
                        shape = RoundedCornerShape(999.dp),
                        clip = false
                    )
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.UnfoldMore,
                        contentDescription = bi("快速按索引滚动", "Quick index scrubber"),
                        tint = pillIconTint,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}
