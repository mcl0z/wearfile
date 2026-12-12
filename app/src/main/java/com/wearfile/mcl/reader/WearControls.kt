package com.wearfile.mcl.reader

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.hierarchicalFocusGroup
import androidx.wear.compose.foundation.requestFocusOnHierarchyActive
import androidx.wear.compose.foundation.rotary.rotaryScrollable
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.reader.SettingsManager
import com.wearfile.mcl.reader.AppPalette

@Composable
fun BottomEdgeBackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "返回"
) {
    EdgeButton(
        onClick = onClick,
        modifier = modifier,
        buttonSize = EdgeButtonSize.Small,
        colors = ButtonDefaults.buttonColors(
            containerColor = AppPalette.AccentDim,
            contentColor = Color.White
        )
    ) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun rememberScalingParams(): androidx.wear.compose.foundation.lazy.ScalingParams {
    val fisheyeEnabled = SettingsManager.fisheyeEffectState.value
    return remember(fisheyeEnabled) {
        if (fisheyeEnabled) {
            androidx.wear.compose.foundation.lazy.ScalingLazyColumnDefaults.scalingParams()
        } else {
            androidx.wear.compose.foundation.lazy.ScalingLazyColumnDefaults.scalingParams(
                edgeScale = 1.0f,
                edgeAlpha = 1.0f,
                minElementHeight = 1.0f,
                maxElementHeight = 1.0f,
                minTransitionArea = 0.1f,
                maxTransitionArea = 0.2f
            )
        }
    }
}

fun Modifier.rotaryFocusGroup(active: Boolean = true): Modifier =
    hierarchicalFocusGroup(active)

@Composable
fun rememberNativeRotaryBehavior(
    scrollableState: androidx.wear.compose.foundation.lazy.ScalingLazyListState,
    hapticFeedbackEnabled: Boolean = SettingsManager.rotaryHapticState.value
): androidx.wear.compose.foundation.rotary.RotaryScrollableBehavior =
    androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults.behavior(
        scrollableState = scrollableState,
        hapticFeedbackEnabled = hapticFeedbackEnabled
    )

@Composable
fun rememberNativeRotaryBehavior(
    scrollableState: ScrollableState,
    hapticFeedbackEnabled: Boolean = SettingsManager.rotaryHapticState.value
): androidx.wear.compose.foundation.rotary.RotaryScrollableBehavior =
    androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults.behavior(
        scrollableState = scrollableState,
        hapticFeedbackEnabled = hapticFeedbackEnabled
    )

fun Modifier.nativeRotaryScroll(
    focusRequester: FocusRequester,
    behavior: androidx.wear.compose.foundation.rotary.RotaryScrollableBehavior
): Modifier =
    requestFocusOnHierarchyActive()
        .rotaryScrollable(behavior = behavior, focusRequester = focusRequester)

@Composable
fun NativeRotaryColumn(
    modifier: Modifier = Modifier,
    horizontalAlignment: Alignment.Horizontal = Alignment.CenterHorizontally,
    content: @Composable ColumnScope.() -> Unit
) {
    val state = rememberScrollState()
    val focusRequester = remember { FocusRequester() }
    Column(
        modifier = modifier
            .nativeRotaryScroll(focusRequester, rememberNativeRotaryBehavior(state))
            .verticalScroll(state),
        horizontalAlignment = horizontalAlignment,
        content = content
    )
}

@Composable
fun rememberReadingRotaryBehavior(
    scrollableState: androidx.compose.foundation.gestures.ScrollableState,
    hapticFeedbackEnabled: Boolean = SettingsManager.rotaryHapticState.value
): androidx.wear.compose.foundation.rotary.RotaryScrollableBehavior {
    val readingFling = remember {
        object : androidx.compose.foundation.gestures.FlingBehavior {
            override suspend fun androidx.compose.foundation.gestures.ScrollScope.performFling(initialVelocity: Float): Float = 0f
        }
    }
    return androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults.behavior(
        scrollableState = scrollableState,
        flingBehavior = readingFling,
        hapticFeedbackEnabled = hapticFeedbackEnabled
    )
}

fun Float.roundToIntSafe(default: Int = 0): Int =
    if (isNaN() || isInfinite()) default else Math.round(this)

fun Double.roundToIntSafe(default: Int = 0): Int =
    if (isNaN() || isInfinite()) default else Math.round(this).toInt()

internal class LinearRotaryScrollController(
    private val scope: CoroutineScope,
    private val scrollableState: ScrollableState
) {
    private var pendingDelta = 0f
    private var animationJob: Job? = null

    fun scrollBy(delta: Float) {
        if (!delta.isFinite() || delta == 0f) return
        pendingDelta += delta
        if (animationJob?.isActive == true) return

        animationJob = scope.launch {
            while (pendingDelta.isFinite() && pendingDelta != 0f) {
                val distance = pendingDelta
                pendingDelta = 0f
                scrollableState.animateScrollBy(
                    value = distance,
                    animationSpec = tween(durationMillis = 120, easing = LinearEasing)
                )
            }
        }
    }

    fun cancel() {
        animationJob?.cancel()
        animationJob = null
        pendingDelta = 0f
    }
}

