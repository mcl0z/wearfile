package com.wearfile.mcl.reader

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Splitscreen
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material.icons.filled.ViewStream
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import androidx.compose.material3.LinearProgressIndicator
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.wearfile.mcl.reader.*
import com.wearfile.mcl.reader.AppPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.conflate
import coil.compose.SubcomposeAsyncImage
import okhttp3.Dispatcher
import java.io.File
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

internal const val MangaMaxZoom = 5f

data class LoadedMangaChapter(
    val index: Int,
    val id: String,
    val title: String,
    val pages: List<Any> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null
)

internal sealed interface MangaFlatItem {
    val key: String

    data class CatalogLoading(val unused: Int = 0) : MangaFlatItem { override val key = "catalog_loading" }
    data class CatalogError(val message: String) : MangaFlatItem { override val key = "catalog_error" }
    data class PrevLoader(val prevIdx: Int) : MangaFlatItem { override val key = "prev_loader" }
    data class ChapterHeader(val chapter: LoadedMangaChapter) : MangaFlatItem {
        override val key = "ch-${chapter.index}-header"
    }
    data class ChapterLoading(val chapter: LoadedMangaChapter) : MangaFlatItem {
        override val key = "ch-${chapter.index}-loading"
    }
    data class ChapterError(val chapter: LoadedMangaChapter) : MangaFlatItem {
        override val key = "ch-${chapter.index}-error"
    }
    data class ChapterEmpty(val chapter: LoadedMangaChapter) : MangaFlatItem {
        override val key = "ch-${chapter.index}-empty"
    }
    data class Page(
        val chapterIndex: Int,
        val pageIdx: Int,
        val pageItem: Any,
        val totalPages: Int,
        val chapterId: String = ""
    ) : MangaFlatItem {
        override val key = "ch-$chapterIndex-p-$pageIdx"
    }
    data class Footer(val atEnd: Boolean) : MangaFlatItem { override val key = "footer" }
    data object ExitButton : MangaFlatItem { override val key = "exit" }
    data object BottomSpacer : MangaFlatItem { override val key = "bottom_spacer" }

    data object TopAnchor : MangaFlatItem { override val key = "top_anchor" }
}

internal object MangaImageLoader {

    private const val MAX_CONCURRENT_PAGES = 3

    @Volatile
    private var instance: ImageLoader? = null

    fun get(ctx: Context): ImageLoader =
        instance ?: synchronized(this) {
            instance ?: ImageLoader.Builder(ctx.applicationContext)
                .okHttpClient {
                    okhttp3.OkHttpClient.Builder()
                        .dispatcher(
                            Dispatcher().apply {
                                maxRequests = MAX_CONCURRENT_PAGES
                                maxRequestsPerHost = MAX_CONCURRENT_PAGES
                            }
                        )
                        .build()
                }
                .respectCacheHeaders(false)
                .crossfade(false)
                .build()
                .also { instance = it }
        }
}

@Composable
fun MangaReaderScreen(
    bookId: String,
    chapterId: String,
    chapterTitle: String,
    bookTitle: String,
    source: String = "lizimanha",
    isLocal: Boolean = true,
    onBack: () -> Unit = {},
    onBookDetailClick: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var allChapters by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var loadingChapterList by remember { mutableStateOf(true) }
    var chapterListError by remember { mutableStateOf<String?>(null) }

    var currentChapterIdx by remember(chapterId, isLocal) {
        mutableIntStateOf(-1)
    }

    var loadedChapters by remember { mutableStateOf<Map<Int, LoadedMangaChapter>>(emptyMap()) }

    var chaptersEpoch by remember { mutableIntStateOf(0) }

    val chapterLoadJobs = remember { mutableStateMapOf<Int, Job>() }

    var mangaZoom by remember { mutableFloatStateOf(1f) }
    var mangaPanX by remember { mutableFloatStateOf(0f) }
    var viewportW by remember { mutableFloatStateOf(1f) }
    var viewportH by remember { mutableFloatStateOf(1f) }
    fun maxPanX(zoom: Float = mangaZoom): Float = (viewportW / 2f * (zoom - 1f)).coerceAtLeast(0f)

    var mangaFlingJob by remember { mutableStateOf<Job?>(null) }
    fun stopMangaFling() {
        mangaFlingJob?.cancel()
        mangaFlingJob = null
    }
    fun startMangaFling(velocityX: Float, velocityY: Float) {
        stopMangaFling()
        if (mangaZoom <= 1.001f) return
        if (abs(velocityX) < 80f && abs(velocityY) < 80f) return
        mangaFlingJob = scope.launch {
            var fx = velocityX * 1.25f
            var fy = velocityY * 1.25f
            var last = androidx.compose.runtime.withFrameNanos { it }
            while (isActive && mangaZoom > 1.001f) {
                val now = androidx.compose.runtime.withFrameNanos { it }
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                last = now
                val decay = exp(-5f * dt)
                fx *= decay; fy *= decay
                mangaPanX = (mangaPanX + fx * dt).coerceIn(-maxPanX(), maxPanX())
                if (abs(fy) > 1f) listState.dispatchRawDelta(-fy * dt / mangaZoom)
                if (abs(fx) < 30f && abs(fy) < 30f) break
            }
            mangaFlingJob = null
        }
    }
    DisposableEffect(Unit) { onDispose { stopMangaFling() } }

    LaunchedEffect(Unit) {
        mangaZoom = 1f
        mangaPanX = 0f
    }

    fun toggleMangaZoom(focalX: Float) {
        stopMangaFling()
        if (mangaZoom > 1.001f) {
            scope.launch {
                val z0 = mangaZoom; val p0 = mangaPanX
                animate(z0, 1f, animationSpec = tween(180)) { v, _ ->
                    mangaZoom = v
                    mangaPanX = p0 * ((v - 1f) / (z0 - 1f).coerceAtLeast(0.001f))
                }
                mangaZoom = 1f; mangaPanX = 0f
            }
        } else {
            scope.launch {
                val target = 2f
                val targetPan = ((viewportW / 2f - focalX) * (target - 1f)).coerceIn(-maxPanX(target), maxPanX(target))
                val p0 = mangaPanX
                animate(1f, target, animationSpec = tween(200)) { v, _ ->
                    mangaZoom = v
                    mangaPanX = p0 + (targetPan - p0) * ((v - 1f) / (target - 1f))
                }
            }
        }
    }

    var showOverlay by remember { mutableStateOf(false) }
    var showCatalogDialog by remember { mutableStateOf(false) }
    var showFakeWatchface by remember { mutableStateOf(false) }

    var autoRead by remember { mutableStateOf(false) }
    var continuousScroll by remember { mutableStateOf(SettingsManager.getContinuousScroll(ctx)) }
    var autoReadInterval by remember { mutableIntStateOf(SettingsManager.getAutoReadInterval(ctx)) }
    var autoReadScrollDistance by remember { mutableIntStateOf(SettingsManager.getAutoReadScrollDistance(ctx)) }
    var mangaSeamless by remember { mutableStateOf(SettingsManager.getMangaSeamless(ctx)) }

    val pageImageState = remember { androidx.compose.runtime.mutableStateMapOf<String, Int>() }

    val tapWindow = remember { mutableListOf<Pair<Long, Float>>() }
    fun stopAutoRead(message: String? = null) {
        if (!autoRead) return
        autoRead = false
        SettingsManager.setAutoRead(ctx, false)
        message?.let { AppToast.show(ctx, it) }
    }

    fun toggleAutoRead() {
        autoRead = !autoRead
        SettingsManager.setAutoRead(ctx, autoRead)
        if (autoRead) {
            stopMangaFling()
            if (mangaZoom > 1.001f) {
                mangaZoom = 1f
                mangaPanX = 0f
            }
            AppToast.show(ctx, "三击已开启自动阅读")
        } else {
            AppToast.show(ctx, "三击已关闭自动阅读")
        }
    }

    var isForeground by remember { mutableStateOf(true) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            isForeground = event == Lifecycle.Event.ON_RESUME || event == Lifecycle.Event.ON_START
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val meta = remember(bookId) { LocalLibrary.getBookMeta(ctx, bookId) }
    val author = remember(bookId, meta) { meta?.author?.ifBlank { "" } ?: "" }

    val drawerListState = rememberScalingLazyListState()
    val readerFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    val drawerFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }

    suspend fun scrollViewport(deltaPx: Float) {
        if (!deltaPx.isFinite() || deltaPx == 0f) return
        listState.dispatchRawDelta(if (mangaZoom > 1.001f) deltaPx / mangaZoom else deltaPx)
    }

    LaunchedEffect(bookId, isLocal) {
        loadingChapterList = true
        chapterListError = null
        try {
            val titles = withContext(Dispatchers.IO) { LocalLibrary.getChapterTitles(ctx, bookId) }
            allChapters = titles.mapIndexed { i, t -> i.toString() to t }
            currentChapterIdx = (chapterId.toIntOrNull() ?: 0).coerceIn(0, (titles.size - 1).coerceAtLeast(0))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            chapterListError = e.message ?: "获取章节目录失败"
            allChapters = listOf(chapterId to chapterTitle.ifBlank { "第 1 话" })
            currentChapterIdx = 0
        } finally {
            loadingChapterList = false
        }
    }

    fun loadChapterPages(idx: Int): Job? {
        val ch = allChapters.getOrNull(idx) ?: return null
        chapterLoadJobs[idx]?.let { if (it.isActive) return it }
        val existing = loadedChapters[idx]
        if (existing != null && existing.pages.isNotEmpty()) return chapterLoadJobs[idx]

        val epoch = chaptersEpoch
        loadedChapters = loadedChapters + (idx to LoadedMangaChapter(idx, ch.first, ch.second, emptyList(), isLoading = true))

        val job = scope.launch {
            val self = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
            try {
                val pages: List<Any> = withContext(Dispatchers.IO) { LocalLibrary.getMangaChapterPages(ctx, bookId, idx) }
                if (epoch != chaptersEpoch) return@launch
                if (pages.isEmpty()) {
                    loadedChapters = loadedChapters + (idx to LoadedMangaChapter(
                        idx,
                        ch.first,
                        ch.second,
                        emptyList(),
                        isLoading = false,
                        error = "本章没有获取到图片，请点击重试"
                    ))
                } else {
                    loadedChapters = loadedChapters + (idx to LoadedMangaChapter(idx, ch.first, ch.second, pages, isLoading = false))
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
            } catch (e: Exception) {
                if (epoch == chaptersEpoch) {
                    loadedChapters = loadedChapters + (idx to LoadedMangaChapter(idx, ch.first, ch.second, emptyList(), isLoading = false, error = e.message ?: "画卷加载失败"))
                }
            } finally {
                if (chapterLoadJobs[idx] === self) chapterLoadJobs.remove(idx)
            }
        }
        chapterLoadJobs[idx] = job
        return job
    }

    LaunchedEffect(allChapters.size, currentChapterIdx) {
        if (allChapters.isNotEmpty() && currentChapterIdx >= 0) {
            loadChapterPages(currentChapterIdx)
        }
    }

    val renderedChapters = remember(loadedChapters) { loadedChapters.values.sortedBy { it.index } }

    val flatItems = remember(loadedChapters, loadingChapterList, chapterListError, allChapters.size, currentChapterIdx) {
        buildList {
            add(MangaFlatItem.TopAnchor)
            if (loadingChapterList) {
                add(MangaFlatItem.CatalogLoading())
            } else if (chapterListError != null) {
                add(MangaFlatItem.CatalogError(chapterListError ?: "目录加载失败"))
            } else {
                val minLoadedIdx = loadedChapters.keys.minOrNull() ?: currentChapterIdx
                if (minLoadedIdx > 0) add(MangaFlatItem.PrevLoader(minLoadedIdx))
                renderedChapters.forEach { chapter ->
                    add(MangaFlatItem.ChapterHeader(chapter))
                    when {
                        chapter.isLoading -> add(MangaFlatItem.ChapterLoading(chapter))
                        chapter.error != null -> add(MangaFlatItem.ChapterError(chapter))
                        chapter.pages.isEmpty() -> add(MangaFlatItem.ChapterEmpty(chapter))
                        else -> chapter.pages.forEachIndexed { pageIdx, pageItem ->
                            add(MangaFlatItem.Page(chapter.index, pageIdx, pageItem, chapter.pages.size, chapter.id))
                        }
                    }
                }
                val maxLoaded = loadedChapters.keys.maxOrNull() ?: currentChapterIdx
                add(MangaFlatItem.Footer(maxLoaded >= allChapters.size - 1))
                add(MangaFlatItem.ExitButton)
                add(MangaFlatItem.BottomSpacer)
            }
        }
    }

    val isComicImport = source == ComicArchiveReader.SOURCE
    val comicPagesByKey = remember(flatItems, isComicImport) {
        if (isComicImport) flatItems.filterIsInstance<MangaFlatItem.Page>().associateBy { it.key } else emptyMap()
    }
    val currentComicPagesByKey by androidx.compose.runtime.rememberUpdatedState(comicPagesByKey)
    val resumeComicPosition = remember(bookId) {
        if (isComicImport) ReadingProgressManager.getChapterPosition(ctx, bookId, "0") else null
    }
    var comicPositionRestored by remember(bookId) { mutableStateOf(!isComicImport) }
    var lastComicPosition by remember(bookId) { mutableStateOf<ComicReadingPosition?>(null) }
    fun saveComicPosition(position: ComicReadingPosition) {
        val count = comicPagesByKey.size
        if (count <= 0) return
        val progress = position.progress(count)
        ReadingProgressManager.markChapter(ctx, bookId, bookTitle, author, "0", "全本", progress,
            itemIndex = position.pageIndex, scrollOffset = position.scrollOffset, source = source)
    }
    val latestSaveComicPosition by androidx.compose.runtime.rememberUpdatedState(::saveComicPosition)
    val comicLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(bookId, comicLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (isComicImport && event == Lifecycle.Event.ON_PAUSE) lastComicPosition?.let { latestSaveComicPosition(it) }
        }
        comicLifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            comicLifecycleOwner.lifecycle.removeObserver(observer)
            if (isComicImport) lastComicPosition?.let { latestSaveComicPosition(it) }
        }
    }
    LaunchedEffect(bookId, flatItems) {
        if (!isComicImport || comicPositionRestored) return@LaunchedEffect
        val pages = flatItems.filterIsInstance<MangaFlatItem.Page>()
        if (pages.isEmpty()) return@LaunchedEffect
        val pageIndex = (resumeComicPosition?.itemIndex ?: 0).coerceIn(0, pages.lastIndex)
        val target = flatItems.indexOfFirst { it is MangaFlatItem.Page && it.pageIdx == pageIndex }
        listState.scrollToItem(target)
        snapshotFlow { pageImageState[pages[pageIndex].key] }.first { it == 2 }
        androidx.compose.runtime.withFrameNanos { }
        listState.scrollToItem(target, resumeComicPosition?.scrollOffset ?: 0)
        comicPositionRestored = true
    }
    LaunchedEffect(bookId, comicPositionRestored) {
        if (!isComicImport || !comicPositionRestored) return@LaunchedEffect
        snapshotFlow {
            val layout = listState.layoutInfo
            val visible = layout.visibleItemsInfo.mapNotNull { item ->
                currentComicPagesByKey[item.key]?.let { page ->
                    ComicReadingPosition.Companion.VisiblePage(page.pageIdx, item.offset, item.size, pageImageState[page.key] == 2)
                }
            }
            ComicReadingPosition.fromViewport(visible, layout.viewportStartOffset, layout.viewportEndOffset)
        }.distinctUntilChanged().onEach { position ->
            if (position != null) lastComicPosition = position
        }.conflate().collect {
            withContext(Dispatchers.IO) { lastComicPosition?.let { position -> latestSaveComicPosition(position) } }
            delay(500)
        }
    }

    fun visiblePageImageState(): Int {
        val info = listState.layoutInfo
        var pending = 0
        for (vi in info.visibleItemsInfo) {
            val it = flatItems.getOrNull(vi.index) as? MangaFlatItem.Page ?: continue
            when (pageImageState[it.key] ?: 1) {
                3 -> return 3
                1 -> pending = 1
            }
        }
        return pending
    }

    LaunchedEffect(allChapters.size) {
        snapshotFlow {
            val layout = listState.layoutInfo
            MangaViewportPolicy.nextChapter(
                loadedChapters, allChapters.size,
                layout.visibleItemsInfo.map { MangaViewportPolicy.VisibleItem(it.key, it.offset, it.size) },
                layout.viewportStartOffset, layout.viewportEndOffset
            ) { pageImageState[it] == 2 }
        }.distinctUntilChanged().collect { next ->
            if (next != null) loadChapterPages(next)
        }
    }

    val totalChaptersCount = allChapters.size.coerceAtLeast(1)
    val bookProgress by remember(currentChapterIdx, totalChaptersCount) {
        derivedStateOf {
            val ratio = if (isComicImport) lastComicPosition?.progress(currentComicPagesByKey.size) ?: 0f
                else currentChapterIdx.toFloat() / totalChaptersCount
            ((ratio * 100).roundToInt()).coerceIn(0, 100)
        }
    }

    val activeChapterTitle = remember(allChapters, currentChapterIdx) {
        allChapters.getOrNull(currentChapterIdx)?.second ?: chapterTitle.ifBlank { "第 ${currentChapterIdx + 1} 话" }
    }

    val latestFlatItems by androidx.compose.runtime.rememberUpdatedState(flatItems)
    LaunchedEffect(bookId) {
        snapshotFlow {
            val info = listState.layoutInfo
            MangaViewportPolicy.currentChapter(
                latestFlatItems,
                info.visibleItemsInfo.map { MangaViewportPolicy.VisibleItem(it.key, it.offset, it.size) },
                info.viewportStartOffset, info.viewportEndOffset
            ) { pageImageState[it] == 2 }
        }.distinctUntilChanged().collect { chIdx ->
            if (chIdx != null && chIdx != currentChapterIdx && chIdx in allChapters.indices) {
                currentChapterIdx = chIdx
            }
        }
    }

    LaunchedEffect(bookId, currentChapterIdx, activeChapterTitle) {
        if (!isComicImport && allChapters.isNotEmpty() && currentChapterIdx >= 0) {
            val chId = allChapters.getOrNull(currentChapterIdx)?.first ?: currentChapterIdx.toString()
            val effectiveSource = if (isLocal) (LocalLibrary.getBookMeta(ctx, bookId)?.source ?: source) else source
            val totalChaps = allChapters.size.coerceAtLeast(1)
            val chapProgress = ((currentChapterIdx + 1).toFloat() / totalChaps).coerceIn(0f, 1f)
            ReadingProgressManager.markChapter(ctx, bookId, bookTitle, author, chId, activeChapterTitle, chapProgress, source = effectiveSource)
        }
    }

    LaunchedEffect(showOverlay, showFakeWatchface, showCatalogDialog) {
        if (showOverlay || showFakeWatchface || showCatalogDialog) {
            if (autoRead) {
                autoRead = false
                SettingsManager.setAutoRead(ctx, false)
            }
        }
    }

    LaunchedEffect(autoRead, continuousScroll, renderedChapters.size, loadedChapters, currentChapterIdx, flatItems.size) {
        if (!autoRead) return@LaunchedEffect
        val density = ctx.resources.displayMetrics.density

        while (renderedChapters.none { it.pages.isNotEmpty() }) {
            if (!autoRead) return@LaunchedEffect
            if (renderedChapters.any { it.error != null }) {
                stopAutoRead("图片加载失败，请点击重试")
                return@LaunchedEffect
            }
            delay(150)
        }

        if (mangaZoom > 1.001f) {
            stopMangaFling()
            mangaZoom = 1f
            mangaPanX = 0f
        }

        if (continuousScroll) {
            val speed = autoReadScrollDistance.coerceIn(20, 400) * density / 60f
            var bottomConfirm = 0
            var imageWaitSince = 0L
            while (autoRead) {
                if (renderedChapters.any { it.error != null }) {
                    stopAutoRead("图片加载失败，请点击重试")
                    return@LaunchedEffect
                }
                if (!isForeground || showOverlay || showFakeWatchface || showCatalogDialog) { delay(100); continue }
                when (visiblePageImageState()) {
                    3 -> {
                        stopAutoRead("图片加载失败，请点击重试")
                        return@LaunchedEffect
                    }
                    1 -> {
                        val nowMs = System.currentTimeMillis()
                        if (imageWaitSince == 0L) imageWaitSince = nowMs
                        if (nowMs - imageWaitSince > 30_000L) {
                            stopAutoRead("图片加载超时，已暂停自动阅读")
                            return@LaunchedEffect
                        }
                        delay(120)
                        continue
                    }
                    else -> imageWaitSince = 0L
                }
                try {
                    scrollViewport(speed)
                } catch (_: Exception) { delay(100); continue }
                delay(16)

                if (!listState.canScrollForward && mangaZoom <= 1.001f) {
                    bottomConfirm++
                    val maxIdx = loadedChapters.keys.maxOrNull() ?: 0
                    if (maxIdx >= allChapters.size - 1 && bottomConfirm > 5) {
                        AppToast.show(ctx, "已到全本漫画末尾")
                        autoRead = false
                        SettingsManager.setAutoRead(ctx, false)
                        break
                    }
                } else {
                    bottomConfirm = 0
                }
            }
        } else {
            var imageWaitSince = 0L
            while (autoRead) {
                delay((autoReadInterval * 1000L).coerceAtLeast(1000L))
                if (renderedChapters.any { it.error != null }) {
                    stopAutoRead("图片加载失败，请点击重试")
                    return@LaunchedEffect
                }
                if (!isForeground || !autoRead || showOverlay || showFakeWatchface || showCatalogDialog) continue
                when (visiblePageImageState()) {
                    3 -> {
                        stopAutoRead("图片加载失败，请点击重试")
                        return@LaunchedEffect
                    }
                    1 -> {
                        val nowMs = System.currentTimeMillis()
                        if (imageWaitSince == 0L) imageWaitSince = nowMs
                        if (nowMs - imageWaitSince > 30_000L) {
                            stopAutoRead("图片加载超时，已暂停自动阅读")
                            return@LaunchedEffect
                        }
                        continue
                    }
                    else -> imageWaitSince = 0L
                }
                val scrollPx = autoReadScrollDistance.coerceIn(30, 400) * density
                try {
                    val steps = (scrollPx / 12).toInt().coerceIn(3, 25)
                    val stepPx = scrollPx / steps
                    for (i in 0 until steps) {
                        if (!autoRead || showOverlay || showFakeWatchface || showCatalogDialog) break
                        scrollViewport(stepPx)
                        delay(16)
                    }
                } catch (_: Exception) { }

                if (!listState.canScrollForward && mangaZoom <= 1.001f) {
                    val maxIdx = loadedChapters.keys.maxOrNull() ?: 0
                    if (maxIdx >= allChapters.size - 1) {
                        AppToast.show(ctx, "已到全本漫画末尾")
                        autoRead = false
                        SettingsManager.setAutoRead(ctx, false)
                        break
                    }
                }
            }
        }
    }

    val rotarySensitivity = SettingsManager.rotarySensitivityState.intValue / 100f
    val rotaryHaptic by SettingsManager.rotaryHapticState
    val localView = LocalView.current
    val rotaryScrollController = remember(scope, listState) {
        LinearRotaryScrollController(scope, listState)
    }
    val drawerRotaryScrollController = remember(scope, drawerListState) {
        LinearRotaryScrollController(scope, drawerListState)
    }
    DisposableEffect(rotaryScrollController, drawerRotaryScrollController) {
        onDispose {
            rotaryScrollController.cancel()
            drawerRotaryScrollController.cancel()
        }
    }
    var rotaryHapticAccumulator by remember { mutableFloatStateOf(0f) }

    fun performMangaHaptic(delta: Float) {
        if (!rotaryHaptic) return
        rotaryHapticAccumulator += abs(delta)
        if (rotaryHapticAccumulator >= 20f) {
            rotaryHapticAccumulator = 0f
            try {
                if (!localView.performHapticFeedback(18)) {
                    localView.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                }
            } catch (_: Throwable) {}
        }
    }

    fun mangaRotaryScroll(rawDelta: Float): Boolean {
        if (rawDelta == 0f || !rawDelta.isFinite()) return false
        val delta = rawDelta * rotarySensitivity / mangaZoom
        rotaryScrollController.scrollBy(delta)
        performMangaHaptic(delta)
        return true
    }

    fun mangaDrawerRotaryScroll(rawDelta: Float): Boolean {
        if (rawDelta == 0f || !rawDelta.isFinite()) return false
        drawerRotaryScrollController.scrollBy(rawDelta)
        performMangaHaptic(rawDelta)
        return true
    }

    DisposableEffect(rotarySensitivity, rotaryHaptic, showOverlay, showCatalogDialog, showFakeWatchface) {
        if (showFakeWatchface) {
            RotaryScrollDispatcher.onRotaryScroll = null
        } else if (showOverlay) {
            RotaryScrollDispatcher.onRotaryScroll = { rawDelta ->
                mangaDrawerRotaryScroll(rawDelta)
            }
        } else if (!showCatalogDialog) {
            RotaryScrollDispatcher.onRotaryScroll = { rawDelta ->
                mangaRotaryScroll(rawDelta)
            }
        } else {
            RotaryScrollDispatcher.onRotaryScroll = null
        }
        onDispose {
            RotaryScrollDispatcher.onRotaryScroll = null
        }
    }

    LaunchedEffect(loadingChapterList, showOverlay, showCatalogDialog, showFakeWatchface) {
        if (showFakeWatchface) return@LaunchedEffect
        if (showOverlay) {
            kotlinx.coroutines.delay(50)
            try { drawerFocusRequester.requestFocus() } catch (_: Throwable) {}
        } else if (!showCatalogDialog && !loadingChapterList) {
            kotlinx.coroutines.delay(80)
            repeat(8) {
                val ok = try { readerFocusRequester.requestFocus() } catch (_: Throwable) { false }
                if (ok) return@LaunchedEffect
                kotlinx.coroutines.delay(120)
            }
        }
    }

    val fakeWatchfaceEnabled = false

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppPalette.Background)
            .onSizeChanged {
                viewportW = it.width.toFloat()
                viewportH = it.height.toFloat()
            }
    ) {
        LazyColumn(
            modifier = Modifier
                .testTag("manga-pages")
                .fillMaxSize()
                .onRotaryScrollEvent { event ->
                    mangaRotaryScroll(event.verticalScrollPixels)
                }
                .focusRequester(readerFocusRequester)
                .focusable()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        stopMangaFling()
                        awaitFirstDown(requireUnconsumed = false)
                        val tracker = VelocityTracker()
                        var transforming = false
                        val panScale = SettingsManager.mangaPanSensitivityState.intValue
                            .coerceIn(40, 300) / 100f
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressed = event.changes.count { it.pressed }
                            if (pressed == 0) break

                            val zoomChange = event.calculateZoom()
                            val pan = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = false)

                            if (!transforming) {
                                val multiTouch = pressed >= 2
                                val zoomedDrag = mangaZoom > 1.001f && pan.getDistance() > viewConfiguration.touchSlop
                                val pinching = pressed >= 2 && abs(zoomChange - 1f) > 0.004f
                                if (multiTouch && (zoomedDrag || pinching) || zoomedDrag) transforming = true
                            }

                            if (transforming && pan.x.isFinite() && pan.y.isFinite() && zoomChange.isFinite() && zoomChange > 0f) {
                                val oldZoom = mangaZoom
                                val newZoom = (oldZoom * zoomChange).coerceIn(1f, MangaMaxZoom)
                                val ratio = newZoom / oldZoom.coerceAtLeast(0.001f)

                                val focalPanX = (centroid.x - viewportW / 2f) * (1f - ratio) + mangaPanX * ratio
                                mangaPanX = (focalPanX + pan.x * panScale).coerceIn(-maxPanX(newZoom), maxPanX(newZoom))

                                val focalScrollY = (centroid.y - viewportH / 2f) * (1f / oldZoom - 1f / newZoom)
                                val dragScrollY = -pan.y / newZoom * panScale
                                val dy = focalScrollY + dragScrollY
                                if (abs(dy) > 0.01f) listState.dispatchRawDelta(dy)

                                mangaZoom = newZoom
                                if (newZoom <= 1.001f) mangaPanX = 0f
                                event.changes.forEach { it.consume() }
                                event.changes.firstOrNull { it.pressed }?.let {
                                    tracker.addPosition(it.uptimeMillis, it.position)
                                }
                            }
                        }
                        if (transforming && mangaZoom > 1.001f && tracker.calculateVelocity().let { abs(it.x) > 90f || abs(it.y) > 90f }) {
                            val v = tracker.calculateVelocity()
                            startMangaFling(v.x * panScale, v.y * panScale)
                        }
                    }
                }
                .pointerInput(autoRead) {
                    detectTapGestures(
                        onDoubleTap = { pos ->
                            val now = android.os.SystemClock.uptimeMillis()
                            tapWindow.removeAll { now - it.first > 400L }
                            tapWindow.add(now to 1f)
                            if (tapWindow.size >= 3) {
                                tapWindow.clear()
                                toggleMangaZoom(pos.x)
                                toggleMangaZoom(pos.x)
                                toggleAutoRead()
                            } else {
                                toggleMangaZoom(pos.x)
                            }
                        },
                        onLongPress = {
                            if (autoRead) {
                                autoRead = false
                                SettingsManager.setAutoRead(ctx, false)
                            }
                            showOverlay = true
                        },
                        onTap = {
                            try { readerFocusRequester.requestFocus() } catch (_: Throwable) {}
                            if (autoRead) {
                                autoRead = false
                                SettingsManager.setAutoRead(ctx, false)
                                AppToast.show(ctx, "自动阅读已暂停")
                            }
                        }
                    )
                }
                .graphicsLayer {
                    scaleX = mangaZoom
                    scaleY = mangaZoom
                    translationX = mangaPanX
                    transformOrigin = TransformOrigin.Center
                },
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (mangaSeamless) 0.dp else 4.dp),
            contentPadding = PaddingValues(top = 16.dp, bottom = 16.dp)
        ) {
            items(flatItems, key = { it.key }) { item ->
                when (item) {
                    MangaFlatItem.TopAnchor -> Spacer(Modifier.height(1.dp))

                    is MangaFlatItem.CatalogLoading -> Column(
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.height(10.dp))
                        Text("正在加载漫画目录...", style = MaterialTheme.typography.bodySmall, color = AppPalette.Accent)
                    }

                    is MangaFlatItem.CatalogError -> Column(
                        modifier = Modifier.fillMaxWidth().padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            item.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center
                        )
                    }
                    is MangaFlatItem.PrevLoader -> Button(
                        onClick = {
                            val prevIdx = item.prevIdx - 1
                            val job = loadChapterPages(prevIdx)
                            scope.launch { job?.join(); listState.scrollToItem(0) }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AppPalette.SurfaceHigh)
                    ) {
                        Text("点击加载上一话 · 第 ${item.prevIdx} 话", style = MaterialTheme.typography.labelSmall)
                    }

                    is MangaFlatItem.ChapterHeader -> Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(2.dp)
                                .clip(CircleShape)
                                .background(AppPalette.Accent.copy(alpha = 0.5f))
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "第 ${item.chapter.index + 1} 话 · ${item.chapter.title}",
                            style = MaterialTheme.typography.labelMedium,
                            color = AppPalette.Accent,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                    }

                    is MangaFlatItem.ChapterLoading -> Column(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.height(8.dp))
                        Text("正在拉取画卷...", style = MaterialTheme.typography.bodySmall, color = AppPalette.Accent)
                    }

                    is MangaFlatItem.ChapterError -> Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            item.chapter.error ?: "画卷加载失败",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { loadChapterPages(item.chapter.index) },
                            colors = ButtonDefaults.buttonColors(containerColor = AppPalette.AccentDim)
                        ) {
                            Text("点击重试")
                        }
                    }

                    is MangaFlatItem.ChapterEmpty -> Text(
                        "本章暂无可展示画卷",
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(16.dp),
                        color = Color.White.copy(alpha = 0.5f)
                    )

                    is MangaFlatItem.Page -> MangaPageImage(
                        pageItem = item.pageItem,
                        source = source,
                        seamless = mangaSeamless,
                        pageLabel = "${item.pageIdx + 1}/${item.totalPages}",
                        chapterId = item.chapterId,
                        onError = { stopAutoRead("图片加载失败，请点击重试") },
                        onLoadState = { st -> pageImageState[item.key] = st }
                    )

                    is MangaFlatItem.Footer -> Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (item.atEnd) {
                            Text(
                                "── 已到全本漫画末尾 ──",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.4f)
                            )
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.5.dp)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "下滑自动衔接下一话...",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AppPalette.Accent.copy(alpha = 0.8f)
                                )
                            }
                        }
                    }

                    MangaFlatItem.ExitButton -> BottomEdgeBackButton(
                        onClick = onBack,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)
                    )

                    MangaFlatItem.BottomSpacer -> Spacer(Modifier.height(16.dp))
                }
            }
        }

        if (autoRead) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 26.dp)
                    .widthIn(max = 136.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.75f))
                    .border(1.dp, AppPalette.Accent.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                    .clickable {
                        autoRead = false
                        SettingsManager.setAutoRead(ctx, false)
                        AppToast.show(ctx, "自动阅读已暂停")
                    }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(11.dp),
                        tint = AppPalette.Accent
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "自动滚动中 · 点击屏幕暂停",
                        fontSize = 9.sp,
                        color = Color.White,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        lineHeight = 11.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = showOverlay,
            enter = fadeIn(tween(200)) + slideInVertically(tween(280, easing = LinearOutSlowInEasing)) { it },
            exit = fadeOut(tween(160)) + slideOutVertically(tween(220, easing = LinearOutSlowInEasing)) { it },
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
                        .onRotaryScrollEvent { event ->
                            mangaDrawerRotaryScroll(event.verticalScrollPixels)
                        }
                        .focusRequester(drawerFocusRequester)
                        .focusable(),
                    state = drawerListState,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    scalingParams = rememberScalingParams(),
                    rotaryScrollableBehavior = null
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
                                    "漫画设置",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }
                    }

                    item {
                        val curChapIdx = currentChapterIdx.coerceAtLeast(0)
                        val chapRatio = if (isComicImport) lastComicPosition?.progress(currentComicPagesByKey.size) ?: 0f
                            else (curChapIdx.toFloat() / totalChaptersCount).coerceIn(0f, 1f)

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp, vertical = 3.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFF181C24))
                                .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(14.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Filled.MenuBook,
                                            contentDescription = null,
                                            modifier = Modifier.size(13.dp),
                                            tint = AppPalette.Accent
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            "全本进度",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                    }
                                    Text(
                                        "$bookProgress%",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = AppPalette.Accent
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                LinearProgressIndicator(
                                    progress = { chapRatio },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(CircleShape),
                                    color = AppPalette.Accent,
                                    trackColor = Color.White.copy(alpha = 0.12f)
                                )
                                Spacer(Modifier.height(5.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "第 ${curChapIdx + 1} / $totalChaptersCount 话",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 10.sp,
                                        color = Color(0xFFD0D0D0),
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        activeChapterTitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 10.sp,
                                        color = Color(0xFFD0D0D0),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1.4f)
                                    )
                                }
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
                                            "漫画详情与目录",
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

                    item {
                        Button(
                            onClick = {
                                mangaSeamless = !mangaSeamless
                                SettingsManager.setMangaSeamless(ctx, mangaSeamless)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            border = if (mangaSeamless) BorderStroke(1.2.dp, AppPalette.Accent.copy(alpha = 0.7f)) else BorderStroke(1.dp, Color(0x33FFFFFF)),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (mangaSeamless) AppPalette.AccentDim else Color(0xFF1E232B),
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
                                            .background(if (mangaSeamless) AppPalette.Accent.copy(alpha = 0.2f) else Color(0x22FFFFFF)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = if (mangaSeamless) Icons.Filled.ViewStream else Icons.Filled.Splitscreen,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp),
                                            tint = if (mangaSeamless) AppPalette.Accent else Color.White.copy(alpha = 0.8f)
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "去图片分割线",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White
                                    )
                                }
                                Text(
                                    if (mangaSeamless) "无缝(已去线)" else "保留间隙",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (mangaSeamless) AppPalette.Accent else Color.White.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }

                    item {
                        Button(
                            onClick = {
                                autoRead = !autoRead
                                SettingsManager.setAutoRead(ctx, autoRead)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            border = if (autoRead) BorderStroke(1.2.dp, AppPalette.Accent.copy(alpha = 0.7f)) else BorderStroke(1.dp, Color(0x33FFFFFF)),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (autoRead) AppPalette.AccentDim else Color(0xFF1E232B),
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
                                    Text(
                                        "自动阅读",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White
                                    )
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
                            Text(
                                "关闭面板后开始自动阅读",
                                style = MaterialTheme.typography.labelSmall,
                                color = AppPalette.Accent.copy(alpha = 0.75f),
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }

                    if (autoRead) {
                        item {
                            Button(
                                onClick = {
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
                                                if (continuousScroll) Icons.Filled.VerticalAlignBottom else Icons.Filled.Timer,
                                                contentDescription = null,
                                                modifier = Modifier.size(15.dp),
                                                tint = AppPalette.Accent
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            "翻页模式",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color.White
                                        )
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
                            MangaSettingStepper(
                                label = "翻页间隔",
                                valueText = "${autoReadInterval} 秒",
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
                        val label = if (continuousScroll) "滚动速度" else "翻页距离"
                        val unit = if (continuousScroll) "px/s" else "dp"
                        item {
                            MangaSettingStepper(
                                label = label,
                                valueText = "$autoReadScrollDistance $unit",
                                onDecrease = {
                                    autoReadScrollDistance = (autoReadScrollDistance - 20).coerceAtLeast(20)
                                    SettingsManager.setAutoReadScrollDistance(ctx, autoReadScrollDistance)
                                },
                                onIncrease = {
                                    autoReadScrollDistance = (autoReadScrollDistance + 20).coerceAtMost(400)
                                    SettingsManager.setAutoReadScrollDistance(ctx, autoReadScrollDistance)
                                }
                            )
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(
                                onClick = {
                                    if (currentChapterIdx > 0) {
                                        val target = currentChapterIdx - 1
                                        currentChapterIdx = target
                                        loadedChapters = emptyMap()
                                        chaptersEpoch++
                                        val job = loadChapterPages(target)
                                        scope.launch { job?.join(); listState.scrollToItem(0) }
                                        showOverlay = false
                                    }
                                },
                                enabled = currentChapterIdx > 0,
                                modifier = Modifier.weight(1f).height(42.dp),
                                border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF1E232B),
                                    contentColor = Color.White,
                                    disabledContainerColor = Color(0xFF15181E),
                                    disabledContentColor = Color.White.copy(alpha = 0.3f)
                                )
                            ) {
                                Text("上一话", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                            }

                            Button(
                                onClick = {
                                    if (currentChapterIdx < totalChaptersCount - 1) {
                                        val target = currentChapterIdx + 1
                                        currentChapterIdx = target
                                        loadedChapters = emptyMap()
                                        chaptersEpoch++
                                        val job = loadChapterPages(target)
                                        scope.launch { job?.join(); listState.scrollToItem(0) }
                                        showOverlay = false
                                    }
                                },
                                enabled = currentChapterIdx < totalChaptersCount - 1,
                                modifier = Modifier.weight(1f).height(42.dp),
                                border = BorderStroke(1.2.dp, AppPalette.Accent.copy(alpha = 0.7f)),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AppPalette.AccentDim,
                                    contentColor = Color.White,
                                    disabledContainerColor = Color(0xFF15181E),
                                    disabledContentColor = Color.White.copy(alpha = 0.3f)
                                )
                            ) {
                                Text("下一话", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                            }
                        }
                    }

                    item {
                        Button(
                            onClick = {
                                showOverlay = false
                                showCatalogDialog = true
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF1E232B),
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
                                        Icons.AutoMirrored.Filled.List,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                        tint = AppPalette.Accent
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "漫画目录选章",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                            }
                        }
                    }

                    item {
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
                                    "返回漫画阅读",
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
                                    Icons.Filled.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(13.dp),
                                    tint = Color.White.copy(alpha = 0.55f)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text("退出阅读 (返回上一页)", style = MaterialTheme.typography.labelSmall, fontSize = 11.sp)
                            }
                        }
                    }

                    item { Spacer(Modifier.height(18.dp)) }
                }
            }
        }

        AnimatedVisibility(
            visible = showCatalogDialog,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(140)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(AppPalette.Background)
            ) {
                val catalogListState = rememberScalingLazyListState()

                ScalingLazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp)
                        .rotaryFocusGroup(),
                    state = catalogListState,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    rotaryScrollableBehavior = rememberNativeRotaryBehavior(catalogListState, rotaryHaptic)
                ) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "目录 (共 ${allChapters.size} 话)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = AppPalette.Accent
                            )
                            IconButton(onClick = { showCatalogDialog = false }) {
                                Icon(Icons.Filled.Close, contentDescription = "关闭", tint = Color.White)
                            }
                        }
                    }

                    allChapters.forEachIndexed { idx, ch ->
                        val isSelected = idx == currentChapterIdx
                        item(key = "catalog_ch_${ch.first}_$idx") {
                            Button(
                                onClick = {
                                    showCatalogDialog = false
                                    currentChapterIdx = idx
                                    loadedChapters = emptyMap()
                                    chaptersEpoch++
                                    val job = loadChapterPages(idx)
                                    scope.launch { job?.join(); listState.scrollToItem(0) }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                border = if (isSelected) BorderStroke(1.2.dp, AppPalette.Accent.copy(alpha = 0.7f)) else BorderStroke(1.dp, Color(0x28FFFFFF)),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isSelected) AppPalette.AccentDim else Color(0xFF1E232B),
                                    contentColor = Color.White
                                )
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        ch.second.ifBlank { "第 ${idx + 1} 话" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isSelected) AppPalette.Accent else Color.White,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (isSelected) {
                                        Text(
                                            "当前",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontSize = 9.sp,
                                            color = AppPalette.Accent
                                        )
                                    }
                                }
                            }
                        }
                    }

                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }

    }
}

@Composable
private fun MangaPageImage(
    pageItem: Any,
    source: String,
    seamless: Boolean,
    pageLabel: String,
    chapterId: String = "",
    onError: (() -> Unit)? = null,
    onLoadState: ((Int) -> Unit)? = null
) {
    val ctx = LocalContext.current
    val imageLoader = remember(ctx) { MangaImageLoader.get(ctx) }
    var retryTick by remember(pageItem) { mutableIntStateOf(0) }
    val imageData = pageItem
    val placeholderHeight = (LocalConfiguration.current.screenWidthDp * 1.4f).dp

    val maxDecodeWidthPx = remember(ctx) {
        (ctx.resources.displayMetrics.widthPixels * 2).coerceIn(512, 1280)
    }
    val request = remember(imageData, source, retryTick, chapterId, maxDecodeWidthPx) {
        ImageRequest.Builder(ctx)
            .data(imageData)
            .size(maxDecodeWidthPx, 3072)
            .precision(coil.size.Precision.INEXACT)
            .bitmapConfig(android.graphics.Bitmap.Config.RGB_565)
            .crossfade(false)
            .build()
    }

    SubcomposeAsyncImage(
        model = request,
        contentDescription = "漫画页 $pageLabel",
        imageLoader = imageLoader,
        contentScale = ContentScale.FillWidth,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (seamless) Modifier else Modifier.padding(vertical = 1.5.dp)),
        onLoading = { onLoadState?.invoke(1) },
        onSuccess = { onLoadState?.invoke(2) },
        onError = {
            onLoadState?.invoke(3)
            onError?.invoke()
        },
        loading = {
            MangaPagePlaceholder(pageLabel = pageLabel, error = false, onRetry = null,
                modifier = Modifier.fillMaxWidth().height(placeholderHeight))
        },
        error = {
            MangaPagePlaceholder(pageLabel = pageLabel, error = true, onRetry = { retryTick++ },
                modifier = Modifier.fillMaxWidth().height(placeholderHeight))
        }
    )
}

@Composable
fun MangaPagePlaceholder(
    pageLabel: String,
    error: Boolean,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier.fillMaxSize()
) {
    Box(
        modifier = modifier
            .background(Color(0xFF101216))
            .then(if (onRetry != null) Modifier.clickable { onRetry() } else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 18.dp)
        ) {
            if (error) {
                Icon(
                    imageVector = Icons.Filled.BrokenImage,
                    contentDescription = null,
                    tint = AppPalette.Accent.copy(alpha = 0.85f),
                    modifier = Modifier.size(22.dp)
                )
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.dp
                )
            }
            Spacer(Modifier.height(8.dp))
            MangaIndeterminateBar(active = !error)
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (error) "图片加载失败 · 点击重试" else "图片加载中 $pageLabel",
                style = MaterialTheme.typography.labelSmall,
                color = if (error) Color.White.copy(alpha = 0.75f) else AppPalette.Accent.copy(alpha = 0.9f),
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun MangaIndeterminateBar(active: Boolean) {
    val transition = rememberInfiniteTransition(label = "manga_bar")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "manga_bar_progress"
    )

    Box(
        modifier = Modifier
            .width(96.dp)
            .height(3.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(Color.White.copy(alpha = 0.12f)),
        contentAlignment = Alignment.CenterStart
    ) {
        if (active) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.45f)
                    .height(3.dp)
                    .offset(x = ((progress * 2f - 0.45f) * 96).dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(AppPalette.Accent)
            )
        }
    }
}

@Composable
private fun MangaSettingStepper(
    label: String,
    valueText: String,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 3.dp)
            .background(Color(0xFF181C24), RoundedCornerShape(12.dp))
            .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.85f), fontWeight = FontWeight.Medium)
            Text(valueText, style = MaterialTheme.typography.labelSmall, color = AppPalette.Accent, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onDecrease,
                modifier = Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(19.dp)),
                contentPadding = PaddingValues(0.dp),
                border = BorderStroke(1.dp, Color(0x38FFFFFF)),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF262C36),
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
                    containerColor = Color(0xFF262C36),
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
