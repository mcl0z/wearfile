package com.wearfile.mcl.ui.theme

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.ColorScheme as WearColorScheme

enum class ThemeMode { LIGHT, DARK, SYSTEM }

data class AppColors(
    val brandBlue: Color,
    val topAppBarBg: Color,
    val background: Color,
    val cardSurface: Color,
    val darkText: Color,
    val subText: Color,
    val errorRed: Color,
    val border: Color,
    val isDark: Boolean
)

val LightAppColors = AppColors(
    brandBlue = Color(0xFF3F6B00),
    topAppBarBg = Color(0xFF3F6B00),
    background = Color(0xFFF4F6EF),
    cardSurface = Color(0xFFFFFFFF),
    darkText = Color(0xFF1B1D18),
    subText = Color(0xFF5E6358),
    errorRed = Color(0xFFE54E4E),
    border = Color(0xFFDDE2D5),
    isDark = false
)

val DarkAppColors = AppColors(
    brandBlue = Color(0xFFC1FF80),
    topAppBarBg = Color(0xFF1C1F21),
    background = Color(0xFF000000),
    cardSurface = Color(0xFF1C1F21),
    darkText = Color(0xFFF4F5F6),
    subText = Color(0xFFA8ABB3),
    errorRed = Color(0xFFEF4444),
    border = Color(0xFF42464A),
    isDark = true
)

val LocalAppColors = staticCompositionLocalOf { LightAppColors }

val WearFileShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF3F6B00),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC1FF80),
    onPrimaryContainer = Color(0xFF102000),
    secondary = Color(0xFF55624B),
    surface = Color(0xFFF9FAF4),
    onSurface = Color(0xFF1B1D18),
    surfaceVariant = Color(0xFFE3E8DA),
    onSurfaceVariant = Color(0xFF5E6358),
    background = Color(0xFFF4F6EF),
    onBackground = Color(0xFF1B1D18),
    outline = Color(0xFFDDE2D5)
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFFC1FF80),
    onPrimary = Color(0xFF102000),
    primaryContainer = Color(0xFF435333),
    onPrimaryContainer = Color(0xFFD9FFB0),
    secondary = Color(0xFFBCCBA9),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFF4F5F6),
    surfaceVariant = Color(0xFF1C1F21),
    onSurfaceVariant = Color(0xFFA8ABB3),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF4F5F6),
    outline = Color(0xFF42464A)
)

@Composable
private fun rememberIsDarkMode(): Boolean {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("wearfile_prefs", Context.MODE_PRIVATE) }

    var themeModeName by remember { mutableStateOf(prefs.getString("theme_mode", ThemeMode.DARK.name) ?: ThemeMode.DARK.name) }

    DisposableEffect(Unit) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "theme_mode") {
                themeModeName = prefs.getString("theme_mode", ThemeMode.DARK.name) ?: ThemeMode.DARK.name
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    return when (themeModeName) {
        ThemeMode.LIGHT.name -> false
        ThemeMode.DARK.name -> true
        else -> isSystemInDarkTheme()
    }
}

private val WearLightScheme = WearColorScheme(
    primary = Color(0xFF3F6B00),
    primaryDim = Color(0xFF2E5000),
    primaryContainer = Color(0xFFC1FF80),
    onPrimary = Color.White,
    onPrimaryContainer = Color(0xFF102000),
    secondary = Color(0xFF55624B),
    secondaryDim = Color(0xFF414D38),
    secondaryContainer = Color(0xFFD8E7C8),
    onSecondary = Color.White,
    onSecondaryContainer = Color(0xFF131F0B),
    tertiary = Color(0xFF386664),
    tertiaryDim = Color(0xFF254E4C),
    tertiaryContainer = Color(0xFFBBECE9),
    onTertiary = Color.White,
    onTertiaryContainer = Color(0xFF00201F),
    background = Color(0xFFF4F6EF),
    onBackground = Color(0xFF1B1D18),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFEEF1E8),
    surfaceContainerHigh = Color(0xFFE3E8DA),
    onSurface = Color(0xFF1B1D18),
    onSurfaceVariant = Color(0xFF5E6358),
    outline = Color(0xFFC4CABB),
    outlineVariant = Color(0xFFDDE2D5),
    error = Color(0xFFE54E4E),
    errorDim = Color(0xFFB3261E),
    errorContainer = Color(0xFFFFDAD6),
    onError = Color.White,
    onErrorContainer = Color(0xFF410E0B)
)

private val WearDarkScheme = WearColorScheme(
    primary = Color(0xFFC1FF80),
    primaryDim = Color(0xFFA6DC69),
    primaryContainer = Color(0xFF435333),
    onPrimary = Color(0xFF102000),
    onPrimaryContainer = Color(0xFFD9FFB0),
    secondary = Color(0xFFBCCBA9),
    secondaryDim = Color(0xFF9DAD8A),
    secondaryContainer = Color(0xFF2B3324),
    onSecondary = Color(0xFF16200D),
    onSecondaryContainer = Color(0xFFD8E7C8),
    tertiary = Color(0xFFA0D0CD),
    tertiaryDim = Color(0xFF82B2AF),
    tertiaryContainer = Color(0xFF1F3F3D),
    onTertiary = Color(0xFF00201F),
    onTertiaryContainer = Color(0xFFBBECE9),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF4F5F6),
    surfaceContainerLow = Color(0xFF121415),
    surfaceContainer = Color(0xFF1C1F21),
    surfaceContainerHigh = Color(0xFF26292C),
    onSurface = Color(0xFFF4F5F6),
    onSurfaceVariant = Color(0xFFA8ABB3),
    outline = Color(0xFF42464A),
    outlineVariant = Color(0xFF2E3235),
    error = Color(0xFFEF4444),
    errorDim = Color(0xFFB3261E),
    errorContainer = Color(0xFF5C1A16),
    onError = Color(0xFF2A0F0D),
    onErrorContainer = Color(0xFFFFDAD6)
)

@Composable
fun WearFileTheme(content: @Composable () -> Unit) {
    val isDark = rememberIsDarkMode()
    val colors = if (isDark) DarkAppColors else LightAppColors

    CompositionLocalProvider(LocalAppColors provides colors) {
        MaterialTheme(
            colorScheme = if (isDark) DarkScheme else LightScheme,
            shapes = WearFileShapes
        ) {
            androidx.wear.compose.material3.MaterialTheme(
                colorScheme = if (isDark) WearDarkScheme else WearLightScheme
            ) {
                Box(Modifier.fillMaxSize().background(colors.background)) { content() }
            }
        }
    }
}
