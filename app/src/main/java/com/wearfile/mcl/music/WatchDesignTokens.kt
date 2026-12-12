package com.wearfile.mcl.music

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

data class WatchSpacingTokens(
    val distance2: Dp,
    val distance4: Dp,
    val distance6: Dp,
    val distance8: Dp,
    val distance10: Dp,
    val distance12: Dp,
    val distance16: Dp,
    val distance20: Dp,
    val contentHorizontal: Dp,
    val contentHorizontalWide: Dp
)

data class WatchShapeTokens(
    val buttonDefaultRadius: Dp,
    val cardNormalRadius: Dp
)

data class WatchSizeTokens(
    val listItemHeight: Dp,
    val playButtonSize: Dp,
    val smallIconSize: Dp
)

data class WatchLayoutTokens(
    val safePadding: Dp,
    val safeVerticalPadding: Dp,
    val actionButtonWidth: Dp,
    val actionButtonHeight: Dp,
    val maxCardWidth: Dp
)

data class WatchTokens(
    val spacing: WatchSpacingTokens,
    val shapes: WatchShapeTokens,
    val sizes: WatchSizeTokens,
    val layout: WatchLayoutTokens
)

private val BaseWatchTokens = WatchTokens(
    spacing = WatchSpacingTokens(
        distance2 = 2.dp,
        distance4 = 4.dp,
        distance6 = 6.dp,
        distance8 = 8.dp,
        distance10 = 10.dp,
        distance12 = 12.dp,
        distance16 = 16.dp,
        distance20 = 20.dp,
        contentHorizontal = 10.dp,
        contentHorizontalWide = 14.dp
    ),
    shapes = WatchShapeTokens(
        buttonDefaultRadius = 24.dp,
        cardNormalRadius = 16.dp
    ),
    sizes = WatchSizeTokens(
        listItemHeight = 44.dp,
        playButtonSize = 46.dp,
        smallIconSize = 20.dp
    ),
    layout = WatchLayoutTokens(
        safePadding = 12.dp,
        safeVerticalPadding = 10.dp,
        actionButtonWidth = 190.dp,
        actionButtonHeight = 36.dp,
        maxCardWidth = 200.dp
    )
)

private val RoundWatchTokens = WatchTokens(
    spacing = BaseWatchTokens.spacing,
    shapes = BaseWatchTokens.shapes,
    sizes = BaseWatchTokens.sizes,
    layout = BaseWatchTokens.layout.copy(
        safePadding = 20.dp,
        safeVerticalPadding = 24.dp,
        actionButtonWidth = 162.dp,
        actionButtonHeight = 36.dp,
        maxCardWidth = 168.dp
    )
)

@Composable
fun rememberWatchTokens(): WatchTokens {
    val isRound = LocalConfiguration.current.isScreenRound
    return watchTokensFor(isRound)
}

@Composable
fun rememberIsRoundWatch(): Boolean = LocalConfiguration.current.isScreenRound

fun watchTokensFor(isRound: Boolean): WatchTokens {
    return if (isRound) RoundWatchTokens else BaseWatchTokens
}

object WatchDimens {
    val actionButtonWidth: Dp = 162.dp
    val buttonRadius: Dp = 24.dp
    val cardRadius: Dp = 16.dp
    val safeVerticalPadding: Dp = 24.dp
    val safeHorizontalPadding: Dp = 20.dp
}
