package com.wearfile.mcl.filemgr.ui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.FilledIconButton
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.player.IjkPlayerWrapper
import com.wearfile.mcl.player.OrbitPlayer
import kotlinx.coroutines.delay
import kotlin.math.max

private const val MAX_SCALE = 5f
private val SPEEDS = floatArrayOf(1f, 1.5f, 2f, 0.5f)
private const val MEDIA_INFO_VIDEO_RENDERING_START = 3

@Composable
fun VideoPlayerScreen(path: String, name: String, audioOnly: Boolean, onBack: () -> Unit) {
    val view = LocalView.current
    val scheme = MaterialTheme.colorScheme

    var player by remember { mutableStateOf<OrbitPlayer?>(null) }
    var surfaceHolder by remember { mutableStateOf<SurfaceHolder?>(null) }
    var prepared by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var ended by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var videoRatio by remember { mutableFloatStateOf(0f) }
    var speedIndex by remember { mutableIntStateOf(0) }

    var controlsShown by remember { mutableStateOf(true) }
    var touchTick by remember { mutableIntStateOf(0) }
    var seeking by remember { mutableStateOf(false) }
    var seekFraction by remember { mutableFloatStateOf(0f) }

    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    val playerState = rememberUpdatedState(player)

    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    val isResumedRef = remember { java.util.concurrent.atomic.AtomicBoolean(true) }
    val disposedRef = remember { java.util.concurrent.atomic.AtomicBoolean(false) }

    DisposableEffect(path) {
        disposedRef.set(false)
        val p: OrbitPlayer? = try {
            IjkPlayerWrapper()
        } catch (_: Throwable) {
            try { com.wearfile.mcl.player.SystemMediaPlayer() } catch (_: Throwable) { failed = true; null }
        }
        if (p != null) {
            p.setOption(OrbitPlayer.OPT_CATEGORY_PLAYER, "enable-accurate-seek", 1)
            p.setOption(OrbitPlayer.OPT_CATEGORY_PLAYER, "mediacodec", 1)
            p.setOption(OrbitPlayer.OPT_CATEGORY_FORMAT, "allowed_extensions", "ALL")
            p.setOnPreparedListener {
                if (disposedRef.get()) return@setOnPreparedListener
                duration = it.duration
                ready = true
                buffering = false
                if (isResumedRef.get()) {
                    it.start()
                    playing = true
                }
            }
            p.setOnCompletionListener { playing = false; ended = true }
            p.setOnErrorListener { _, _, _ -> failed = true; buffering = false; true }
            p.setOnInfoListener { _, what, _ ->
                when (what) {
                    OrbitPlayer.MEDIA_INFO_BUFFERING_START -> buffering = true
                    OrbitPlayer.MEDIA_INFO_BUFFERING_END, MEDIA_INFO_VIDEO_RENDERING_START -> buffering = false
                }
                true
            }
            p.setOnVideoSizeChangedListener { _, w, h, sarNum, sarDen ->
                if (w > 0 && h > 0) {
                    val sar = if (sarNum > 0 && sarDen > 0) sarNum.toFloat() / sarDen else 1f
                    videoRatio = w * sar / h
                }
            }
            runCatching { p.dataSource = path }.onFailure { failed = true }
        }
        player = p
        onDispose {
            disposedRef.set(true)
            player = null
            if (p != null) {
                runCatching {
                    p.setOnPreparedListener(null); p.setOnCompletionListener(null)
                    p.setOnErrorListener(null); p.setOnInfoListener(null); p.setOnVideoSizeChangedListener(null)
                    p.setDisplay(null)
                }
                Thread { runCatching { p.release() } }.start()
            }
        }
    }

    LaunchedEffect(player, surfaceHolder) {
        val p = player ?: return@LaunchedEffect
        if (prepared || failed) return@LaunchedEffect
        if (!audioOnly) {
            val h = surfaceHolder ?: return@LaunchedEffect
            p.setDisplay(h)
        }
        prepared = true
        runCatching { p.prepareAsync() }.onFailure { failed = true }
    }

    LaunchedEffect(player, ready, playing, seeking) {
        val p = player ?: return@LaunchedEffect
        while (ready && !seeking) {
            position = p.currentPosition
            if (!playing) break
            delay(400)
        }
    }

    val pinned = audioOnly || failed || ended || !playing
    LaunchedEffect(controlsShown, pinned, touchTick) {
        if (controlsShown && !pinned) {
            delay(3500)
            controlsShown = false
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        isResumedRef.set(true)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        isResumedRef.set(false)
        playerState.value?.takeIf { ready }?.pause()
        playing = false
    }

    fun togglePlay() {
        val p = player ?: return
        if (!ready || failed) return
        if (ended) {
            ended = false
            p.seekTo(0); position = 0
            p.start(); playing = true
        } else if (playing) {
            p.pause(); playing = false
        } else {
            p.start(); playing = true
        }
        touchTick++
    }

    fun seekBy(deltaMs: Long) {
        val p = player ?: return
        if (!ready) return
        val target = (p.currentPosition + deltaMs).coerceIn(0L, max(duration - 300, 0L))
        p.seekTo(target)
        position = target
        ended = false
        touchTick++
    }

    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {

        if (!audioOnly) {
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(h: SurfaceHolder) {
                                playerState.value?.setDisplay(h)
                                surfaceHolder = h
                            }
                            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) {}
                            override fun surfaceDestroyed(h: SurfaceHolder) {
                                playerState.value?.setDisplay(null)
                                surfaceHolder = null
                            }
                        })
                    }
                },
                update = {
                    it.scaleX = scale; it.scaleY = scale
                    it.translationX = offset.x; it.translationY = offset.y
                },
                modifier = if (videoRatio > 0f) {
                    (if (videoRatio >= 1f) Modifier.fillMaxWidth() else Modifier.fillMaxHeight()).aspectRatio(videoRatio)
                } else Modifier.fillMaxSize()
            )
        } else {
            Text(
                name, style = MaterialTheme.typography.labelMedium, color = scheme.onBackground,
                textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 52.dp, start = 30.dp, end = 30.dp)
            )
        }

        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { controlsShown = !controlsShown; touchTick++ },
                        onDoubleTap = { togglePlay() }
                    )
                }
                .pointerInput(audioOnly) {
                    if (audioOnly) return@pointerInput
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val multi = event.changes.count { it.pressed } > 1
                            if (multi || scale > 1.01f) {
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                if (zoom != 1f || pan != Offset.Zero) {
                                    val next = (scale * zoom).coerceIn(1f, MAX_SCALE)
                                    scale = next
                                    val maxX = size.width * (next - 1f) / 2f
                                    val maxY = size.height * (next - 1f) / 2f
                                    offset = Offset(
                                        (offset.x + pan.x).coerceIn(-maxX, maxX),
                                        (offset.y + pan.y).coerceIn(-maxY, maxY)
                                    )
                                    if (next <= 1.01f) offset = Offset.Zero
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
        )

        if (buffering && !failed) {
            CircularProgressIndicator(modifier = Modifier.size(34.dp), strokeWidth = 3.dp)
        }

        if (failed) {
            Text(
                stringResource(R.string.player_error), color = scheme.error,
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 28.dp)
            )
        }

        AnimatedVisibility(
            visible = controlsShown || failed || audioOnly,
            enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()
        ) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (audioOnly) 0f else 0.45f))) {
                FilledTonalIconButton(
                    onClick = onBack,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp).size(36.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back), Modifier.size(20.dp))
                }

                if (!failed) {
                    Row(
                        Modifier.align(Alignment.Center).padding(top = if (audioOnly) 22.dp else 0.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalIconButton(onClick = { seekBy(-10_000) }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Default.Replay10, stringResource(R.string.cd_back10), Modifier.size(22.dp))
                        }
                        FilledIconButton(onClick = { togglePlay() }, modifier = Modifier.size(52.dp)) {
                            Icon(
                                when {
                                    ended -> Icons.Default.Replay
                                    playing -> Icons.Default.Pause
                                    else -> Icons.Default.PlayArrow
                                },
                                stringResource(
                                    when {
                                        ended -> R.string.cd_replay
                                        playing -> R.string.cd_pause
                                        else -> R.string.cd_play
                                    }
                                ),
                                Modifier.size(28.dp)
                            )
                        }
                        FilledTonalIconButton(onClick = { seekBy(10_000) }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Default.Forward10, stringResource(R.string.cd_forward10), Modifier.size(22.dp))
                        }
                    }
                }

                if (!failed) {
                    Column(
                        Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp).fillMaxWidth(0.62f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        ProgressBar(
                            fraction = if (seeking) seekFraction
                            else if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                            enabled = ready && duration > 0,
                            onSeekStart = { seeking = true; seekFraction = it; touchTick++ },
                            onSeekChange = { seekFraction = it; touchTick++ },
                            onSeekEnd = {
                                seeking = false
                                val target = (seekFraction * duration).toLong().coerceAtMost(max(duration - 300, 0L))
                                player?.seekTo(target)
                                position = target
                                ended = false
                            }
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val shown = if (seeking) (seekFraction * duration).toLong() else position
                            Text(
                                formatClock(shown) + " / " + formatClock(duration),
                                fontSize = 11.sp, color = Color.White, maxLines = 1
                            )
                            Text(
                                formatSpeed(SPEEDS[speedIndex]),
                                fontSize = 11.sp, color = scheme.primary, maxLines = 1,
                                modifier = Modifier
                                    .padding(start = 8.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        speedIndex = (speedIndex + 1) % SPEEDS.size
                                        runCatching { player?.setSpeed(SPEEDS[speedIndex]) }
                                        touchTick++
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProgressBar(
    fraction: Float,
    enabled: Boolean,
    onSeekStart: (Float) -> Unit,
    onSeekChange: (Float) -> Unit,
    onSeekEnd: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier
            .fillMaxWidth()
            .height(28.dp)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { onSeekStart((it.x / size.width).coerceIn(0f, 1f)) },
                    onDragEnd = { onSeekEnd() },
                    onDragCancel = { onSeekEnd() },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        onSeekChange((change.position.x / size.width).coerceIn(0f, 1f))
                    }
                )
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { pos ->
                    val f = (pos.x / size.width).coerceIn(0f, 1f)
                    onSeekStart(f); onSeekEnd()
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.28f))) {
            Box(Modifier.fillMaxWidth(fraction).height(6.dp).clip(CircleShape).background(scheme.primary))
        }
    }
}

private fun formatClock(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

private fun formatSpeed(speed: Float): String =
    if (speed == speed.toInt().toFloat()) "${speed.toInt()}x" else "${speed}x"
