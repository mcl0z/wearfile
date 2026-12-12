package com.wearfile.mcl.music

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.cos
import kotlin.math.sin

data class MotionBlob(
    val sizeFactor: Float,
    val centerXFactor: Float,
    val centerYFactor: Float,
    val orbitX: Float,
    val orbitY: Float,
    val speed: Float,
    val color: Color
)

@Composable
fun CoverAmbientMotion(
    accentColor: Color = Color(0xFF10A37F),
    intensity: Float = 0.55f,
    modifier: Modifier = Modifier
) {
    if (intensity <= 0.01f) return

    val infiniteTransition = rememberInfiniteTransition(label = "ambient_motion")
    val elapsed by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1000f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 60000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "elapsed"
    )

    val secondaryColor = remember(accentColor) {
        Color(
            red = (accentColor.red * 0.7f + 0.1f).coerceIn(0f, 1f),
            green = (accentColor.green * 0.85f).coerceIn(0f, 1f),
            blue = (accentColor.blue * 0.9f + 0.1f).coerceIn(0f, 1f),
            alpha = 1.0f
        )
    }

    val blobs = remember(accentColor) {
        listOf(
            MotionBlob(sizeFactor = 0.55f, centerXFactor = 0.35f, centerYFactor = 0.35f, orbitX = 0.10f, orbitY = 0.12f, speed = 0.25f, color = accentColor),
            MotionBlob(sizeFactor = 0.65f, centerXFactor = 0.65f, centerYFactor = 0.55f, orbitX = 0.12f, orbitY = 0.10f, speed = 0.30f, color = secondaryColor),
            MotionBlob(sizeFactor = 0.50f, centerXFactor = 0.50f, centerYFactor = 0.75f, orbitX = 0.14f, orbitY = 0.11f, speed = 0.20f, color = accentColor.copy(alpha = 0.8f))
        )
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val maxDim = maxOf(w, h)

        for ((index, blob) in blobs.withIndex()) {
            val angle = elapsed * blob.speed + index * 1.8f
            val cx = (blob.centerXFactor + cos(angle.toDouble()).toFloat() * blob.orbitX) * w
            val cy = (blob.centerYFactor + sin(angle.toDouble()).toFloat() * blob.orbitY) * h
            val radius = maxDim * blob.sizeFactor

            val blobAlpha = (0.24f * intensity).coerceIn(0.04f, 0.42f)
            val brush = Brush.radialGradient(
                colors = listOf(blob.color.copy(alpha = blobAlpha), Color.Transparent),
                center = Offset(cx, cy),
                radius = radius
            )

            drawCircle(brush = brush, center = Offset(cx, cy), radius = radius)
        }
    }
}
