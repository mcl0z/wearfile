package com.wearfile.mcl.reader

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import com.wearfile.mcl.reader.AppToast
import com.wearfile.mcl.reader.ErrorUtils
import com.wearfile.mcl.reader.LocalLibrary
import com.wearfile.mcl.reader.ReaderFont
import com.wearfile.mcl.reader.ReaderFontColor
import com.wearfile.mcl.reader.ReadingProgressManager
import com.wearfile.mcl.reader.SettingsManager
import com.wearfile.mcl.reader.AppPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private data class PagedReaderPage(
    val chapterId: String,
    val index: Int,
    val text: String,
    val imagePath: String? = null
)

@Composable
fun PagedReaderScreen(
    bookId: String,
    chapterId: String,
    chapterTitle: String,
    bookTitle: String,
    source: String = "qimao",
    isLocal: Boolean = false,
    onBack: () -> Unit = {},
    onAudiobookClick: ((Int) -> Unit)? = null,
    onBookDetailClick: (() -> Unit)? = null
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val localView = LocalView.current
    val haptic = LocalHapticFeedback.current
    val textMeasurer = rememberTextMeasurer()
    val focusRequester = remember { FocusRequester() }

    var fontSizeSp by remember { mutableIntStateOf(SettingsManager.getReaderFontSizeSp(ctx)) }
    var lineSpacingRatio by remember { mutableFloatStateOf(SettingsManager.getReaderLineSpacingRatio(ctx)) }
    var letterSpacingSp by remember { mutableFloatStateOf(SettingsManager.getReaderLetterSpacing(ctx)) }
    var readerBrightness by remember { mutableIntStateOf(SettingsManager.getReaderBrightness(ctx)) }
    var bgTheme by remember { mutableStateOf(SettingsManager.getReaderBgTheme(ctx)) }
    var readerFont by remember { mutableStateOf(SettingsManager.getReaderFont(ctx)) }
    var fontColorMode by remember { mutableStateOf(SettingsManager.getReaderFontColor(ctx)) }
    var customColor by remember { mutableStateOf(SettingsManager.getReaderCustomColor(ctx)) }
    var keepScreenOn by remember { mutableStateOf(SettingsManager.getKeepScreenOn(ctx)) }

    var showControls by remember { mutableStateOf(false) }
    var isForeground by remember { mutableStateOf(true) }
    var loading by remember(bookId, chapterId) { mutableStateOf(true) }
    var contentLoading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var allChapters by remember(bookId) { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var currentChapterIdx by remember(bookId, chapterId) { mutableIntStateOf(0) }
    var currentChapterId by remember(bookId, chapterId) { mutableStateOf(chapterId.ifBlank { "0" }) }
    var currentChapterTitle by remember(bookId, chapterId) { mutableStateOf(chapterTitle.ifBlank { "第1章" }) }
    var bookSource by remember(bookId, source) { mutableStateOf(source.ifBlank { "qimao" }) }
    var chapterContent by remember(bookId, chapterId) { mutableStateOf("") }
    var restorePageProgress by remember(bookId, chapterId) { mutableStateOf<Float?>(null) }
    var currentPage by remember(bookId, chapterId) { mutableIntStateOf(0) }
    var pageViewport by remember { mutableStateOf(IntSize.Zero) }
    var pageDirection by remember { mutableIntStateOf(1) }
    var lastUserActionAt by remember(bookId) { mutableLongStateOf(System.currentTimeMillis()) }

    var autoRead by remember { mutableStateOf(SettingsManager.getAutoRead(ctx)) }
    var autoReadInterval by remember { mutableIntStateOf(SettingsManager.getAutoReadInterval(ctx)) }
    val disablePageAnim by remember { mutableStateOf(SettingsManager.getDisablePageAnim(ctx)) }
    val tapPage by SettingsManager.tapPageState
    val rotarySensitivity = SettingsManager.rotarySensitivityState.intValue / 100f
    val rotaryHaptic by SettingsManager.rotaryHapticState
    var rotaryAccumulator by remember { mutableFloatStateOf(0f) }

    val bgColor = Color(bgTheme.bgColor)
    var textColor = when (fontColorMode) {
        ReaderFontColor.WHITE -> Color.White
        ReaderFontColor.BLACK -> Color.Black
        ReaderFontColor.CUSTOM -> Color(customColor)
    }
    val bgLum = 0.299f * bgColor.red + 0.587f * bgColor.green + 0.114f * bgColor.blue
    val textLum = 0.299f * textColor.red + 0.587f * textColor.green + 0.114f * textColor.blue
    if (abs(bgLum - textLum) < 0.3f) textColor = if (bgLum > 0.5f) Color.Black else Color.White

    val readerTextStyle = remember(fontSizeSp, lineSpacingRatio, letterSpacingSp, textColor, readerFont) {
        TextStyle(
            fontSize = fontSizeSp.sp,
            lineHeight = (fontSizeSp * lineSpacingRatio).sp,
            letterSpacing = letterSpacingSp.sp,
            color = textColor,
            fontFamily = when (readerFont) {
                ReaderFont.SERIF -> FontFamily.Serif
                ReaderFont.MONOSPACE -> FontFamily.Monospace
                ReaderFont.DEFAULT -> null
            }
        )
    }

    val pages = remember(chapterContent, currentChapterId, readerTextStyle, pageViewport) {
        if (pageViewport.width <= 0 || pageViewport.height <= 0 || chapterContent.isBlank()) emptyList()
        else paginateReaderContent(chapterContent, currentChapterId, textMeasurer, readerTextStyle, pageViewport)
    }

    fun performPageHaptic() {
        if (!rotaryHaptic) return
        try {
            if (!localView.performHapticFeedback(18)) {
                localView.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            }
        } catch (_: Throwable) {
            try {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            } catch (_: Throwable) {
            }
        }
    }

    fun pageProgress(): Float = when {
        pages.size <= 1 -> 0f
        else -> (currentPage.toFloat() / pages.lastIndex.toFloat()).coerceIn(0f, 1f)
    }

    fun persistProgress() {
        val chapter = allChapters.getOrNull(currentChapterIdx) ?: return
        if (pages.isEmpty()) return
        val chapterProgress = pageProgress()
        val fullProgress = if (allChapters.isEmpty()) 0f
        else ((currentChapterIdx + chapterProgress) / allChapters.size.toFloat()).coerceIn(0f, 1f)
        val resolvedSource = bookSource.ifBlank {
            if (bookId.length >= 15 && bookId.all { it.isDigit() }) "fanqie" else "qimao"
        }
        scope.launch(Dispatchers.IO) {
            ReadingProgressManager.markChapter(
                ctx, bookId, bookTitle, "", chapter.first, chapter.second,
                chapterProgress, -1, 0, resolvedSource
            )
        }
    }

    suspend fun loadChapter(index: Int, chapters: List<Pair<String, String>> = allChapters,
                            resolvedSource: String = bookSource, restoreProgress: Float = 0f): Boolean {
        val chapter = chapters.getOrNull(index) ?: return false
        contentLoading = true
        loadError = null
        currentChapterIdx = index
        currentChapterId = chapter.first
        currentChapterTitle = chapter.second.ifBlank { "第${index + 1}章" }
        chapterContent = ""
        currentPage = 0
        restorePageProgress = restoreProgress.coerceIn(0f, 1f)
        try {
            val content = withContext(Dispatchers.IO) { LocalLibrary.getChapterContent(ctx, bookId, index).orEmpty() }
            chapterContent = content
            if (content.isBlank()) {
                loadError = "本章暂无可阅读正文"
            }
            return content.isNotBlank()
        } catch (e: Throwable) {
            loadError = ErrorUtils.friendly(e)
            return false
        } finally {
            contentLoading = false
        }
    }

    suspend fun nextPage(): Boolean {
        if (contentLoading || pages.isEmpty()) return false
        if (currentPage < pages.lastIndex) {
            pageDirection = 1
            currentPage += 1
            lastUserActionAt = System.currentTimeMillis()
            performPageHaptic()
            return true
        }
        if (currentChapterIdx < allChapters.lastIndex) {
            pageDirection = 1
            val loaded = loadChapter(currentChapterIdx + 1, restoreProgress = 0f)
            if (loaded) {
                lastUserActionAt = System.currentTimeMillis()
                performPageHaptic()
            }
            return loaded
        }
        return false
    }

    suspend fun previousPage(): Boolean {
        if (contentLoading || pages.isEmpty()) return false
        if (currentPage > 0) {
            pageDirection = -1
            currentPage -= 1
            lastUserActionAt = System.currentTimeMillis()
            performPageHaptic()
            return true
        }
        if (currentChapterIdx > 0) {
            pageDirection = -1
            val loaded = loadChapter(currentChapterIdx - 1, restoreProgress = 1f)
            if (loaded) {
                lastUserActionAt = System.currentTimeMillis()
                performPageHaptic()
            }
            return loaded
        }
        return false
    }

    suspend fun previousChapter(): Boolean {
        if (contentLoading || currentChapterIdx <= 0) return false
        pageDirection = -1
        val loaded = loadChapter(currentChapterIdx - 1, restoreProgress = 0f)
        if (loaded) {
            lastUserActionAt = System.currentTimeMillis()
            performPageHaptic()
        }
        return loaded
    }

    suspend fun nextChapter(): Boolean {
        if (contentLoading || currentChapterIdx >= allChapters.lastIndex) return false
        pageDirection = 1
        val loaded = loadChapter(currentChapterIdx + 1, restoreProgress = 0f)
        if (loaded) {
            lastUserActionAt = System.currentTimeMillis()
            performPageHaptic()
        }
        return loaded
    }

    fun requestNextPage() = scope.launch {
        if (!nextPage()) AppToast.show(ctx, "已到全书末尾")
    }

    fun requestPreviousPage() = scope.launch {
        if (!previousPage()) AppToast.show(ctx, "已到本书开头")
    }

    fun handleRotary(rawDelta: Float): Boolean {
        if (showControls || contentLoading || !rawDelta.isFinite() || rawDelta == 0f) return false
        rotaryAccumulator += rawDelta * rotarySensitivity
        val threshold = 108f
        when {
            rotaryAccumulator >= threshold -> {
                rotaryAccumulator -= threshold
                requestNextPage()
            }
            rotaryAccumulator <= -threshold -> {
                rotaryAccumulator += threshold
                requestPreviousPage()
            }
        }
        return true
    }

    LaunchedEffect(currentChapterId, pages.size) {
        if (pages.isEmpty()) return@LaunchedEffect
        val restore = restorePageProgress
        currentPage = if (restore != null) {
            (restore * pages.lastIndex).roundToInt().coerceIn(0, pages.lastIndex)
        } else {
            currentPage.coerceIn(0, pages.lastIndex)
        }
        restorePageProgress = null
    }

    LaunchedEffect(bookId, chapterId, isLocal, source) {
        loading = true
        loadError = null
        try {
            val detectedSource = withContext(Dispatchers.IO) {
                LocalLibrary.getBookMeta(ctx, bookId)?.source?.ifBlank { null }
                    ?: source.ifBlank { if (bookId.length >= 15 && bookId.all { it.isDigit() }) "fanqie" else "qimao" }
            }
            bookSource = detectedSource
            var chapters = withContext(Dispatchers.IO) {
                LocalLibrary.getChapters(ctx, bookId).mapIndexed { index, chapter -> index.toString() to chapter.title }
            }
            if (chapters.isEmpty()) chapters = listOf(currentChapterId to currentChapterTitle)

            var targetIndex = chapters.indexOfFirst { it.first == currentChapterId }
            if (targetIndex < 0 && isLocal && currentChapterTitle != "_") {
                targetIndex = chapters.indexOfFirst { it.second == currentChapterTitle }
            }
            if (targetIndex < 0) targetIndex = 0

            allChapters = chapters
            val target = chapters[targetIndex]
            currentChapterId = target.first
            currentChapterTitle = target.second.ifBlank { "第${targetIndex + 1}章" }
            val saved = ReadingProgressManager.getChapterPosition(ctx, bookId, target.first)
            loadChapter(targetIndex, chapters, detectedSource, saved?.progress ?: 0f)
        } catch (e: Throwable) {
            loadError = ErrorUtils.friendly(e)
            allChapters = listOf(currentChapterId to currentChapterTitle)
        } finally {
            loading = false
        }
    }

    LaunchedEffect(autoRead, autoReadInterval, currentChapterId, pages.size, showControls) {
        if (!autoRead || pages.isEmpty()) return@LaunchedEffect
        while (autoRead && isActive) {
            delay((autoReadInterval * 1000L).coerceAtLeast(1000L))
            if (!autoRead || !isForeground || showControls || contentLoading) continue
            if (!nextPage()) {
                autoRead = false
                SettingsManager.setAutoRead(ctx, false)
                AppToast.show(ctx, "已到全书末尾，自动翻页已停止")
            }
        }
    }

    LaunchedEffect(showControls) {
        if (showControls && autoRead) {
            autoRead = false
            SettingsManager.setAutoRead(ctx, false)
        }
    }

    LaunchedEffect(currentPage, currentChapterIdx, pages.size, contentLoading) {
        if (!contentLoading && pages.isNotEmpty()) {
            lastUserActionAt = System.currentTimeMillis()
            persistProgress()
        }
    }

    val latestPersistProgress by rememberUpdatedState(::persistProgress)
    DisposableEffect(lifecycleOwner, bookId) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME, Lifecycle.Event.ON_START -> isForeground = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    isForeground = false
                    latestPersistProgress()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            latestPersistProgress()
        }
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
        onDispose { window?.attributes = window?.attributes?.apply { screenBrightness = originalBrightness } }
    }
    LaunchedEffect(readerBrightness) {
        activity?.let { act ->
            val attrs = act.window.attributes
            attrs.screenBrightness = if (readerBrightness <= 0) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            else (readerBrightness / 100f).coerceIn(0.02f, 1f)
            act.window.attributes = attrs
        }
    }

    DisposableEffect(showControls, contentLoading, currentChapterId, pages.size, rotarySensitivity) {
        RotaryScrollDispatcher.onRotaryScroll = if (!showControls && !contentLoading) {
            { rawDelta -> handleRotary(rawDelta) }
        } else null
        onDispose { RotaryScrollDispatcher.onRotaryScroll = null }
    }
    LaunchedEffect(showControls, loading, contentLoading) {
        if (!showControls && !loading && !contentLoading) {
            delay(80)
            try { focusRequester.requestFocus() } catch (_: Throwable) {}
        }
    }

    BackHandler(enabled = showControls) { showControls = false }

    if (loading) {
        Box(Modifier.fillMaxSize().background(bgColor), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    Box(Modifier.fillMaxSize().background(bgColor)) {
        Text(
            text = currentChapterTitle,
            color = textColor.copy(alpha = 0.62f),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 12.dp)
        )

        val contentGestureModifier = if (!showControls && !contentLoading) {
            Modifier
                .pointerInput(currentChapterId, currentPage, autoRead, tapPage) {
                    detectTapGestures(
                        onLongPress = { showControls = true },
                        onTap = { position ->
                            if (autoRead) {
                                autoRead = false
                                SettingsManager.setAutoRead(ctx, false)
                                AppToast.show(ctx, "自动翻页已停止")
                            } else if (tapPage) {
                                if (position.x < size.width / 2f) requestPreviousPage() else requestNextPage()
                            }
                        }
                    )
                }
                .pointerInput(currentChapterId, currentPage) {
                    var horizontalDistance = 0f
                    val threshold = 42.dp.toPx()
                    detectHorizontalDragGestures(
                        onDragStart = { horizontalDistance = 0f },
                        onHorizontalDrag = { change, dragAmount ->
                            horizontalDistance += dragAmount
                            change.consume()
                        },
                        onDragEnd = {
                            when {
                                horizontalDistance <= -threshold -> requestNextPage()
                                horizontalDistance >= threshold -> requestPreviousPage()
                            }
                            horizontalDistance = 0f
                        },
                        onDragCancel = { horizontalDistance = 0f }
                    )
                }
        } else Modifier

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 14.dp, end = 14.dp, top = 38.dp, bottom = 42.dp)
                .onSizeChanged { pageViewport = it }
                .then(contentGestureModifier)
                .onRotaryScrollEvent { event -> handleRotary(event.verticalScrollPixels) }
                .focusRequester(focusRequester)
                .focusable(),
            contentAlignment = Alignment.Center
        ) {
            when {
                contentLoading || (chapterContent.isNotBlank() && pages.isEmpty()) -> CircularProgressIndicator()
                loadError != null && chapterContent.isBlank() -> PagedReaderError(
                    error = loadError!!,
                    onRetry = { scope.launch { loadChapter(currentChapterIdx, restoreProgress = pageProgress()) } }
                )
                pages.isNotEmpty() -> {
                    val page = pages.getOrElse(currentPage.coerceIn(0, pages.lastIndex)) { pages.first() }
                    AnimatedContent(
                        targetState = page,
                        transitionSpec = {
                            if (disablePageAnim) {
                                EnterTransition.None togetherWith ExitTransition.None
                            } else if (pageDirection >= 0) {
                                (slideInHorizontally(animationSpec = tween(210)) { it } + fadeIn(tween(140))) togetherWith
                                    (slideOutHorizontally(animationSpec = tween(180)) { -it / 4 } + fadeOut(tween(120)))
                            } else {
                                (slideInHorizontally(animationSpec = tween(210)) { -it } + fadeIn(tween(140))) togetherWith
                                    (slideOutHorizontally(animationSpec = tween(180)) { it / 4 } + fadeOut(tween(120)))
                            }
                        },
                        label = "paged-reader-turn"
                    ) { displayedPage ->
                        if (displayedPage.imagePath != null && isLocal) {
                            val image = LocalLibrary.resolveEpubImage(ctx, bookId, displayedPage.imagePath)
                            if (image != null) {
                                coil.compose.AsyncImage(
                                    model = image,
                                    contentDescription = "章节插图",
                                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize().padding(4.dp)
                                )
                            }
                        } else {
                            Text(
                                text = displayedPage.text,
                                style = readerTextStyle,
                                overflow = TextOverflow.Clip,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
                else -> Text("本章暂无正文", color = textColor.copy(alpha = 0.65f), textAlign = TextAlign.Center)
            }
        }

        if (!showControls) {
            val pageNumber = if (pages.isEmpty()) 0 else currentPage + 1
            Column(
                modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "第 ${currentChapterIdx + 1}/${allChapters.size.coerceAtLeast(1)} 章 · $pageNumber/${pages.size.coerceAtLeast(1)} 页",
                    color = textColor.copy(alpha = 0.58f),
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.fillMaxWidth()
                )
                if (autoRead) {
                    Text(
                        text = "自动翻页 · 每 ${autoReadInterval} 秒",
                        color = AppPalette.Accent.copy(alpha = 0.72f),
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        if (showControls) {
            PagedReaderControls(
                chapterTitle = currentChapterTitle,
                autoRead = autoRead,
                autoReadInterval = autoReadInterval,
                hasPreviousChapter = currentChapterIdx > 0,
                hasNextChapter = currentChapterIdx < allChapters.lastIndex,
                onClose = { showControls = false },
                onBack = onBack,
                onAutoReadChange = {
                    autoRead = it
                    SettingsManager.setAutoRead(ctx, it)
                },
                onDecreaseInterval = {
                    autoReadInterval = (autoReadInterval - 1).coerceAtLeast(2)
                    SettingsManager.setAutoReadInterval(ctx, autoReadInterval)
                },
                onIncreaseInterval = {
                    autoReadInterval = (autoReadInterval + 1).coerceAtMost(10)
                    SettingsManager.setAutoReadInterval(ctx, autoReadInterval)
                },
                onPreviousChapter = { scope.launch { previousChapter() } },
                onNextChapter = { scope.launch { nextChapter() } },
                onBookDetail = onBookDetailClick?.let { callback ->
                    {
                        showControls = false
                        callback()
                    }
                },
                onAudiobook = onAudiobookClick?.let { callback ->
                    {
                        showControls = false
                        callback(currentChapterIdx)
                    }
                }
            )
        }
    }
}

@Composable
private fun PagedReaderError(error: String, onRetry: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("正文加载失败", color = Color(0xFFFF9A92), fontWeight = FontWeight.Bold)
        Text(error, color = Color.White.copy(alpha = 0.65f), fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 3)
        Button(
            onClick = onRetry,
            colors = ButtonDefaults.buttonColors(containerColor = AppPalette.AccentDim, contentColor = Color.White)
        ) {
            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text("重试", fontSize = 11.sp)
        }
    }
}

@Composable
private fun PagedReaderControls(
    chapterTitle: String,
    autoRead: Boolean,
    autoReadInterval: Int,
    hasPreviousChapter: Boolean,
    hasNextChapter: Boolean,
    onClose: () -> Unit,
    onBack: () -> Unit,
    onAutoReadChange: (Boolean) -> Unit,
    onDecreaseInterval: () -> Unit,
    onIncreaseInterval: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onBookDetail: (() -> Unit)?,
    onAudiobook: (() -> Unit)?
) {
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.86f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .heightIn(max = 178.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF161920))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "退出阅读", tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(15.dp))
                }
                Icon(Icons.Filled.AutoStories, contentDescription = null, tint = AppPalette.Accent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("翻页阅读", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = onClose, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "关闭设置", tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(15.dp))
                }
            }
            Text(chapterTitle, color = Color.White.copy(alpha = 0.6f), fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = onPreviousChapter,
                    enabled = hasPreviousChapter,
                    modifier = Modifier.weight(1f).height(34.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF242A34), contentColor = Color.White)
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("上一章", fontSize = 9.sp, maxLines = 1, softWrap = false)
                }
                Button(
                    onClick = onNextChapter,
                    enabled = hasNextChapter,
                    modifier = Modifier.weight(1f).height(34.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF242A34), contentColor = Color.White)
                ) {
                    Text("下一章", fontSize = 9.sp, maxLines = 1, softWrap = false)
                    Spacer(Modifier.width(3.dp))
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(13.dp))
                }
            }

            Button(
                onClick = { onAutoReadChange(!autoRead) },
                modifier = Modifier.fillMaxWidth().height(36.dp),
                border = BorderStroke(1.dp, if (autoRead) AppPalette.Accent.copy(alpha = 0.8f) else Color.White.copy(alpha = 0.18f)),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (autoRead) AppPalette.AccentDim else Color(0xFF242A34),
                    contentColor = Color.White
                )
            ) {
                Icon(if (autoRead) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp), tint = if (autoRead) AppPalette.Accent else Color.White)
                Spacer(Modifier.width(5.dp))
                Text(if (autoRead) "自动翻页运行中" else "开启自动翻页", fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }

            if (autoRead) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onDecreaseInterval, modifier = Modifier.size(30.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF242A34), contentColor = Color.White)) { Text("−", fontSize = 16.sp) }
                    Text("每 $autoReadInterval 秒翻一页", color = AppPalette.Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Button(onClick = onIncreaseInterval, modifier = Modifier.size(30.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF242A34), contentColor = Color.White)) { Text("+", fontSize = 15.sp) }
                }
            }

            if (onBookDetail != null || onAudiobook != null) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (onBookDetail != null) {
                        Button(onClick = onBookDetail, modifier = Modifier.weight(1f).height(32.dp), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF242A34), contentColor = Color.White)) {
                            Icon(Icons.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("目录", fontSize = 9.sp, maxLines = 1, softWrap = false)
                        }
                    }
                    if (onAudiobook != null) {
                        Button(onClick = onAudiobook, modifier = Modifier.weight(1f).height(32.dp), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF242A34), contentColor = Color.White)) {
                            Icon(Icons.Filled.Headphones, contentDescription = null, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("听书", fontSize = 9.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            Text("轻点左/右半屏翻页 · 横向滑动≥42dp翻页 · 长按打开此面板", color = Color.White.copy(alpha = 0.38f), fontSize = 7.5.sp, textAlign = TextAlign.Center)
        }
    }
}

private fun paginateReaderContent(
    rawText: String,
    chapterId: String,
    textMeasurer: TextMeasurer,
    style: TextStyle,
    viewport: IntSize
): List<PagedReaderPage> {
    val marker = com.wearfile.mcl.reader.EpubImageExtractor.markerRegex
    val matches = marker.findAll(rawText).toList()
    if (matches.isEmpty()) return paginateReaderText(rawText, chapterId, textMeasurer, style, viewport)
    val result = ArrayList<PagedReaderPage>()
    var cursor = 0
    for (match in matches) {
        val before = rawText.substring(cursor, match.range.first).trim()
        if (before.isNotBlank()) {
            paginateReaderText(before, chapterId, textMeasurer, style, viewport).forEach { page ->
                result += page.copy(index = result.size)
            }
        }
        result += PagedReaderPage(chapterId, result.size, "", match.groupValues[1])
        cursor = match.range.last + 1
    }
    val after = rawText.substring(cursor).trim()
    if (after.isNotBlank()) {
        paginateReaderText(after, chapterId, textMeasurer, style, viewport).forEach { page ->
            result += page.copy(index = result.size)
        }
    }
    return result
}

private fun paginateReaderText(
    rawText: String,
    chapterId: String,
    textMeasurer: TextMeasurer,
    style: TextStyle,
    viewport: IntSize
): List<PagedReaderPage> {
    val text = rawText.replace("\r\n", "\n").replace('\r', '\n')
    if (text.isBlank()) return emptyList()
    val constraints = Constraints(maxWidth = viewport.width.coerceAtLeast(1))
    val result = ArrayList<PagedReaderPage>()
    var start = 0
    var safety = 0
    while (start < text.length && safety++ < 5000) {
        val remaining = text.substring(start)
        val measuredText = remaining.take(8_000)
        val layout = textMeasurer.measure(
            text = AnnotatedString(measuredText),
            style = style,
            overflow = TextOverflow.Clip,
            softWrap = true,
            maxLines = Int.MAX_VALUE,
            constraints = constraints
        )
        var lastVisibleLine = 0
        for (line in 0 until layout.lineCount) {
            if (layout.getLineBottom(line) <= viewport.height + 0.5f) lastVisibleLine = line else break
        }
        var visible = if (layout.lineCount > 0) {
            layout.getLineEnd(lastVisibleLine, visibleEnd = true)
        } else {
            1
        }
        if (visible <= 0) visible = 1
        visible = visible.coerceAtMost(remaining.length)
        var end = start + visible
        if (end < text.length && visible > 12) {
            val lowerBound = start + (visible * 0.55f).roundToInt()
            for (i in (end - 1) downTo lowerBound) {
                val ch = text[i]
                if (ch == '\n' || ch in "。！？；，、.!?;") {
                    end = i + 1
                    break
                }
            }
        }
        if (end <= start) end = (start + 1).coerceAtMost(text.length)
        val pageText = text.substring(start, end).trim().ifBlank { text.substring(start, end) }
        result += PagedReaderPage(chapterId, result.size, pageText)
        start = end
    }
    return result.ifEmpty { listOf(PagedReaderPage(chapterId, 0, text)) }
}
