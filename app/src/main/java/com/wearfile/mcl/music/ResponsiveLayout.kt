package com.wearfile.mcl.music

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.width
import com.wearfile.mcl.music.AppSettings

import androidx.compose.ui.platform.LocalContext

data class ResponsiveDimensions(
    val isRound: Boolean,
    val screenWidth: Dp,
    val screenHeight: Dp,
    val contentWidth: Dp,
    val paddingTop: Dp,
    val paddingBottom: Dp,
    val horizontalPadding: Dp,
    val headerHeight: Dp,
    val cardRadius: Dp
)

@Composable
fun rememberResponsiveDimensions(): ResponsiveDimensions {
    val context = LocalContext.current
    val appSettings = remember(context) { AppSettings(context) }
    return rememberResponsiveDimensions(appSettings)
}

@Composable
fun rememberResponsiveDimensions(appSettings: AppSettings): ResponsiveDimensions {
    val config = LocalConfiguration.current
    val scale = if (appSettings.dpiScale > 0.01f) appSettings.dpiScale else 1.0f
    val screenWidth = (config.screenWidthDp / scale).dp
    val screenHeight = (config.screenHeightDp / scale).dp
    val isRound = when (appSettings.screenShape) {
        AppSettings.SHAPE_ROUND -> true
        AppSettings.SHAPE_SQUARE -> false
        else -> config.isScreenRound
    }

    return remember(appSettings.screenShape, appSettings.paddingTop, appSettings.paddingBottom, screenWidth, screenHeight, appSettings.dpiScale) {
        val contentWidth = if (isRound) {
            (screenWidth * 0.72f).coerceIn(136.dp, screenWidth - 36.dp)
        } else {
            (screenWidth * 0.88f).coerceIn(150.dp, screenWidth - 16.dp)
        }

        val baseTop = if (isRound) (screenHeight * 0.13f).coerceIn(22.dp, 40.dp) else (screenHeight * 0.08f).coerceIn(12.dp, 24.dp)
        val baseBottom = if (isRound) (screenHeight * 0.13f).coerceIn(22.dp, 40.dp) else (screenHeight * 0.08f).coerceIn(12.dp, 24.dp)

        val pTop = if (isRound) {
            maxOf(appSettings.paddingTop.dp, baseTop)
        } else {
            appSettings.paddingTop.dp
        }

        val pBottom = if (isRound) {
            maxOf(appSettings.paddingBottom.dp, baseBottom)
        } else {
            appSettings.paddingBottom.dp
        }

        val hPadding = if (isRound) 16.dp else 10.dp
        val headerH = (screenHeight * 0.12f).coerceIn(26.dp, 34.dp)
        val radius = if (isRound) 13.dp else 10.dp

        ResponsiveDimensions(
            isRound = isRound,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            contentWidth = contentWidth,
            paddingTop = pTop,
            paddingBottom = pBottom,
            horizontalPadding = hPadding,
            headerHeight = headerH,
            cardRadius = radius
        )
    }
}

fun Modifier.responsiveContentWidth(responsive: ResponsiveDimensions): Modifier {
    return this.width(responsive.contentWidth)
}
