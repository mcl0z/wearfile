package com.wearfile.mcl.music

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.composed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.wearfile.mcl.music.WatchOutline
import com.wearfile.mcl.music.WatchSurfaceColor
import kotlin.math.roundToInt

import androidx.compose.ui.layout.findRootCoordinates

data class MorphAnchor(
    val centerOffset: Offset = Offset.Zero,
    val width: Dp = 32.dp,
    val height: Dp = 32.dp,
    val cornerRadius: Dp = 16.dp,
    val containerColor: Color = Color(0xFF1A1E26)
)

fun Modifier.captureMorphAnchor(
    rootCoordinates: LayoutCoordinates? = null,
    cornerRadius: Dp = 16.dp,
    containerColor: Color = Color(0xFF1A1E26),
    onAnchorCaptured: (MorphAnchor) -> Unit
): Modifier = this.composed {
    val density = LocalDensity.current
    this.onGloballyPositioned { coords ->
        try {
            if (coords.isAttached) {
                val root = rootCoordinates?.takeIf { it.isAttached } ?: coords.findRootCoordinates()
                if (root.isAttached && root.size.width > 0 && root.size.height > 0) {
                    val posInRoot = root.localPositionOf(coords, Offset(coords.size.width / 2f, coords.size.height / 2f))
                    val offsetFromCenter = Offset(posInRoot.x - root.size.width / 2f, posInRoot.y - root.size.height / 2f)
                    val widthDp = with(density) { coords.size.width.toDp() }
                    val heightDp = with(density) { coords.size.height.toDp() }
                    onAnchorCaptured(
                        MorphAnchor(
                            centerOffset = offsetFromCenter,
                            width = widthDp,
                            height = heightDp,
                            cornerRadius = cornerRadius,
                            containerColor = containerColor
                        )
                    )
                }
            }
        } catch (_: Throwable) {}
    }
}

fun calculateMorphAnchor(
    coords: LayoutCoordinates,
    rootCoordinates: LayoutCoordinates? = null,
    cornerRadius: Dp = 16.dp,
    containerColor: Color = Color(0xFF1A1E26),
    density: androidx.compose.ui.unit.Density
): MorphAnchor? {
    try {
        if (coords.isAttached) {
            val root = rootCoordinates?.takeIf { it.isAttached } ?: coords.findRootCoordinates()
            if (root.isAttached && root.size.width > 0 && root.size.height > 0) {
                val posInRoot = root.localPositionOf(coords, Offset(coords.size.width / 2f, coords.size.height / 2f))
                val offsetFromCenter = Offset(posInRoot.x - root.size.width / 2f, posInRoot.y - root.size.height / 2f)
                val widthDp = with(density) { coords.size.width.toDp() }
                val heightDp = with(density) { coords.size.height.toDp() }
                return MorphAnchor(
                    centerOffset = offsetFromCenter,
                    width = widthDp,
                    height = heightDp,
                    cornerRadius = cornerRadius,
                    containerColor = containerColor
                )
            }
        }
    } catch (_: Throwable) {}
    return null
}

@Composable
fun MorphDialogContainer(
    visible: Boolean,
    anchor: MorphAnchor,
    targetWidth: Dp,
    targetHeight: Dp,
    targetCornerRadius: Dp = 20.dp,
    targetColor: Color = WatchSurfaceColor,
    onDismiss: () -> Unit,
    anchorContent: @Composable () -> Unit = {},
    content: @Composable () -> Unit
) {
    val morphProgress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(
            durationMillis = 300,
            easing = CubicBezierEasing(0.14f, 1.0f, 0.26f, 1.0f)
        ),
        label = "dialog_morph_progress"
    )

    if (visible || morphProgress > 0.001f) {
        androidx.activity.compose.BackHandler(enabled = visible) {
            onDismiss()
        }

        val currentWidth = lerp(anchor.width, targetWidth, morphProgress)
        val currentHeight = lerp(anchor.height, targetHeight, morphProgress)
        val currentCorner = lerp(anchor.cornerRadius, targetCornerRadius, morphProgress)
        val currentBg = lerp(anchor.containerColor, targetColor, morphProgress)
        val currentOffsetX = anchor.centerOffset.x * (1f - morphProgress)
        val currentOffsetY = anchor.centerOffset.y * (1f - morphProgress)
        val currentElevation = lerp(0.dp, 16.dp, morphProgress)

        val backdropAlpha = (morphProgress * 1.35f).coerceIn(0f, 1f)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = backdropAlpha))
                .edgeSwipeToDismiss(enabled = visible) { onDismiss() }
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = onDismiss
                ),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            currentOffsetX.roundToInt(),
                            currentOffsetY.roundToInt()
                        )
                    }
                    .size(width = currentWidth, height = currentHeight)
                    .shadow(
                        elevation = currentElevation,
                        shape = RoundedCornerShape(currentCorner)
                    )
                    .clip(RoundedCornerShape(currentCorner))
                    .background(currentBg, RoundedCornerShape(currentCorner))
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                        enabled = false
                    ) {},
                contentAlignment = Alignment.Center
            ) {
                val contentAlpha = if (morphProgress < 0.12f) 0f else ((morphProgress - 0.12f) / 0.88f).coerceIn(0f, 1f)
                val contentScale = 0.92f + 0.08f * morphProgress
                Box(
                    modifier = Modifier
                        .requiredSize(width = targetWidth, height = targetHeight)
                        .graphicsLayer {
                            alpha = contentAlpha
                            scaleX = contentScale
                            scaleY = contentScale
                        },
                    contentAlignment = Alignment.Center
                ) {
                    content()
                }

                if (morphProgress < 0.35f) {
                    val iconAlpha = ((0.35f - morphProgress) / 0.35f).coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .graphicsLayer {
                                alpha = iconAlpha
                                rotationZ = morphProgress * 120f
                                scaleX = 1f + morphProgress * 0.4f
                                scaleY = 1f + morphProgress * 0.4f
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        anchorContent()
                    }
                }
            }
        }
    }
}
