package com.wearfile.mcl.music

import android.content.Context
import android.media.AudioManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.ArrowRightAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ProgressIndicatorDefaults
import androidx.wear.compose.material3.RadioButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Slider
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.HorizontalPagerScaffold
import androidx.wear.compose.material3.AnimatedPage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
private fun CoverPalette.animated(): CoverPalette {
    val spec = tween<Color>(700)
    return CoverPalette(
        accent = animateColorAsState(accent, spec, label = "p_accent").value,
        onAccent = animateColorAsState(onAccent, spec, label = "p_onAccent").value,
        container = animateColorAsState(container, spec, label = "p_container").value,
        onContainer = animateColorAsState(onContainer, spec, label = "p_onContainer").value,
        secondary = animateColorAsState(secondary, spec, label = "p_secondary").value,
        background = animateColorAsState(background, spec, label = "p_background").value,
        surface = animateColorAsState(surface, spec, label = "p_surface").value
    )
}

private fun PlayMode.icon() = when (this) {
    PlayMode.SEQUENTIAL -> Icons.Default.ArrowRightAlt
    PlayMode.LIST_LOOP -> Icons.Default.Repeat
    PlayMode.SINGLE_LOOP -> Icons.Default.RepeatOne
    PlayMode.SHUFFLE -> Icons.Default.Shuffle
}

@Composable
fun PlayerScreen(
    audioPlayer: AudioPlayer,
    appSettings: AppSettings,
    onBack: () -> Unit,
    onVibrate: () -> Unit = {}
) {
    val context = LocalContext.current
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val scope = rememberCoroutineScope()

    val song by audioPlayer.currentSong.collectAsState()
    val cover by audioPlayer.coverBitmap.collectAsState()
    val rawPalette by audioPlayer.palette.collectAsState()
    val pal = rawPalette.animated()
    val playing by audioPlayer.isPlaying.collectAsState()
    val buffering by audioPlayer.isBuffering.collectAsState()
    val posMs by audioPlayer.currentPositionMs.collectAsState()
    val durMs by audioPlayer.durationMs.collectAsState()
    val mode by audioPlayer.playMode.collectAsState()
    val lyrics by audioPlayer.lyrics.collectAsState()
    val lyricIdx by audioPlayer.currentLyricIndex.collectAsState()
    val failed by audioPlayer.failed.collectAsState()
    val queueItems by audioPlayer.queueItems.collectAsState()
    val queueIndex by audioPlayer.queueIndex.collectAsState()

    val pagerState = rememberPagerState(initialPage = 0) { 3 }
    var showMatch by remember { mutableStateOf(false) }
    var modeHint by remember { mutableStateOf<PlayMode?>(null) }

    LaunchedEffect(modeHint) {
        if (modeHint != null) { delay(1400); modeHint = null }
    }

    var volumeShown by remember { mutableStateOf(false) }
    var volumeFrac by remember { mutableFloatStateOf(0.5f) }
    var volumeJob by remember { mutableStateOf<Job?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    val cascadeRef = remember { mutableStateOf<LyricCascadeView?>(null) }
    LaunchedEffect(lyrics, appSettings.lyricFontSize, appSettings.lyricLineSpacing) {
        cascadeRef.value?.apply {
            setCustomLyricConfig(appSettings.lyricFontSize, appSettings.lyricLineSpacing, "sans-serif")
            setLyricsFromApp(lyrics, true)
            playIntroAnimation(true)
        }
    }
    LaunchedEffect(audioPlayer) { audioPlayer.currentPositionMs.collect { cascadeRef.value?.setCurrentTime(it) } }
    LaunchedEffect(pagerState.currentPage) {
        if (pagerState.currentPage == 1) {
            cascadeRef.value?.resetToCurrentPosition()
            cascadeRef.value?.playIntroAnimation(true)
        }
    }

    BackHandler(enabled = showMatch || pagerState.currentPage != 0) {
        if (showMatch) showMatch = false else scope.launch { pagerState.animateScrollToPage(0) }
    }

    val base = MaterialTheme.colorScheme
    MaterialTheme(
        colorScheme = base.copy(
            primary = pal.accent, onPrimary = pal.onAccent,
            primaryContainer = pal.container, onPrimaryContainer = pal.onContainer,
            secondaryContainer = pal.container, onSecondaryContainer = pal.onContainer,
            tertiary = pal.secondary, surfaceContainer = pal.surface, surfaceContainerHigh = pal.surface
        )
    ) {
    AppScaffold(timeText = {}) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(pal.background, Color.Black)))
        ) {
            CoverAmbientMotion(accentColor = pal.accent, intensity = appSettings.ambientMotionIntensity)

            HorizontalPagerScaffold(pagerState = pagerState) {
                HorizontalPager(state = pagerState) { page ->
                    AnimatedPage(pageIndex = page, pagerState = pagerState) {
                        when (page) {
                            0 -> PlayPage(
                                pal = pal, title = song?.title ?: "", artist = song?.artist.orEmpty(),
                                cover = cover, playing = playing, buffering = buffering, failed = failed,
                                posMs = posMs, durMs = durMs, mode = mode, modeHint = modeHint,
                                currentLyric = lyrics.getOrNull(lyricIdx)?.text.orEmpty(), hasLyrics = lyrics.isNotEmpty(),
                                onTogglePlay = { audioPlayer.togglePlayPause() },
                                onPrev = { audioPlayer.skipPrevious() },
                                onNext = { audioPlayer.skipNext() },
                                onMode = { audioPlayer.togglePlayMode(); modeHint = audioPlayer.playMode.value },
                                onLyrics = { scope.launch { pagerState.animateScrollToPage(1) } },
                                modifier = Modifier
                                    .focusRequester(focus)
                                    .focusable()
                                    .onRotaryScrollEvent { e ->
                                        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                        audioManager.adjustStreamVolume(
                                            AudioManager.STREAM_MUSIC,
                                            if (e.verticalScrollPixels > 0) AudioManager.ADJUST_LOWER else AudioManager.ADJUST_RAISE, 0
                                        )
                                        volumeFrac = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
                                        volumeShown = true
                                        volumeJob?.cancel()
                                        volumeJob = scope.launch { delay(1400); volumeShown = false }
                                        true
                                    }
                            )
                            1 -> LyricsPage(
                                pal = pal, hasLyrics = lyrics.isNotEmpty(), playing = playing,
                                appSettings = appSettings,
                                onMatch = { showMatch = true },
                                onSeek = { ms ->
                                    audioPlayer.seekTo(ms)
                                    if (!audioPlayer.isPlaying.value) audioPlayer.togglePlayPause()
                                },
                                onView = { v ->
                                    cascadeRef.value = v
                                    v.setLyricsFromApp(lyrics, true)
                                    v.setCurrentTime(audioPlayer.currentPositionMs.value)
                                    v.playIntroAnimation(true)
                                }
                            )
                            else -> QueuePage(
                                pal = pal, audioManager = audioManager, mode = mode,
                                posMs = posMs, durMs = durMs,
                                queue = queueItems, queueIndex = queueIndex,
                                onSeek = { audioPlayer.seekTo(it) },
                                onMode = { audioPlayer.setPlayMode(it) },
                                onMatch = { showMatch = true },
                                onPlayAt = { i ->
                                    audioPlayer.playAt(i)
                                    scope.launch { pagerState.animateScrollToPage(0) }
                                }
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = volumeShown,
                enter = fadeIn(tween(120)), exit = fadeOut(tween(300)),
                modifier = Modifier.fillMaxSize()
            ) {
                CircularProgressIndicator(
                    progress = { volumeFrac },
                    modifier = Modifier.fillMaxSize().padding(2.dp),
                    startAngle = 300f, endAngle = 60f,
                    colors = ProgressIndicatorDefaults.colors(indicatorColor = pal.accent, trackColor = pal.container.copy(alpha = 0.5f)),
                    strokeWidth = 6.dp
                )
            }

            AnimatedVisibility(
                visible = showMatch,
                enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.9f, animationSpec = tween(220)),
                exit = fadeOut(tween(160)) + scaleOut(targetScale = 0.94f, animationSpec = tween(160))
            ) {
                Box(Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 18.dp, vertical = 22.dp)) {
                    song?.let { s ->
                        LyricMatchContent(
                            song = s,
                            onDismiss = { showMatch = false },
                            onLyricMatched = { matched -> audioPlayer.applyCustomLyrics(s, matched); showMatch = false },
                            onVibrate = onVibrate
                        )
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun PlayPage(
    pal: CoverPalette,
    title: String, artist: String, cover: android.graphics.Bitmap?,
    playing: Boolean, buffering: Boolean, failed: Boolean,
    posMs: Long, durMs: Long, mode: PlayMode, modeHint: PlayMode?,
    currentLyric: String, hasLyrics: Boolean,
    onTogglePlay: () -> Unit, onPrev: () -> Unit, onNext: () -> Unit, onMode: () -> Unit, onLyrics: () -> Unit,
    modifier: Modifier = Modifier
) {
    val frac = if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f
    val animFrac by animateFloatAsState(frac, tween(250, easing = LinearEasing), label = "ring")

    val spin = rememberInfiniteTransition(label = "disc")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(18000, easing = LinearEasing), RepeatMode.Restart), label = "disc_angle")
    var frozen by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) { if (!playing) frozen = angle }
    val discAngle = if (playing) angle else frozen

    Box(modifier.fillMaxSize()) {
        CircularProgressIndicator(
            progress = { animFrac },
            modifier = Modifier.fillMaxSize().padding(1.dp),
            colors = ProgressIndicatorDefaults.colors(indicatorColor = pal.accent, trackColor = pal.container.copy(alpha = 0.45f)),
            strokeWidth = 3.dp
        )

        Column(
            Modifier.fillMaxSize().padding(top = 20.dp, bottom = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.fillMaxWidth(0.72f), horizontalAlignment = Alignment.CenterHorizontally) {
                AnimatedContent(
                    targetState = title.ifBlank { "…" },
                    transitionSpec = {
                        (fadeIn(tween(220)) + slideInHorizontally { it / 3 })
                            .togetherWith(fadeOut(tween(160)) + slideOutHorizontally { -it / 3 })
                    },
                    label = "title"
                ) { t ->
                    Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1500))
                }
                AnimatedContent(
                    targetState = when {
                        failed -> "播放失败"
                        modeHint != null -> modeHint.label
                        buffering -> "加载中…"
                        else -> artist
                    },
                    transitionSpec = { fadeIn(tween(160)).togetherWith(fadeOut(tween(120))) },
                    label = "subtitle"
                ) { t ->
                    Text(t, style = MaterialTheme.typography.labelSmall,
                        color = if (modeHint != null || failed) pal.accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }

            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                FilledTonalIconButton(
                    onClick = onPrev, modifier = Modifier.size(36.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = pal.container, contentColor = pal.onContainer)
                ) { Icon(Icons.Default.SkipPrevious, "上一首", Modifier.size(20.dp)) }

                Box(
                    Modifier.size(70.dp).clip(CircleShape).background(Color(0xFF101014))
                        .border(1.5.dp, if (playing) pal.accent.copy(alpha = 0.6f) else pal.container, CircleShape)
                        .clickable(onClick = onTogglePlay),
                    contentAlignment = Alignment.Center
                ) {
                    if (cover != null) {
                        Image(
                            bitmap = cover.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().padding(4.dp).clip(CircleShape).rotate(discAngle)
                        )
                    } else {
                        Box(Modifier.size(46.dp).clip(CircleShape).background(Brush.radialGradient(listOf(pal.accent, pal.container))))
                    }
                    val overlay by animateFloatAsState(if (playing) 0f else 1f, tween(180), label = "overlay")
                    if (overlay > 0.01f) {
                        Box(
                            Modifier.size(32.dp).graphicsLayer { alpha = overlay; scaleX = 0.6f + 0.4f * overlay; scaleY = 0.6f + 0.4f * overlay }
                                .clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)),
                            contentAlignment = Alignment.Center
                        ) { Icon(Icons.Default.PlayArrow, "播放", Modifier.size(20.dp), tint = Color.White) }
                    }
                }

                FilledTonalIconButton(
                    onClick = onNext, modifier = Modifier.size(36.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = pal.container, contentColor = pal.onContainer)
                ) { Icon(Icons.Default.SkipNext, "下一首", Modifier.size(20.dp)) }
            }

            FilledTonalIconButton(
                onClick = onMode, modifier = Modifier.size(32.dp),
                colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = pal.container, contentColor = pal.onContainer)
            ) { Icon(mode.icon(), mode.label, Modifier.size(18.dp)) }
        }
    }
}

@Composable
private fun LyricsPage(
    pal: CoverPalette, hasLyrics: Boolean, playing: Boolean, appSettings: AppSettings,
    onMatch: () -> Unit, onSeek: (Long) -> Unit, onView: (LyricCascadeView) -> Unit
) {
    Box(Modifier.fillMaxSize()) {
        if (!hasLyrics) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text("暂无歌词", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = onMatch,
                    colors = ButtonDefaults.buttonColors(containerColor = pal.accent, contentColor = pal.onAccent),
                    modifier = Modifier.fillMaxWidth(0.7f)
                ) { Text("手动匹配歌词", maxLines = 1) }
            }
        } else {
            AndroidView(
                factory = { ctx ->
                    LyricCascadeView(ctx, null).apply {
                        setPreviewEnabled(true)
                        setActiveColor(pal.accent.toArgb())
                        setCustomLyricConfig(appSettings.lyricFontSize, appSettings.lyricLineSpacing, "sans-serif")
                        setOnLyricSeekListener { ms -> onSeek(ms) }
                        setPlaybackRunning(playing)
                        onView(this)
                    }
                },
                update = { v ->
                    v.setActiveColor(pal.accent.toArgb())
                    v.setPlaybackRunning(playing)
                },
                modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp)
            )
            FilledTonalIconButton(
                onClick = onMatch,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 26.dp).size(32.dp),
                colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = pal.container, contentColor = pal.onContainer)
            ) { Icon(Icons.Default.Search, "匹配歌词", Modifier.size(18.dp)) }
        }
    }
}

@Composable
private fun QueuePage(
    pal: CoverPalette, audioManager: AudioManager, mode: PlayMode,
    posMs: Long, durMs: Long,
    queue: List<AudioPlayer.QueueItem>, queueIndex: Int,
    onSeek: (Long) -> Unit, onMode: (PlayMode) -> Unit, onMatch: () -> Unit, onPlayAt: (Int) -> Unit
) {
    val listState = rememberScalingLazyListState()
    val maxVol = remember { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var vol by remember { mutableFloatStateOf(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()) }
    var seeking by remember { mutableStateOf<Float?>(null) }

    ScreenScaffold(scrollState = listState) { padding ->
        ScalingLazyColumn(state = listState, contentPadding = padding, modifier = Modifier.fillMaxSize()) {
            item { ListHeader { Text("进度") } }
            item {
                val shown = seeking ?: if (durMs > 0) posMs.toFloat() else 0f
                Slider(
                    value = shown.coerceIn(0f, durMs.coerceAtLeast(1L).toFloat()),
                    onValueChange = { seeking = it },
                    valueRange = 0f..durMs.coerceAtLeast(1L).toFloat(),
                    steps = 19,
                    decreaseIcon = { Icon(Icons.Default.SkipPrevious, null) },
                    increaseIcon = { Icon(Icons.Default.SkipNext, null) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item { ListHeader { Text("音量") } }
            item {
                Slider(
                    value = vol, onValueChange = {
                        vol = it
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, it.toInt(), 0)
                    },
                    valueRange = 0f..maxVol.toFloat(), steps = (maxVol - 1).coerceAtLeast(0),
                    decreaseIcon = { Icon(Icons.Default.VolumeDown, null) },
                    increaseIcon = { Icon(Icons.Default.VolumeUp, null) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item { ListHeader { Text("播放模式") } }
            items(PlayMode.values().size) { i ->
                val m = PlayMode.values()[i]
                RadioButton(
                    selected = m == mode, onSelect = { onMode(m) },
                    label = { Text(m.label, maxLines = 1) },
                    icon = { Icon(m.icon(), null) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                FilledTonalButton(
                    onClick = onMatch, modifier = Modifier.fillMaxWidth(),
                    label = { Text("重新匹配歌词", maxLines = 1) },
                    icon = { Icon(Icons.Default.Search, null) }
                )
            }
            item { ListHeader { Text("本文件夹 · ${queue.size}") } }
            items(queue.size) { i ->
                val q = queue[i]
                val current = i == queueIndex
                Button(
                    onClick = { onPlayAt(i) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = if (current) ButtonDefaults.buttonColors(containerColor = pal.accent, contentColor = pal.onAccent)
                    else ButtonDefaults.filledTonalButtonColors(),
                    icon = { Icon(if (current) Icons.Default.PlayArrow else Icons.AutoMirrored.Filled.QueueMusic, null) },
                    label = { Text(q.name, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                )
            }
        }
    }
    LaunchedEffect(seeking) {
        val v = seeking ?: return@LaunchedEffect
        delay(350)
        onSeek(v.toLong())
        seeking = null
    }
}

private fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}
