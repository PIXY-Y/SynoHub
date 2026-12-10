package com.synohub.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.bi
import kotlin.math.roundToInt

internal class CoachMarkRegistry {
    val targets = mutableStateMapOf<String, Rect>()
}

internal fun Modifier.coachTarget(registry: CoachMarkRegistry, id: String): Modifier =
    onGloballyPositioned { coords ->
        if (coords.isAttached) {
            registry.targets[id] = coords.boundsInRoot()
        }
    }

internal data class CoachStep(
    val id: String,
    val targetId: String,
    val title: String,
    val body: String,
    val requiresWorkspaceOpen: Boolean = false
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CoachMarkOverlay(
    steps: List<CoachStep>,
    currentIndex: Int,
    registry: CoachMarkRegistry,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit
) {
    if (steps.isEmpty() || currentIndex !in steps.indices) return
    val step = steps[currentIndex]
    val isLast = currentIndex == steps.lastIndex
    val density = LocalDensity.current
    val inflatePx = with(density) { 6.dp.toPx() }
    val cornerPx = with(density) { 16.dp.toPx() }
    val gapPx = with(density) { 14.dp.toPx() }
    val edgeMarginPx = with(density) { 16.dp.toPx() }
    val statusTopPx = with(density) { WindowInsets.statusBars.asPaddingValues().calculateTopPadding().toPx() }
    val navBottomPx = with(density) { WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().toPx() }

    val rawRect = registry.targets[step.targetId]
    var lastValidRect by remember { mutableStateOf<Rect?>(null) }
    LaunchedEffect(rawRect) {
        if (rawRect != null && rawRect.width > 2f && rawRect.height > 2f) {
            lastValidRect = rawRect
        }
    }
    val activeRect = rawRect?.takeIf { it.width > 2f && it.height > 2f } ?: lastValidRect
    val fallbackRect = activeRect ?: Rect(0f, 0f, 0f, 0f)
    val paddedLeft = (fallbackRect.left - inflatePx).coerceAtLeast(0f)
    val paddedTop = (fallbackRect.top - inflatePx).coerceAtLeast(0f)
    val paddedRight = (fallbackRect.right + inflatePx).coerceAtLeast(paddedLeft)
    val paddedBottom = (fallbackRect.bottom + inflatePx).coerceAtLeast(paddedTop)

    var visibleEntered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visibleEntered = true }
    val scrimAlpha by animateFloatAsState(
        targetValue = if (visibleEntered) 0.64f else 0f,
        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
        label = "cmScrim"
    )

    val frameSpec = remember { tween<Float>(durationMillis = 420, easing = FastOutSlowInEasing) }
    val animLeft by animateFloatAsState(paddedLeft, frameSpec, label = "cmL")
    val animTop by animateFloatAsState(paddedTop, frameSpec, label = "cmT")
    val animRight by animateFloatAsState(paddedRight, frameSpec, label = "cmR")
    val animBottom by animateFloatAsState(paddedBottom, frameSpec, label = "cmB")

    val infiniteTransition = rememberInfiniteTransition(label = "cmPulse")
    val haloAlpha by infiniteTransition.animateFloat(
        initialValue = 0.20f,
        targetValue = 0.52f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1450, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "cmHaloAlpha"
    )
    val haloPulseDp by infiniteTransition.animateFloat(
        initialValue = 3f,
        targetValue = 8.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1450, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "cmHaloExpand"
    )
    val haloExpandPx = with(density) { haloPulseDp.dp.toPx() }

    BackHandler(onBack = onSkip)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        val rootWidthPx = with(density) { maxWidth.toPx() }
        val rootHeightPx = with(density) { maxHeight.toPx() }
        val maxCardWidthDp = minOf(360.dp, maxWidth - 32.dp)
        var cardWidthPx by remember { mutableIntStateOf(with(density) { maxCardWidthDp.toPx() }.roundToInt()) }
        var cardHeightPx by remember { mutableIntStateOf(with(density) { 180.dp.toPx() }.roundToInt()) }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        ) {
            drawRect(color = Color.Black.copy(alpha = scrimAlpha))
            val w = (animRight - animLeft).coerceAtLeast(0f)
            val h = (animBottom - animTop).coerceAtLeast(0f)
            if (activeRect != null && w > 2f && h > 2f) {
                val cl = animLeft.coerceIn(0f, size.width)
                val ct = animTop.coerceIn(0f, size.height)
                val cw = (animRight.coerceAtMost(size.width) - cl).coerceAtLeast(0f)
                val ch = (animBottom.coerceAtMost(size.height) - ct).coerceAtLeast(0f)
                drawRoundRect(
                    color = Color.Transparent,
                    topLeft = Offset(cl, ct),
                    size = Size(cw, ch),
                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                    blendMode = BlendMode.Clear
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = haloAlpha),
                    topLeft = Offset((cl - haloExpandPx).coerceAtLeast(0f), (ct - haloExpandPx).coerceAtLeast(0f)),
                    size = Size(cw + haloExpandPx * 2f, ch + haloExpandPx * 2f),
                    cornerRadius = CornerRadius(cornerPx + haloExpandPx, cornerPx + haloExpandPx),
                    style = Stroke(width = 5.dp.toPx())
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.92f),
                    topLeft = Offset(cl, ct),
                    size = Size(cw, ch),
                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                    style = Stroke(width = 2.5.dp.toPx())
                )
            }
        }

        val minY = statusTopPx + edgeMarginPx
        val maxY = (rootHeightPx - navBottomPx - edgeMarginPx - cardHeightPx).coerceAtLeast(minY)
        val centerTargetX = if (activeRect != null) (animLeft + animRight) / 2f else rootWidthPx / 2f
        val targetOffsetX = (centerTargetX - cardWidthPx / 2f)
            .coerceIn(edgeMarginPx, (rootWidthPx - edgeMarginPx - cardWidthPx).coerceAtLeast(edgeMarginPx))
        val targetOffsetY = if (activeRect == null) {
            ((rootHeightPx - cardHeightPx) / 2f).coerceIn(minY, maxY)
        } else {
            val spaceBelow = rootHeightPx - navBottomPx - edgeMarginPx - animBottom
            val spaceAbove = animTop - statusTopPx - edgeMarginPx
            val placeBelow = spaceBelow >= cardHeightPx + gapPx || spaceBelow >= spaceAbove
            val preferredY = if (placeBelow) animBottom + gapPx else animTop - gapPx - cardHeightPx
            preferredY.coerceIn(minY, maxY)
        }

        val cardSpec = remember { tween<Float>(durationMillis = 380, easing = FastOutSlowInEasing) }
        val animOffsetX by animateFloatAsState(targetOffsetX, cardSpec, label = "cmCardX")
        val animOffsetY by animateFloatAsState(targetOffsetY, cardSpec, label = "cmCardY")

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 12.dp,
            modifier = Modifier
                .offset { IntOffset(animOffsetX.roundToInt(), animOffsetY.roundToInt()) }
                .widthIn(max = maxCardWidthDp)
                .heightIn(max = (maxHeight * 0.52f).coerceAtLeast(220.dp))
                .fillMaxWidth()
                .onSizeChanged {
                    cardWidthPx = it.width
                    cardHeightPx = it.height
                }
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AnimatedContent(
                    targetState = currentIndex,
                    transitionSpec = {
                        (fadeIn(tween(240, easing = FastOutSlowInEasing)) + slideInVertically(tween(240)) { it / 8 })
                            .togetherWith(fadeOut(tween(150)))
                    },
                    label = "cmStepContent"
                ) { idx ->
                    val cur = steps[idx]
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    bi("功能指引 · ${idx + 1}/${steps.size}", "Guide · ${idx + 1}/${steps.size}"),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            TextButton(
                                onClick = onSkip,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                            ) {
                                Text(bi("跳过", "Skip"), maxLines = 1, softWrap = false)
                            }
                        }
                        Text(
                            text = cur.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = cur.body,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (currentIndex > 0) {
                        TextButton(onClick = onPrev) {
                            Text(bi("上一步", "Previous"), maxLines = 1, softWrap = false)
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    Button(
                        onClick = onNext,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(if (isLast) bi("完成教学", "Done") else bi("下一步", "Next"), maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}
