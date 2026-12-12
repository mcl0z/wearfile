package com.wearfile.mcl.ui.wear

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.remote.RemoteDownloads

@Composable
fun DownloadOverlay() {
    val status by RemoteDownloads.status.collectAsState()
    var confirmCancel by remember { mutableStateOf(false) }
    val s = status

    Box(Modifier.fillMaxSize()) {
        if (s != null) EdgeProgress(s)

        AnimatedVisibility(
            visible = s != null,
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it },
            exit = fadeOut(tween(200)) + slideOutVertically(tween(220)) { it },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            val shown = remember { mutableStateOf<RemoteDownloads.Status?>(null) }
            if (s != null) shown.value = s
            shown.value?.let { StatusPill(it) { if (it.result == null) confirmCancel = true } }
        }
    }

    if (confirmCancel) {
        WearConfirmDialog(
            title = stringResource(R.string.ssh_download_cancel_title),
            confirmText = stringResource(R.string.common_cancel_download),
            onConfirm = { RemoteDownloads.cancel(); confirmCancel = false },
            onDismiss = { confirmCancel = false }
        )
    }
}

@Composable
private fun StatusPill(s: RemoteDownloads.Status, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val round = LocalConfiguration.current.isScreenRound
    val tint = when (s.result) {
        RemoteDownloads.Result.FAILED, RemoteDownloads.Result.CANCELLED -> scheme.error
        else -> scheme.primary
    }
    Row(
        Modifier
            .padding(bottom = if (round) 16.dp else 8.dp)
            .fillMaxWidth(if (round) 0.62f else 0.8f)
            .background(scheme.surfaceContainer.copy(alpha = 0.96f), RoundedCornerShape(50))
            .border(1.dp, tint.copy(alpha = 0.55f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            when (s.result) {
                RemoteDownloads.Result.DONE -> Icons.Default.CheckCircle
                RemoteDownloads.Result.FAILED, RemoteDownloads.Result.CANCELLED -> Icons.Default.ErrorOutline
                else -> Icons.Default.Download
            },
            null, tint = tint, modifier = Modifier.width(14.dp)
        )
        Spacer(Modifier.width(5.dp))
        Text(
            s.name,
            color = scheme.onSurface, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(5.dp))
        Text(
            when (s.result) {
                RemoteDownloads.Result.DONE -> stringResource(R.string.ssh_download_done_short)
                RemoteDownloads.Result.FAILED -> stringResource(R.string.ssh_download_failed_short)
                RemoteDownloads.Result.CANCELLED -> stringResource(R.string.ssh_download_cancelled_short)
                else -> (if (s.progress >= 0f) "${(s.progress * 100).toInt()}%" else "…") +
                    if (s.queued > 0) " +${s.queued}" else ""
            },
            color = tint, fontSize = 10.sp, maxLines = 1
        )
    }
}

@Composable
private fun EdgeProgress(s: RemoteDownloads.Status) {
    val scheme = MaterialTheme.colorScheme
    val round = LocalConfiguration.current.isScreenRound
    val color = when (s.result) {
        RemoteDownloads.Result.FAILED, RemoteDownloads.Result.CANCELLED -> scheme.error
        else -> scheme.primary
    }
    val target = when {
        s.result != null -> 1f
        s.progress >= 0f -> s.progress
        else -> 0.25f
    }
    val progress by animateFloatAsState(target, tween(300, easing = LinearEasing), label = "dl_progress")
    val running = s.result == null
    val indeterminate = running && s.progress < 0f
    val phase: Float
    val spin: Float
    if (running) {
        val transition = rememberInfiniteTransition(label = "dl_run")
        phase = transition.animateFloat(
            0f, 1f,
            infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "dl_phase"
        ).value
        spin = transition.animateFloat(
            0f, 1f,
            infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart), label = "dl_spin"
        ).value
    } else {
        phase = 0f
        spin = 0f
    }

    val trackPath = remember { Path() }
    val segmentPath = remember { Path() }
    val pathMeasure = remember { PathMeasure() }

    Canvas(Modifier.fillMaxSize()) {
        val w = 4.dp.toPx()
        val inset = w / 2f
        val rectSize = Size(size.width - w, size.height - w)
        trackPath.reset()
        if (round) {
            trackPath.arcTo(
                androidx.compose.ui.geometry.Rect(Offset(inset, inset), rectSize),
                -90f, 359.9f, true
            )
        } else {
            val l = inset; val t = inset; val r = size.width - inset; val b = size.height - inset
            trackPath.moveTo(size.width / 2f, t)
            trackPath.lineTo(r, t); trackPath.lineTo(r, b); trackPath.lineTo(l, b); trackPath.lineTo(l, t)
            trackPath.lineTo(size.width / 2f, t)
        }
        pathMeasure.setPath(trackPath, false)
        val len = pathMeasure.length

        drawPath(trackPath, color.copy(alpha = 0.16f), style = Stroke(w, cap = StrokeCap.Round))

        segmentPath.reset()
        if (indeterminate) {
            val start = spin * len
            val span = len * 0.22f
            if (start + span <= len) pathMeasure.getSegment(start, start + span, segmentPath, true)
            else {
                pathMeasure.getSegment(start, len, segmentPath, true)
                pathMeasure.getSegment(0f, start + span - len, segmentPath, true)
            }
            drawPath(segmentPath, color, style = Stroke(w, cap = StrokeCap.Round))
        } else {
            pathMeasure.getSegment(0f, len * progress.coerceIn(0f, 1f), segmentPath, true)
            drawPath(segmentPath, color.copy(alpha = 0.78f), style = Stroke(w, cap = StrokeCap.Round))
            if (running) {
                val dash = 10.dp.toPx()
                drawPath(
                    segmentPath, Color.White.copy(alpha = 0.55f),
                    style = Stroke(w * 0.6f, cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash * 3.2f), -phase * dash * 4.2f))
                )
            }
        }
    }
}
