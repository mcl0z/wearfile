package com.wearfile.mcl.reader

import android.app.Activity
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.input.key.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.foundation.requestFocusOnHierarchyActive
import androidx.wear.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import com.wearfile.mcl.reader.*
import com.wearfile.mcl.reader.AppPalette
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

private data class LoadedReaderChapter(
    val index: Int,
    val id: String,
    val title: String,
    val content: String,
    val groups: List<List<String>>
)

private data class VisibleReaderPosition(
    val chapterIndex: Int,
    val progress: Float,
    val itemIndex: Int,
    val scrollOffset: Int
)

@Composable
fun ReaderScreen(
    bookId: String,
    chapterId: String,
    chapterTitle: String,
    bookTitle: String,
    source: String = "qimao",
    isLocal: Boolean = false,
    onBack: () -> Unit = {},
    onAudiobookClick: ((Int) -> Unit)? = null,
    onBookDetailClick: (() -> Unit)? = null,
    @Suppress("UNUSED_PARAMETER") onPrevChapter: (() -> Unit)? = null,
    @Suppress("UNUSED_PARAMETER") onNextChapter: (() -> Unit)? = null
) {
    val ctx = LocalContext.current
    var loading by remember { mutableStateOf(true) }

    var fontSizeSp by remember { mutableIntStateOf(SettingsManager.getReaderFontSizeSp(ctx)) }
    var lineSpacingRatio by remember { mutableFloatStateOf(SettingsManager.getReaderLineSpacingRatio(ctx)) }
    var letterSpacingSp by remember { mutableFloatStateOf(SettingsManager.getReaderLetterSpacing(ctx)) }
    var readerBrightness by remember { mutableIntStateOf(SettingsManager.getReaderBrightness(ctx)) }
    var bgTheme by remember { mutableStateOf(SettingsManager.getReaderBgTheme(ctx)) }
    var readerFont by remember { mutableStateOf(SettingsManager.getReaderFont(ctx)) }
    var fontColorMode by remember { mutableStateOf(SettingsManager.getReaderFontColor(ctx)) }
    var customColor by remember { mutableStateOf(SettingsManager.getReaderCustomColor(ctx)) }

    var showOverlay by remember { mutableStateOf(false) }
    var showFakeWatchface by remember { mutableStateOf(false) }

    val listState = rememberScalingLazyListState()
    val drawerListState = rememberScalingLazyListState()
    val rotarySensitivity = SettingsManager.rotarySensitivityState.intValue / 100f
    val rotaryHaptic by SettingsManager.rotaryHapticState
    val readerRotaryMode by SettingsManager.readerRotaryModeState
    val rotaryPage = true
    val systemRotaryBehavior = rememberNativeRotaryBehavior(listState, rotaryHaptic)
    val systemDrawerRotaryBehavior = rememberNativeRotaryBehavior(drawerListState, rotaryHaptic)
    val focusRequester = remember { FocusRequester() }
    val drawerFocusRequester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    val tapWindow = remember { mutableListOf<Pair<Long, Float>>() }

    val hapticFeedback = LocalHapticFeedback.current
    val localView = LocalView.current
    var hapticAccumulator by remember { mutableFloatStateOf(0f) }

    fun performRotaryHaptic(delta: Float) {
        if (!rotaryHaptic) return
        hapticAccumulator += kotlin.math.abs(delta)
        if (hapticAccumulator >= 20f) {
            hapticAccumulator = 0f
            try {
                if (!localView.performHapticFeedback(18)) {
                    localView.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                }
            } catch (_: Throwable) {
                try {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                } catch (_: Throwable) {}
            }
        }
    }

    fun handleRotaryScroll(rawDelta: Float): Boolean {
        if (rawDelta == 0f || !rawDelta.isFinite()) return false
        val delta = rawDelta * rotarySensitivity
        scope.launch { listState.dispatchRawDelta(delta) }
        performRotaryHaptic(delta)
        return true
    }

    fun handleDrawerRotaryScroll(rawDelta: Float): Boolean {
        if (rawDelta == 0f || !rawDelta.isFinite()) return false
        scope.launch { drawerListState.dispatchRawDelta(rawDelta) }
        performRotaryHaptic(rawDelta)
        return true
    }

    DisposableEffect(rotaryPage, rotarySensitivity, rotaryHaptic, readerRotaryMode, showOverlay) {
        if (readerRotaryMode == ReaderRotaryMode.SYSTEM) {
            RotaryScrollDispatcher.onRotaryScroll = null
        } else if (showOverlay) {
            RotaryScrollDispatcher.onRotaryScroll = { rawDelta ->
                handleDrawerRotaryScroll(rawDelta)
            }
        } else if (rotaryPage) {
            RotaryScrollDispatcher.onRotaryScroll = { rawDelta ->
                handleRotaryScroll(rawDelta)
            }
        } else {
            RotaryScrollDispatcher.onRotaryScroll = null
        }
        onDispose {
            RotaryScrollDispatcher.onRotaryScroll = null
        }
    }

    LaunchedEffect(showOverlay, loading, rotaryPage, readerRotaryMode, showFakeWatchface) {
        if (showFakeWatchface || readerRotaryMode == ReaderRotaryMode.SYSTEM) return@LaunchedEffect
        if (showOverlay) {
            kotlinx.coroutines.delay(50)
            try {
                drawerFocusRequester.requestFocus()
            } catch (_: Throwable) {}
        } else if (rotaryPage && !loading) {
            kotlinx.coroutines.delay(80)
            repeat(8) {
                try {
                    if (focusRequester.requestFocus()) return@LaunchedEffect
                } catch (_: Throwable) {}
                kotlinx.coroutines.delay(120)
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, rotaryPage, readerRotaryMode, showOverlay, showFakeWatchface) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (rotaryPage && readerRotaryMode == ReaderRotaryMode.LINEAR && !showOverlay && !showFakeWatchface) {
                    scope.launch {
                        kotlinx.coroutines.delay(120)
                        try { focusRequester.requestFocus() } catch (_: Throwable) {}
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val volumeKeyPage by SettingsManager.volumeKeyPageState
    val pageScrollState = remember(listState) {
        ScrollableState { delta -> listState.dispatchRawDelta(delta) }
    }
    fun pageTurn(direction: Float) {
        val vh = listState.layoutInfo.viewportSize.height
        if (vh <= 0) return
        scope.launch { pageScrollState.animateScrollBy(vh * 0.9f * direction) }
    }

    DisposableEffect(volumeKeyPage) {
        if (volumeKeyPage) {
            VolumeKeyPager.onPage = { dir -> pageTurn(dir) }
        } else {
            VolumeKeyPager.onPage = null
        }
        onDispose { VolumeKeyPager.onPage = null }
    }

    var keepScreenOn by remember { mutableStateOf(SettingsManager.getKeepScreenOn(ctx)) }
    var autoRead by remember { mutableStateOf(false) }
    var autoReadInterval by remember { mutableIntStateOf(SettingsManager.getAutoReadInterval(ctx)) }
    var autoReadScrollDistance by remember { mutableIntStateOf(SettingsManager.getAutoReadScrollDistance(ctx)) }
    var continuousScroll by remember { mutableStateOf(SettingsManager.getContinuousScroll(ctx)) }
    val disablePageAnim by remember { mutableStateOf(SettingsManager.getDisablePageAnim(ctx)) }
    var sherpaErrorDialog by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = showOverlay || sherpaErrorDialog != null) {
        if (sherpaErrorDialog != null) {
            sherpaErrorDialog = null
        } else if (showOverlay) {
            showOverlay = false
        }
    }

    var allChapters by remember(bookId, isLocal) { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var currentChapterIdx by remember(bookId, isLocal) { mutableIntStateOf(0) }
    var loadedChapterList by remember(bookId, isLocal) { mutableStateOf(false) }
    var loadedChapters by remember(bookId, isLocal) { mutableStateOf<Map<Int, LoadedReaderChapter>>(emptyMap()) }
    var chapterLoadErrors by remember(bookId, isLocal) { mutableStateOf<Map<Int, String>>(emptyMap()) }
    val chapterLoadMutex = remember(bookId, isLocal) { Mutex() }
    val chapterRetryAfter = remember(bookId, isLocal) { mutableMapOf<Int, Long>() }
    var retryingChapters by remember(bookId, isLocal) { mutableStateOf(false) }
    var initialPositionRestored by remember(bookId, chapterId) { mutableStateOf(false) }

    var currentChapterId by remember(chapterId) { mutableStateOf(chapterId) }
    var currentChapterTitle by remember(chapterTitle) { mutableStateOf(chapterTitle) }
    var forceChapterTop by remember { mutableStateOf(false) }
    val content = loadedChapters[currentChapterIdx]?.content.orEmpty()

    var bookSource by remember(source) { mutableStateOf(source) }

    val hasPrev = currentChapterIdx > 0 && allChapters.isNotEmpty()
    val hasNext = currentChapterIdx >= 0 && currentChapterIdx < allChapters.size - 1

    val localOnPrevChapter: (() -> Unit)? = if (hasPrev) {
        {
            val prevIdx = currentChapterIdx - 1
            val prevChapter = allChapters[prevIdx]
            forceChapterTop = true
            currentChapterIdx = prevIdx
            currentChapterId = prevChapter.first
            currentChapterTitle = prevChapter.second
        }
    } else null

    val localOnNextChapter: (() -> Unit)? = if (hasNext) {
        {
            val nextIdx = currentChapterIdx + 1
            val nextChapter = allChapters[nextIdx]
            forceChapterTop = true
            currentChapterIdx = nextIdx
            currentChapterId = nextChapter.first
            currentChapterTitle = nextChapter.second
        }
    } else null

    val currentOnNext by rememberUpdatedState(localOnNextChapter)

    suspend fun loadReaderChapter(index: Int): LoadedReaderChapter? {
        val chapter = allChapters.getOrNull(index) ?: return null
        val text = if (isLocal) {
            withContext(Dispatchers.IO) { LocalLibrary.getChapterContent(ctx, bookId, index) ?: "" }
        } else {
            throw java.io.IOException("仅支持本地书籍")
        }
        if (text.isBlank()) throw java.io.IOException("章节正文为空，请稍后重试")
        return LoadedReaderChapter(
            index = index,
            id = chapter.first,
            title = chapter.second.ifBlank { "第${index + 1}章" },
            content = text,
            groups = text.split("\n").filter { it.isNotBlank() }.chunked(1)
        )
    }

    suspend fun ensureChapterWindow(centerIndex: Int, retry: Boolean = false): Boolean = chapterLoadMutex.withLock {
        if (allChapters.isEmpty()) return@withLock false
        val now = android.os.SystemClock.elapsedRealtime()
        val skipped = if (retry) emptySet() else chapterRetryAfter.filterValues { it > now }.keys
        val result = loadReaderChapterWindow(centerIndex, allChapters.lastIndex, loadedChapters, skipped) { index ->
            loadReaderChapter(index) ?: throw java.io.IOException("章节不存在")
        }
        loadedChapters = result.chapters
        val errors = chapterLoadErrors.toMutableMap()
        result.chapters.keys.forEach { index ->
            errors.remove(index)
            chapterRetryAfter.remove(index)
        }
        result.failures.forEach { (index, error) ->
            errors[index] = ErrorUtils.friendly(error)
            chapterRetryAfter[index] = android.os.SystemClock.elapsedRealtime() + 10_000L
        }
        chapterLoadErrors = errors.toMap()
        centerIndex in result.chapters
    }

    fun chapterAtItemIndex(itemIndex: Int, chapters: List<LoadedReaderChapter>): Pair<Int, Float>? {
        var cursor = 0
        for (chapter in chapters.sortedBy { it.index }) {
            val count = 1 + chapter.groups.size + 1
            if (itemIndex < cursor + count) {
                val groupIndex = (itemIndex - cursor - 1).coerceIn(0, chapter.groups.size)
                val progress = if (chapter.groups.isEmpty()) 0f else (groupIndex.toFloat() / chapter.groups.size).coerceIn(0f, 1f)
                return chapter.index to progress
            }
            cursor += count
        }
        return null
    }

    fun visiblePosition(chapters: List<LoadedReaderChapter>): VisibleReaderPosition? {
        val centerItemIndex = listState.centerItemIndex
        var cursor = 0
        for (chapter in chapters) {
            val count = 1 + chapter.groups.size + 1
            if (centerItemIndex < cursor + count) {
                val localItemIndex = (centerItemIndex - cursor).coerceIn(0, count - 1)
                val groupIndex = (localItemIndex - 1).coerceIn(0, chapter.groups.size)
                val progress = if (chapter.groups.isEmpty()) 0f
                else {
                    val p = groupIndex.toFloat() / chapter.groups.size
                    if (p.isNaN() || p.isInfinite()) 0f else p.coerceIn(0f, 1f)
                }
                return VisibleReaderPosition(
                    chapter.index,
                    progress,
                    localItemIndex,
                    listState.centerItemScrollOffset
                )
            }
            cursor += count
        }
        val lastChapter = chapters.lastOrNull()
        if (lastChapter != null && centerItemIndex >= cursor) {
            return VisibleReaderPosition(
                lastChapter.index,
                1f,
                lastChapter.groups.size + 1,
                0
            )
        }
        return null
    }

    fun itemIndexForChapterProgress(chapterIndex: Int, progress: Float, chapters: List<LoadedReaderChapter>): Int {
        var cursor = 0
        for (chapter in chapters) {
            if (chapter.index == chapterIndex) {
                val groupIndex = (progress.coerceIn(0f, 0.95f) * chapter.groups.size).toInt().coerceAtLeast(0)
                return cursor + 1 + groupIndex
            }
            cursor += 1 + chapter.groups.size + 1
        }
        return 0
    }

    fun itemIndexForChapterItem(chapterIndex: Int, itemIndex: Int, chapters: List<LoadedReaderChapter>): Int {
        var cursor = 0
        for (chapter in chapters) {
            val count = 1 + chapter.groups.size + 1
            if (chapter.index == chapterIndex) return cursor + itemIndex.coerceIn(0, count - 1)
            cursor += count
        }
        return 0
    }

    val activity = ctx as? Activity
    LaunchedEffect(keepScreenOn) {
        activity?.window?.apply {
            if (keepScreenOn) addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    DisposableEffect(activity) {
        val window = activity?.window
        val originalBrightness = window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        onDispose {
            window?.attributes = window?.attributes?.apply { screenBrightness = originalBrightness }
        }
    }

    LaunchedEffect(readerBrightness) {
        activity?.let { act ->
            val lp = act.window.attributes
            lp.screenBrightness = if (readerBrightness <= 0) {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            } else {
                (readerBrightness / 100f).coerceIn(0.02f, 1f)
            }
            act.window.attributes = lp
        }
    }

    var isForeground by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            isForeground = event == Lifecycle.Event.ON_RESUME || event == Lifecycle.Event.ON_START
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(showOverlay, showFakeWatchface) {
        if (showOverlay || showFakeWatchface) {
            if (autoRead) {
                autoRead = false
                SettingsManager.setAutoRead(ctx, false)
            }
        }
    }

    LaunchedEffect(autoRead, continuousScroll, initialPositionRestored) {
        if (!autoRead || !initialPositionRestored) return@LaunchedEffect
        val density = ctx.resources.displayMetrics.density

        while (loading || content.isBlank() || !initialPositionRestored) {
            if (!autoRead) return@LaunchedEffect
            delay(100)
        }
        while (listState.layoutInfo.totalItemsCount <= 1) {
            delay(50)
        }

        if (continuousScroll) {
            val speed = autoReadScrollDistance.coerceIn(20, 500) * density / 60f
            var bottomConfirm = 0
            while (autoRead) {
                if (!isForeground || showOverlay || showFakeWatchface) { delay(100); continue }
                try {
                    listState.dispatchRawDelta(speed)
                } catch (_: Exception) { delay(100); continue }
                delay(16)
                if (!listState.canScrollForward) {
                    bottomConfirm++
                    if (bottomConfirm > 3) {
                        com.wearfile.mcl.reader.AppToast.show(ctx, "已到全书末尾")
                        autoRead = false
                        SettingsManager.setAutoRead(ctx, false)
                        break
                    }
                } else {
                    bottomConfirm = 0
                }
            }
        } else {
            while (autoRead) {
                delay((autoReadInterval * 1000L).coerceAtLeast(1000L))
                if (!isForeground || !autoRead || showOverlay || showFakeWatchface) continue
                val scrollPx = autoReadScrollDistance.coerceIn(20, 500) * density
                try {
                    val steps = (scrollPx / 12).toInt().coerceIn(3, 30)
                    val stepPx = scrollPx / steps
                    for (i in 0 until steps) {
                        if (!autoRead || showOverlay || showFakeWatchface) break
                        listState.dispatchRawDelta(stepPx)
                        delay(16)
                    }
                    delay(100)
                } catch (_: Exception) { delay(100); continue }
                if (!listState.canScrollForward) {
                    com.wearfile.mcl.reader.AppToast.show(ctx, "已到全书末尾")
                    autoRead = false
                    SettingsManager.setAutoRead(ctx, false)
                    break
                }
            }
        }
    }

    var atBottom by remember { mutableStateOf(false) }
    var countdownSecs by remember { mutableIntStateOf(0) }

    LaunchedEffect(bookId, isLocal) {
        loading = true
        loadedChapterList = false
        atBottom = false
        countdownSecs = 0
        loadedChapters = emptyMap()
        chapterLoadErrors = emptyMap()
        chapterRetryAfter.clear()

        try {
            if (allChapters.isEmpty()) {
                allChapters = if (isLocal) {
                    withContext(Dispatchers.IO) {
                        LocalLibrary.getChapters(ctx, bookId)
                            .mapIndexed { i, ch -> i.toString() to ch.title }
                    }
                } else {
                    emptyList()
                }
            }

            if (isLocal && allChapters.isNotEmpty()) {
                val matchIdx = allChapters.indexOfFirst { it.first == currentChapterId }
                if (matchIdx < 0) {
                    val titleMatch = if (currentChapterTitle == "_") -1 else
                        allChapters.indexOfFirst { it.second == currentChapterTitle }
                    val correctedIdx = if (titleMatch >= 0) titleMatch else 0
                    currentChapterId = allChapters[correctedIdx].first
                    currentChapterTitle = allChapters[correctedIdx].second
                }
            }

            currentChapterIdx = allChapters.indexOfFirst { it.first == currentChapterId }
            if (currentChapterIdx < 0) currentChapterIdx = 0
            val realTitle = allChapters.getOrNull(currentChapterIdx)?.second
            if (realTitle != null && realTitle.isNotEmpty() && currentChapterTitle == "_") {
                currentChapterTitle = realTitle
            }
            loadedChapterList = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            allChapters = listOf(currentChapterId to currentChapterTitle)
            currentChapterIdx = 0
            loadedChapterList = true
        }

        try {
            bookSource = withContext(Dispatchers.IO) {
                LocalLibrary.getBookMeta(ctx, bookId)?.source?.ifBlank { null }
                    ?: if (bookId.length >= 15 && bookId.all { it.isDigit() }) "fanqie" else "qimao"
            }
            ensureChapterWindow(currentChapterIdx)
            val savedPos = ReadingProgressManager.getChapterPosition(ctx, bookId, currentChapterId)
            ReadingProgressManager.markChapter(
                ctx, bookId, bookTitle, "",
                currentChapterId, currentChapterTitle,
                savedPos?.progress ?: 0f,
                savedPos?.itemIndex,
                savedPos?.scrollOffset
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            com.wearfile.mcl.reader.AppToast.show(ctx, "加载失败: ${ErrorUtils.friendly(e)}")
        }
        loading = false
    }

    if (loading) {
        var fadeIn by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { fadeIn = true }
        val a by animateFloatAsState(
            targetValue = if (fadeIn) 1f else 0f,
            animationSpec = tween(360, easing = LinearOutSlowInEasing),
            label = "reader-loading"
        )
        Box(Modifier.fillMaxSize().alpha(a), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val renderedChapters = remember(loadedChapters) { loadedChapters.values.sortedBy { it.index } }
    val currentVisiblePosition by remember(renderedChapters, currentChapterIdx) {
        derivedStateOf {
            visiblePosition(renderedChapters)
                ?: VisibleReaderPosition(currentChapterIdx, 0f, 0, 0)
        }
    }

    val bookProgress by remember(allChapters, currentVisiblePosition) {
        derivedStateOf {
            if (allChapters.isEmpty()) 0
            else (((currentVisiblePosition.chapterIndex + currentVisiblePosition.progress) / allChapters.size * 100).roundToIntSafe(0)).coerceIn(0, 100)
        }
    }

    val latestVisiblePosition by rememberUpdatedState(currentVisiblePosition)
    val latestBookProgress by rememberUpdatedState(bookProgress)
    val latestChapters by rememberUpdatedState(allChapters)
    val latestBookSource by rememberUpdatedState(bookSource.ifBlank {
        if (bookId.length >= 15 && bookId.all { it.isDigit() }) "fanqie" else "qimao"
    })

    var lastUserActionTime by remember(bookId) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) lastUserActionTime = System.currentTimeMillis()
    }
    LaunchedEffect(currentVisiblePosition) {
        lastUserActionTime = System.currentTimeMillis()
    }
    LaunchedEffect(currentChapterIdx) {
        lastUserActionTime = System.currentTimeMillis()
    }

    DisposableEffect(lifecycleOwner, bookId) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                if (initialPositionRestored) {
                    val position = latestVisiblePosition
                    val chapters = latestChapters
                    val visibleChapter = chapters.getOrNull(position.chapterIndex)
                    if (visibleChapter != null) {
                        ReadingProgressManager.markChapter(
                            ctx, bookId, bookTitle, "",
                            visibleChapter.first, visibleChapter.second, position.progress,
                            position.itemIndex, position.scrollOffset
                        )
                    }
                    val progress = latestBookProgress
                    if (progress > 0 && visibleChapter != null) {
                    }
                }
            } else if (event == Lifecycle.Event.ON_RESUME) {
                lastUserActionTime = System.currentTimeMillis()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var restoredPosition by remember(bookId) { mutableStateOf(false) }
    LaunchedEffect(loading, loadedChapters) {
        if (loading || restoredPosition || initialPositionRestored || loadedChapters.isEmpty()) return@LaunchedEffect
        val restoreChapterIdx = currentChapterIdx
        val restoreChapterId = currentChapterId
        val saved = ReadingProgressManager.getChapterPosition(ctx, bookId, restoreChapterId)
        var tries = 0
        while (tries < 30) {
            val total = listState.layoutInfo.totalItemsCount
            if (total > 1) {
                val target = if (saved != null && saved.itemIndex >= 0) {
                    itemIndexForChapterItem(restoreChapterIdx, saved.itemIndex, renderedChapters)
                } else {
                    itemIndexForChapterProgress(restoreChapterIdx, saved?.progress ?: 0f, renderedChapters)
                }.coerceIn(0, total - 1)
                try { listState.scrollToItem(target, saved?.scrollOffset ?: 0) } catch (_: Exception) {}
                delay(120)
                break
            }
            delay(50)
            tries++
        }
        restoredPosition = true
        initialPositionRestored = true
    }

    LaunchedEffect(forceChapterTop, loadedChapters, currentChapterIdx) {
        if (!forceChapterTop || loadedChapters.isEmpty()) return@LaunchedEffect
        if (!ensureChapterWindow(currentChapterIdx)) {
            forceChapterTop = false
            return@LaunchedEffect
        }
        var tries = 0
        while (tries < 30) {
            val total = listState.layoutInfo.totalItemsCount
            if (total > 1) {
                val target = itemIndexForChapterProgress(currentChapterIdx, 0f, renderedChapters)
                    .coerceIn(0, total - 1)
                try { listState.scrollToItem(target) } catch (_: Exception) {}
                break
            }
            delay(50)
            tries++
        }
        forceChapterTop = false
    }

    LaunchedEffect(bookId, autoRead, isForeground, restoredPosition, initialPositionRestored) {
        if (!autoRead || !isForeground || !restoredPosition || !initialPositionRestored) return@LaunchedEffect
        while (isActive) {
            delay(3000L)
            val position = latestVisiblePosition
            val visibleChapter = latestChapters.getOrNull(position.chapterIndex) ?: continue
            withContext(Dispatchers.IO) {
                ReadingProgressManager.markChapter(
                    ctx, bookId, bookTitle, "",
                    visibleChapter.first, visibleChapter.second, position.progress,
                    position.itemIndex, position.scrollOffset
                )
            }
        }
    }

    LaunchedEffect(bookId, currentChapterId, restoredPosition) {
        if (!restoredPosition || !initialPositionRestored) return@LaunchedEffect

        snapshotFlow { currentVisiblePosition }
            .distinctUntilChanged()
            .debounce(500L)
            .collect { position ->
                if (!initialPositionRestored) return@collect
                val chapters = latestChapters
                val visibleChapter = chapters.getOrNull(position.chapterIndex)
                if (visibleChapter != null) {
                    withContext(Dispatchers.IO) {
                        ReadingProgressManager.markChapter(
                            ctx, bookId, bookTitle, "",
                            visibleChapter.first, visibleChapter.second, position.progress,
                            position.itemIndex, position.scrollOffset
                        )
                        val progVal = if (chapters.isEmpty()) 0f
                        else ((position.chapterIndex + position.progress) / chapters.size).coerceIn(0f, 1f)
                    }
                }
            }
    }

    LaunchedEffect(listState, loadedChapters, allChapters, initialPositionRestored, restoredPosition) {
        if (!initialPositionRestored || !restoredPosition) return@LaunchedEffect
        snapshotFlow {
            val pos = currentVisiblePosition
            val canForward = listState.canScrollForward
            pos to canForward
        }.collect { (pos, canForward) ->
            if (!initialPositionRestored || !restoredPosition) return@collect
            val visibleIdx = pos.chapterIndex
            if (visibleIdx in allChapters.indices && visibleIdx != currentChapterIdx) {
                val newChapterId = allChapters[visibleIdx].first
                val newChapterTitle = allChapters[visibleIdx].second
                currentChapterIdx = visibleIdx
                currentChapterId = newChapterId
                currentChapterTitle = newChapterTitle
                withContext(Dispatchers.IO) {
                    ReadingProgressManager.markChapter(
                        ctx, bookId, bookTitle, "", newChapterId, newChapterTitle,
                        pos.progress, pos.itemIndex, pos.scrollOffset
                    )
                }
            }
            atBottom = visibleIdx == allChapters.lastIndex && !canForward
            val minLoaded = loadedChapters.keys.minOrNull() ?: visibleIdx
            val maxLoaded = loadedChapters.keys.maxOrNull() ?: visibleIdx
            if (visibleIdx >= maxLoaded - 1 && maxLoaded < allChapters.lastIndex) {
                ensureChapterWindow(visibleIdx)
            } else if (visibleIdx <= minLoaded + 1 && minLoaded > 0) {
                ensureChapterWindow(visibleIdx)
            }
        }
    }

    DisposableEffect(bookId) {
        onDispose {
            if (initialPositionRestored) {
                val position = latestVisiblePosition
                val visibleChapter = latestChapters.getOrNull(position.chapterIndex)
                if (visibleChapter != null) {
                    ReadingProgressManager.markChapter(
                        ctx, bookId, bookTitle, "",
                        visibleChapter.first, visibleChapter.second, position.progress,
                        position.itemIndex, position.scrollOffset
                    )
                }
                val progress = latestBookProgress
                if (progress > 0 && visibleChapter != null) {
                }
            }
        }
    }

    val bgColor = Color(bgTheme.bgColor)
    var txtColor = when (fontColorMode) {
        ReaderFontColor.WHITE -> Color.White
        ReaderFontColor.BLACK -> Color.Black
        else -> Color(customColor)
    }
    val bgLum = (0.299f * bgColor.red + 0.587f * bgColor.green + 0.114f * bgColor.blue)
    val txtLum = (0.299f * txtColor.red + 0.587f * txtColor.green + 0.114f * txtColor.blue)
    if (kotlin.math.abs(bgLum - txtLum) < 0.3f) {
        txtColor = if (bgLum > 0.5f) Color.Black else Color.White
    }
    val sepColor = Color(bgTheme.separatorColor)
    val readerTextStyle = remember(fontSizeSp, lineSpacingRatio, letterSpacingSp, txtColor, readerFont) {
        androidx.compose.ui.text.TextStyle(
            fontSize = fontSizeSp.sp,
            lineHeight = (fontSizeSp * lineSpacingRatio).sp,
            lineHeightStyle = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Center,
                trim = LineHeightStyle.Trim.None
            ),
            letterSpacing = letterSpacingSp.sp,
            color = txtColor,
            fontFamily = when (readerFont) {
                ReaderFont.SERIF -> FontFamily.Serif
                ReaderFont.MONOSPACE -> FontFamily.Monospace
                else -> null
            }
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(bgColor)
    ) {
        ScalingLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onLongPress = {
                            if (autoRead) {
                                autoRead = false
                                SettingsManager.setAutoRead(ctx, false)
                            }
                            showOverlay = true
                        },
                        onTap = { pos ->
                            val now = android.os.SystemClock.uptimeMillis()
                            tapWindow.removeAll { now - it.first > 400L }
                            if (autoRead) {
                                autoRead = false
                                SettingsManager.setAutoRead(ctx, false)
                                com.wearfile.mcl.reader.AppToast.show(ctx, "自动翻页已停止")
                                tapWindow.add(now to 0f)
                                if (tapWindow.size >= 3) {
                                    tapWindow.clear()
                                    autoRead = true
                                    SettingsManager.setAutoRead(ctx, true)
                                    com.wearfile.mcl.reader.AppToast.show(ctx, "三击已开启自动阅读")
                                }
                                return@detectTapGestures
                            }
                            var sideEffect = 0f
                            if (SettingsManager.tapPageState.value) {
                                val vh = size.height.toFloat()
                                if (vh > 0) {
                                    when {
                                        pos.y < vh / 3 -> { pageTurn(-1f); sideEffect = -1f }
                                        pos.y > vh * 2 / 3 -> { pageTurn(1f); sideEffect = 1f }
                                    }
                                }
                            }
                            if (readerRotaryMode == ReaderRotaryMode.LINEAR) {
                                try { focusRequester.requestFocus() } catch (_: Throwable) {}
                            }
                            tapWindow.add(now to sideEffect)
                            if (tapWindow.size >= 3) {
                                tapWindow.forEach { if (it.second != 0f) pageTurn(-it.second) }
                                tapWindow.clear()
                                autoRead = true
                                SettingsManager.setAutoRead(ctx, true)
                                com.wearfile.mcl.reader.AppToast.show(ctx, "三击已开启自动阅读")
                            }
                        }
                    )
                }
                .then(
                    when {
                        readerRotaryMode == ReaderRotaryMode.SYSTEM ->
                            Modifier.rotaryFocusGroup(active = !showOverlay && !showFakeWatchface && sherpaErrorDialog == null)
                        rotaryPage ->
                            Modifier
                                .onRotaryScrollEvent { event ->
                                    handleRotaryScroll(event.verticalScrollPixels)
                                }
                                .focusRequester(focusRequester)
                                .focusable()
                        else -> Modifier
                    }
                ),
            state = listState,
            scalingParams = rememberScalingParams(),
            horizontalAlignment = Alignment.Start,
            rotaryScrollableBehavior = if (readerRotaryMode == ReaderRotaryMode.SYSTEM) systemRotaryBehavior else null
        ) {
            renderedChapters.forEach { chapter ->
                item(key = "ch-${chapter.index}-title") {
                    Text(
                        chapter.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (chapter.index == currentChapterIdx) FontWeight.Bold else FontWeight.SemiBold,
                        color = txtColor,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }

                safeItemsIndexed(chapter.groups, key = { idx, _ -> "ch-${chapter.index}-g-$idx" }) { _, group ->
                    Column {
                        for (p in group) {
                            EpubAwareText(
                                text = p.trim(),
                                bookId = bookId,
                                modifier = Modifier.padding(vertical = 6.dp),
                                maxImageHeight = 240.dp
                            ) { paragraph ->
                                Text(text = paragraph, style = readerTextStyle)
                            }
                        }
                    }
                }

                item(key = "ch-${chapter.index}-sep") {
                    Column(Modifier.fillMaxWidth()) {
                        Spacer(Modifier.height(28.dp))
                        Text(
                            "第 ${chapter.index + 1}/${allChapters.size} 章",
                            style = MaterialTheme.typography.labelSmall,
                            color = txtColor.copy(alpha = 0.3f),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                            textAlign = TextAlign.Center
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .padding(vertical = 28.dp)
                                .background(sepColor)
                        )
                        Spacer(Modifier.height(28.dp))
                    }
                }
            }

            item(key = "reader-load-status") {
                Column(Modifier.fillMaxWidth()) {
                    chapterLoadErrors.minByOrNull { it.key }?.let { (index, message) ->
                        Text(
                            "第 ${index + 1} 章加载失败：$message",
                            color = AppPalette.Error,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(8.dp)
                        )
                        Button(
                            enabled = !retryingChapters,
                            onClick = {
                                scope.launch {
                                    retryingChapters = true
                                    try {
                                        ensureChapterWindow(index, retry = true)
                                    } finally {
                                        retryingChapters = false
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AppPalette.AccentDim,
                                contentColor = Color.White
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (retryingChapters) "正在重试" else "重试加载") }
                    }
                    Text(
                        if (atBottom) "已到全书末尾" else "继续下滑将自动衔接下一章",
                        style = MaterialTheme.typography.labelSmall,
                        color = txtColor.copy(alpha = 0.3f),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        textAlign = TextAlign.Center
                    )
                }
            }

            item(key = "reader-bottom-spacer") { Spacer(Modifier.height(16.dp)) }
        }

        val showBookProgress = com.wearfile.mcl.reader.SettingsManager.getShowBookProgress(ctx)
        if (!showOverlay && showBookProgress) {
            val animBookProgress by animateIntAsState(
                targetValue = bookProgress,
                animationSpec = tween(420, easing = LinearOutSlowInEasing),
                label = "reader-prog"
            )
            val bottomText = "本书已读 $animBookProgress%"
            val barAlpha by animateFloatAsState(
                targetValue = 1f,
                animationSpec = tween(360),
                label = "reader-bar"
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .alpha(barAlpha)
                    .background(bgColor.copy(alpha = 0.85f))
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Text(
                    bottomText,
                    style = MaterialTheme.typography.labelSmall,
                    color = txtColor.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )
            }
        }

        AnimatedVisibility(
            visible = showOverlay,
            enter = fadeIn(tween(220)) + slideInVertically(tween(300, easing = LinearOutSlowInEasing)) { it },
            exit = fadeOut(tween(180)) + slideOutVertically(tween(240, easing = LinearOutSlowInEasing)) { it },
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.85f))
                    .onKeyEvent { keyEvent ->
                        if (keyEvent.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_BACK) {
                            if (keyEvent.nativeKeyEvent.action == android.view.KeyEvent.ACTION_UP) {
                                showOverlay = false
                            }
                            true
                        } else false
                    }
                    .pointerInput(showOverlay) {
                        detectHorizontalDragGestures { change, dragAmount ->
                            if (dragAmount > 12f) {
                                change.consume()
                                showOverlay = false
                            }
                        }
                    }
                    .pointerInput(Unit) { detectTapGestures { showOverlay = false } }
            ) {
                ScalingLazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp)
                        .then(
                            if (readerRotaryMode == ReaderRotaryMode.SYSTEM) {
                                Modifier.rotaryFocusGroup()
                            } else {
                                Modifier
                                    .onRotaryScrollEvent { event ->
                                        handleDrawerRotaryScroll(event.verticalScrollPixels)
                                    }
                                    .focusRequester(drawerFocusRequester)
                                    .focusable()
                            }
                        ),
                    state = drawerListState,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    scalingParams = rememberScalingParams(),
                    rotaryScrollableBehavior = if (readerRotaryMode == ReaderRotaryMode.SYSTEM) systemDrawerRotaryBehavior else null
                ) {
                        item {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(32.dp)
                                        .height(3.5.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.35f))
                                        .clickable { showOverlay = false }
                                )
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { showOverlay = false }
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "返回阅读",
                                        tint = AppPalette.Accent,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        "阅读设置",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                            }
                        }

                        if (onBookDetailClick != null) {
                            item {
                                Button(
                                    onClick = {
                                        showOverlay = false
                                        onBookDetailClick()
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(46.dp)
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                    border = BorderStroke(1.2.dp, AppPalette.Accent.copy(alpha = 0.7f)),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = AppPalette.AccentDim,
                                        contentColor = Color.White
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                modifier = Modifier
                                                    .size(24.dp)
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(AppPalette.Accent.copy(alpha = 0.2f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Info,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(15.dp),
                                                    tint = AppPalette.Accent
                                                )
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                "书籍详情与目录",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color.White
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.Filled.ArrowForward,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp),
                                            tint = AppPalette.Accent
                                        )
                                    }
                                }
                            }
                        }

                    if (onAudiobookClick != null) {
                        item {
                            Button(
                                onClick = {
                                    showOverlay = false
                                    onAudiobookClick(currentChapterIdx)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp)
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                border = BorderStroke(1.2.dp, AppPalette.Accent.copy(alpha = 0.7f)),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AppPalette.AccentDim,
                                    contentColor = Color.White
                                )
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(AppPalette.Accent.copy(alpha = 0.2f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Filled.Headphones,
                                            contentDescription = "听书模式",
                                            modifier = Modifier.size(15.dp),
                                            tint = AppPalette.Accent
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text("进入听书朗读模式", color = Color.White, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }

                    item {
                        ReaderSettingStepper(
                            label = "亮度",
                            valueText = if (readerBrightness <= 0) "跟随系统" else "${readerBrightness}%",
                            onDecrease = {
                                readerBrightness = when {
                                    readerBrightness <= 5 -> 0
                                    readerBrightness <= 10 -> 5
                                    else -> (readerBrightness - 10).coerceAtLeast(10)
                                }
                                SettingsManager.setReaderBrightness(ctx, readerBrightness)
                            },
                            onIncrease = {
                                readerBrightness = when {
                                    readerBrightness <= 0 -> 5
                                    readerBrightness < 10 -> 10
                                    else -> (readerBrightness + 10).coerceAtMost(100)
                                }
                                SettingsManager.setReaderBrightness(ctx, readerBrightness)
                            }
                        )
                    }
                    item {
                        ReaderSettingStepper(
                            label = "字号",
                            valueText = "${fontSizeSp}sp",
                            onDecrease = {
                                fontSizeSp = (fontSizeSp - 1).coerceAtLeast(14)
                                SettingsManager.setReaderFontSizeSp(ctx, fontSizeSp)
                            },
                            onIncrease = {
                                fontSizeSp = (fontSizeSp + 1).coerceAtMost(32)
                                SettingsManager.setReaderFontSizeSp(ctx, fontSizeSp)
                            }
                        )
                    }
                    item {
                        ReaderSettingStepper(
                            label = "行距",
                            valueText = "${"%.1f".format(lineSpacingRatio)}x",
                            onDecrease = {
                                lineSpacingRatio = ((lineSpacingRatio - 0.1f) * 10f).roundToIntSafe(13).coerceAtLeast(13) / 10f
                                SettingsManager.setReaderLineSpacingRatio(ctx, lineSpacingRatio)
                            },
                            onIncrease = {
                                lineSpacingRatio = ((lineSpacingRatio + 0.1f) * 10f).roundToIntSafe(13).coerceAtMost(30) / 10f
                                SettingsManager.setReaderLineSpacingRatio(ctx, lineSpacingRatio)
                            }
                        )
                    }
                    item {
                        ReaderSettingStepper(
                            label = "字距",
                            valueText = "${"%.1f".format(letterSpacingSp)}sp",
                            onDecrease = {
                                letterSpacingSp = ((letterSpacingSp - 0.2f) * 10f).roundToIntSafe(0).coerceAtLeast(0) / 10f
                                SettingsManager.setReaderLetterSpacing(ctx, letterSpacingSp)
                            },
                            onIncrease = {
                                letterSpacingSp = ((letterSpacingSp + 0.2f) * 10f).roundToIntSafe(0).coerceAtMost(40) / 10f
                                SettingsManager.setReaderLetterSpacing(ctx, letterSpacingSp)
                            }
                        )
                    }

                    item { Text("背景", style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                        color = Color.White.copy(alpha = 0.7f)) }
                    ReaderBgTheme.entries.chunked(2).forEach { rowThemes ->
                        item {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                rowThemes.forEach { theme ->
                                    val sel = bgTheme == theme
                                    Button(
                                        onClick = { bgTheme = theme; SettingsManager.setReaderBgTheme(ctx, theme) },
                                        modifier = Modifier.weight(1f).height(32.dp),
                                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                                        border = if (sel) BorderStroke(1.5.dp, AppPalette.Accent) else BorderStroke(0.8.dp, Color(0xFF383838)),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(theme.bgColor),
                                            contentColor = Color(theme.textColor)
                                        )
                                    ) {
                                        Text(
                                            theme.label,
                                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                            fontSize = 11.sp,
                                            color = Color(theme.textColor),
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    item { Text("字体", style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                        color = Color.White.copy(alpha = 0.7f)) }
                    item {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            ReaderFont.entries.forEach { font ->
                                val sel = readerFont == font
                                Button(onClick = { readerFont = font; SettingsManager.setReaderFont(ctx, font) },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (sel) AppPalette.AccentDim else AppPalette.SurfaceHigh,
                                        contentColor = if (sel) Color.White else Color.White.copy(alpha = 0.7f))
                                ) { Text(font.label, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, fontSize = 11.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                            }
                        }
                    }

                    item { Text("字色", style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                        color = Color.White.copy(alpha = 0.7f)) }
                    item {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            ReaderFontColor.entries.forEach { fc ->
                                val sel = fontColorMode == fc
                                val interaction = remember { MutableInteractionSource() }
                                val pressed by interaction.collectIsPressedAsState()
                                val pressScale by animateFloatAsState(
                                    targetValue = if (pressed) 0.92f else 1f,
                                    animationSpec = tween(100), label = "fc-press"
                                )
                                val (bg, fg) = when (fc) {
                                    ReaderFontColor.WHITE ->
                                        if (sel) Color.White to Color.Black
                                        else Color(0xFF444444) to Color.White.copy(alpha = 0.8f)
                                    ReaderFontColor.BLACK ->
                                        if (sel) Color(0xFF1C1B1F) to Color.White
                                        else AppPalette.SurfaceHigh to Color.White.copy(alpha = 0.7f)
                                    ReaderFontColor.CUSTOM ->
                                        if (sel) Color(customColor) to Color.White
                                        else AppPalette.SurfaceHigh to Color.White.copy(alpha = 0.7f)
                                }
                                Button(onClick = {
                                    fontColorMode = fc; SettingsManager.setReaderFontColor(ctx, fc)
                                    if (fc == ReaderFontColor.CUSTOM) {
                                        val presets = longArrayOf(0xFFE8B86D, 0xFF7EC8E3, 0xFFC084FC, 0xFF6EE7B7, 0xFFFCA5A5)
                                        val idx = presets.indexOfFirst { it == customColor }.let { (it + 1) % presets.size }
                                        customColor = presets[idx]
                                        SettingsManager.setReaderCustomColor(ctx, customColor)
                                    }
                                },
                                    interactionSource = interaction,
                                    modifier = Modifier.weight(1f).scale(pressScale)
                                        .then(if (sel && fc == ReaderFontColor.WHITE)
                                            Modifier.border(2.dp, AppPalette.Accent, MaterialTheme.shapes.small)
                                        else Modifier),
                                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = bg, contentColor = fg)
                                ) { Text(fc.label, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = 10.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                            }
                        }
                    }

                    item { Text("屏幕", style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                        color = Color.White.copy(alpha = 0.7f)) }
                    item {
                        Button(onClick = {
                            keepScreenOn = !keepScreenOn
                            SettingsManager.setKeepScreenOn(ctx, keepScreenOn)
                        },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            border = if (keepScreenOn) BorderStroke(1.2.dp, AppPalette.Accent.copy(alpha = 0.7f)) else BorderStroke(1.dp, Color(0x33FFFFFF)),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (keepScreenOn) AppPalette.AccentDim else Color(0xFF1E232B),
                                contentColor = Color.White)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (keepScreenOn) AppPalette.Accent.copy(alpha = 0.2f) else Color(0x22FFFFFF)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            if (keepScreenOn) Icons.Filled.BrightnessHigh else Icons.Filled.BrightnessLow,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp),
                                            tint = if (keepScreenOn) AppPalette.Accent else Color.White.copy(alpha = 0.8f)
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text("屏幕常亮", color = Color.White, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                                }
                                Text(
                                    if (keepScreenOn) "保持常亮" else "正常息屏",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (keepScreenOn) AppPalette.Accent else Color.White.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }

                    item {
                        Button(onClick = { autoRead = !autoRead; SettingsManager.setAutoRead(ctx, autoRead) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            border = if (autoRead) BorderStroke(1.2.dp, AppPalette.Accent.copy(alpha = 0.7f)) else BorderStroke(1.dp, Color(0x33FFFFFF)),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (autoRead) AppPalette.AccentDim else Color(0xFF1E232B),
                                contentColor = Color.White)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (autoRead) AppPalette.Accent.copy(alpha = 0.2f) else Color(0x22FFFFFF)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            if (autoRead) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp),
                                            tint = if (autoRead) AppPalette.Accent else Color.White.copy(alpha = 0.8f)
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text("自动翻页", color = Color.White, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                                }
                                Text(
                                    if (autoRead) "运行中" else "已关闭",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (autoRead) AppPalette.Accent else Color.White.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }

                    if (autoRead) {
                        item {
                            Button(onClick = {
                                continuousScroll = !continuousScroll
                                SettingsManager.setContinuousScroll(ctx, continuousScroll)
                            },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp)
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (continuousScroll) AppPalette.AccentDim else Color(0xFF1E232B),
                                    contentColor = Color.White)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .size(24.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(AppPalette.Accent.copy(alpha = 0.2f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                if (continuousScroll) Icons.Filled.VerticalAlignBottom else Icons.Filled.Timer,
                                                contentDescription = null,
                                                modifier = Modifier.size(15.dp),
                                                tint = AppPalette.Accent
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Text("翻页模式", color = Color.White, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                                    }
                                    Text(
                                        if (continuousScroll) "平滑滚动" else "定时翻页",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = AppPalette.Accent
                                    )
                                }
                            }
                        }
                    }

                    if (autoRead && !continuousScroll) {
                        item {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("间隔", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.7f))
                                Text("${autoReadInterval}秒", style = MaterialTheme.typography.labelSmall, color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                        item {
                            ReaderSettingStepper(
                                label = "间隔",
                                valueText = "${autoReadInterval}秒",
                                onDecrease = {
                                    autoReadInterval = (autoReadInterval - 1).coerceAtLeast(2)
                                    SettingsManager.setAutoReadInterval(ctx, autoReadInterval)
                                },
                                onIncrease = {
                                    autoReadInterval = (autoReadInterval + 1).coerceAtMost(10)
                                    SettingsManager.setAutoReadInterval(ctx, autoReadInterval)
                                }
                            )
                        }
                    }

                    if (autoRead) {
                        val speedLabel = if (continuousScroll) "速度" else "距离"
                        item {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(speedLabel, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.7f))
                                Text("${autoReadScrollDistance}", style = MaterialTheme.typography.labelSmall, color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                        item {
                            ReaderSettingStepper(
                                label = speedLabel,
                                valueText = "$autoReadScrollDistance",
                                onDecrease = {
                                    autoReadScrollDistance = (autoReadScrollDistance - 30).coerceAtLeast(30)
                                    SettingsManager.setAutoReadScrollDistance(ctx, autoReadScrollDistance)
                                },
                                onIncrease = {
                                    autoReadScrollDistance = (autoReadScrollDistance + 30).coerceAtMost(300)
                                    SettingsManager.setAutoReadScrollDistance(ctx, autoReadScrollDistance)
                                }
                            )
                        }
                    }

                    item {
                        Spacer(Modifier.height(6.dp))
                        Button(
                            onClick = { showOverlay = false },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            border = BorderStroke(1.2.dp, AppPalette.Accent.copy(alpha = 0.7f)),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AppPalette.AccentDim,
                                contentColor = Color.White
                            )
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = AppPalette.Accent
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "返回阅读正文",
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }

                    item {
                        Button(
                            onClick = onBack,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(38.dp)
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.Transparent,
                                contentColor = Color.White.copy(alpha = 0.65f)
                            )
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Filled.FormatListBulleted,
                                    contentDescription = null,
                                    modifier = Modifier.size(13.dp),
                                    tint = Color.White.copy(alpha = 0.55f)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text("退出阅读 (返回目录)", style = MaterialTheme.typography.labelSmall, fontSize = 11.sp)
                            }
                        }
                    }
                    item { Spacer(Modifier.height(26.dp)) }
                }
            }
        }
    }

    AnimatedVisibility(
        visible = sherpaErrorDialog != null,
        enter = fadeIn(tween(220)) + scaleIn(initialScale = 0.92f, animationSpec = tween(220)),
        exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.92f, animationSpec = tween(180)),
        modifier = Modifier.fillMaxSize()
    ) {
        val errMsg = sherpaErrorDialog ?: ""
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.85f))
                .clickable { sherpaErrorDialog = null },
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier
                    .fillMaxWidth(0.88f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(AppPalette.Surface)
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .clickable(enabled = false) {},
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(22.dp))
                Spacer(Modifier.height(4.dp))
                Text("离线语音提示", color = AppPalette.Accent, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Text(errMsg, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { sherpaErrorDialog = null },
                    modifier = Modifier.fillMaxWidth().height(30.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AppPalette.AccentDim)
                ) {
                    Text("确定", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }

}

@Composable
private fun ReaderSettingStepper(
    label: String,
    valueText: String,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 3.dp)
            .background(Color(0xFF161920), RoundedCornerShape(12.dp))
            .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.85f), fontWeight = FontWeight.Medium)
            Text(valueText, style = MaterialTheme.typography.labelSmall, color = AppPalette.Accent, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onDecrease,
                modifier = Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(19.dp)),
                contentPadding = PaddingValues(0.dp),
                border = BorderStroke(1.dp, Color(0x38FFFFFF)),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF242932),
                    contentColor = Color.White
                )
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("−", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                }
            }
            Box(
                Modifier
                    .weight(1.6f)
                    .height(38.dp)
                    .background(Color(0xFF1E232C), RoundedCornerShape(19.dp))
                    .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(19.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(valueText, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
            }
            Button(
                onClick = onIncrease,
                modifier = Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(19.dp)),
                contentPadding = PaddingValues(0.dp),
                border = BorderStroke(1.dp, Color(0x38FFFFFF)),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF242932),
                    contentColor = Color.White
                )
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("+", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}
