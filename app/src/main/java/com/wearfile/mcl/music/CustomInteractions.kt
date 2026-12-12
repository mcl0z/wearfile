package com.wearfile.mcl.music

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

fun Modifier.bouncingClickable(
    enabled: Boolean = true,
    shrinkScale: Float = 0.92f,
    onClick: () -> Unit
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) shrinkScale else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "bounce_scale"
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClick = onClick
        )
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Modifier.bouncingCombinedClickable(
    enabled: Boolean = true,
    shrinkScale: Float = 0.92f,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) shrinkScale else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "bounce_combined_scale"
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onLongClick = onLongClick,
            onClick = onClick
        )
}

fun Modifier.edgeSwipeToDismiss(
    enabled: Boolean = true,
    edgeWidth: Dp = 96.dp,
    threshold: Dp = 28.dp,
    onDismiss: () -> Unit
): Modifier = composed {
    val haptic = LocalHapticFeedback.current
    val density = androidx.compose.ui.platform.LocalDensity.current

    if (!enabled) return@composed this

    val edgeWidthPx = with(density) { edgeWidth.toPx() }
    val thresholdPx = with(density) { threshold.toPx() }

    this.pointerInput(enabled) {
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Initial, requireUnconsumed = false)
            val startX = down.position.x

            val isFromLeftRegion = (startX <= edgeWidthPx)

            if (isFromLeftRegion) {
                var totalDragX = 0f
                var totalDragY = 0f
                var triggered = false

                while (true) {
                    val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break

                    if (!change.pressed) {
                        if (!triggered && totalDragX > thresholdPx && totalDragX > totalDragY * 0.8f) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onDismiss()
                        }
                        break
                    }

                    val deltaX = change.position.x - change.previousPosition.x
                    val deltaY = abs(change.position.y - change.previousPosition.y)
                    totalDragY += deltaY
                    totalDragX += deltaX

                    if (!triggered && totalDragX > thresholdPx * 1.5f && totalDragX > totalDragY * 1.2f) {
                        change.consume()
                        triggered = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onDismiss()
                        break
                    } else if (totalDragX > thresholdPx * 0.35f && totalDragX > totalDragY) {
                        change.consume()
                    }
                }
            }
        }
    }
}

fun Modifier.horizontalSwipeGestures(
    enabled: Boolean = true,
    threshold: Dp = 26.dp,
    onSwipeRight: (() -> Unit)? = null,
    onSwipeLeft: (() -> Unit)? = null
): Modifier = composed {
    val haptic = LocalHapticFeedback.current
    val density = androidx.compose.ui.platform.LocalDensity.current

    if (!enabled || (onSwipeRight == null && onSwipeLeft == null)) return@composed this

    val thresholdPx = with(density) { threshold.toPx() }

    this.pointerInput(enabled, onSwipeRight, onSwipeLeft) {
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Initial, requireUnconsumed = false)
            var totalDragX = 0f
            var totalDragY = 0f
            var triggered = false

            while (true) {
                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break

                if (!change.pressed) {
                    if (!triggered && kotlin.math.abs(totalDragX) > thresholdPx && kotlin.math.abs(totalDragX) > totalDragY * 0.9f) {
                        if (totalDragX > 0 && onSwipeRight != null) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSwipeRight()
                        } else if (totalDragX < 0 && onSwipeLeft != null) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSwipeLeft()
                        }
                    }
                    break
                }

                val deltaX = change.position.x - change.previousPosition.x
                val deltaY = kotlin.math.abs(change.position.y - change.previousPosition.y)
                totalDragX += deltaX
                totalDragY += deltaY

                if (!triggered && kotlin.math.abs(totalDragX) > thresholdPx * 1.35f && kotlin.math.abs(totalDragX) > totalDragY * 1.1f) {
                    change.consume()
                    triggered = true
                    if (totalDragX > 0 && onSwipeRight != null) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSwipeRight()
                    } else if (totalDragX < 0 && onSwipeLeft != null) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSwipeLeft()
                    }
                    break
                } else if (kotlin.math.abs(totalDragX) > thresholdPx * 0.35f && kotlin.math.abs(totalDragX) > totalDragY) {
                    change.consume()
                }
            }
        }
    }
}

@Composable
fun JumpingEqualizerBars(
    color: Color = Color(0xFF10A37F),
    modifier: Modifier = Modifier.size(width = 14.dp, height = 12.dp),
    isPlaying: Boolean = true
) {
    val infiniteTransition = rememberInfiniteTransition(label = "eq_bars")

    val bar1 by infiniteTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 380, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "b1"
    )

    val bar2 by infiniteTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 520, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "b2"
    )

    val bar3 by infiniteTransition.animateFloat(
        initialValue = 0.2f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 440, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "b3"
    )

    Canvas(modifier = modifier) {
        val totalWidth = size.width
        val maxHeight = size.height
        val barWidth = 2.4.dp.toPx()
        val spacing = (totalWidth - barWidth * 3) / 2f
        val startY = size.height
        val minH = 3.dp.toPx()

        val h1 = (if (isPlaying) bar1 * maxHeight else maxHeight * 0.35f).coerceAtLeast(minH)
        val x1 = barWidth / 2f
        drawLine(color = color, start = Offset(x1, startY), end = Offset(x1, startY - h1), strokeWidth = barWidth, cap = StrokeCap.Round)

        val h2 = (if (isPlaying) bar2 * maxHeight else maxHeight * 0.5f).coerceAtLeast(minH)
        val x2 = (barWidth + spacing) + barWidth / 2f
        drawLine(color = color, start = Offset(x2, startY), end = Offset(x2, startY - h2), strokeWidth = barWidth, cap = StrokeCap.Round)

        val h3 = (if (isPlaying) bar3 * maxHeight else maxHeight * 0.35f).coerceAtLeast(minH)
        val x3 = (barWidth + spacing) * 2f + barWidth / 2f
        drawLine(color = color, start = Offset(x3, startY), end = Offset(x3, startY - h3), strokeWidth = barWidth, cap = StrokeCap.Round)
    }
}

@Composable
fun AnimatedTabCapsule(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    accentColor: Color = Color(0xFF10A37F),
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current

    BoxWithConstraints(
        modifier = modifier
            .clip(CircleShape)
            .background(Color(0xFF181822), CircleShape)
            .padding(2.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        val totalWidth = maxWidth
        val tabCount = options.size.coerceAtLeast(1)
        val tabWidth = totalWidth / tabCount

        val targetOffsetX = tabWidth * selectedIndex
        val animatedOffsetX by animateDpAsState(
            targetValue = targetOffsetX,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "tab_pill_offset"
        )

        Box(
            modifier = Modifier
                .offset(x = animatedOffsetX)
                .width(tabWidth)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(accentColor, CircleShape)
        )

        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            options.forEachIndexed { index, title ->
                val isSelected = index == selectedIndex
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) Color.Black else Color(0xFF9E9EA8),
                    animationSpec = tween(180),
                    label = "tab_text_color"
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .clickable {
                            if (index != selectedIndex) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(index)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = title,
                        style = TextStyle(
                            fontSize = 10.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = textColor
                        )
                    )
                }
            }
        }
    }
}
