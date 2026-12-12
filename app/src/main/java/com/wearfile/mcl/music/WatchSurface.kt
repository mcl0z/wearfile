package com.wearfile.mcl.music

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.wearfile.mcl.music.WatchBackground

@Composable
fun WatchSurface(
    modifier: Modifier = Modifier,
    pureBlack: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(if (pureBlack) WatchBackground else Color(0xFF101014)),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}
