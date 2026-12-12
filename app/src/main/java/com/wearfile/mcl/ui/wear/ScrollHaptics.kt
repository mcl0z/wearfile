package com.wearfile.mcl.ui.wear

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import cc.star0.wear.lib.miwearhaptics.WearHapticFeedbackConstantsCompat as Haptics
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop

@Composable
fun ScrollHaptics(state: ScalingLazyListState) {
    val view = LocalView.current
    val context = LocalContext.current
    fun buzz(effect: Haptics.Effect) {
        if (!ScrollHapticsPref.isEnabled(context)) return
        Haptics.getOrNull(effect, Haptics.Policy.XIAOMI_ONLY)?.let { view.performHapticFeedback(it) }
    }
    LaunchedEffect(state, view) {
        snapshotFlow { state.centerItemIndex }.distinctUntilChanged().drop(1).collect { buzz(Haptics.Effect.SCROLL_TICK) }
    }
    LaunchedEffect(state, view) {
        snapshotFlow { state.canScrollForward }.distinctUntilChanged().drop(1).collect { if (!it) buzz(Haptics.Effect.SCROLL_LIMIT) }
    }
    LaunchedEffect(state, view) {
        snapshotFlow { state.canScrollBackward }.distinctUntilChanged().drop(1).collect { if (!it) buzz(Haptics.Effect.SCROLL_LIMIT) }
    }
}

object ScrollHapticsPref {
    private const val KEY = "scroll_haptics"
    private fun prefs(c: android.content.Context) =
        c.getSharedPreferences("wearfile_prefs", android.content.Context.MODE_PRIVATE)

    fun isEnabled(c: android.content.Context): Boolean = prefs(c).getBoolean(KEY, true)
    fun setEnabled(c: android.content.Context, on: Boolean) = prefs(c).edit().putBoolean(KEY, on).apply()
}
