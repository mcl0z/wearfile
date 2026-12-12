package com.wearfile.mcl.directlink

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ProgressIndicatorDefaults
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.formatFileSize
import com.wearfile.mcl.ui.motion.FadingOverlay
import com.wearfile.mcl.ui.wear.BackEdgeButton
import com.wearfile.mcl.ui.wear.WearConfirmDialog
import com.wearfile.mcl.ui.wear.WearEditRow
import com.wearfile.mcl.ui.wear.WearInputDialog
import com.wearfile.mcl.ui.wear.WearListButton
import com.wearfile.mcl.ui.wear.WearPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.Call
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private sealed class DlDialog {
    data object InputShareText : DlDialog()
    data object InputPassword : DlDialog()
    data object CustomApi : DlDialog()
    data class EntryActions(val entry: ResolvedEntry) : DlDialog()
    data object ConfirmCancelDownload : DlDialog()
}

private data class FolderCrumb(
    val parentId: String,
    val title: String,
    val filesetId: String?,
    val subListUrl: String? = null
)

private sealed class DirectLinkResultPageData {
    data class ListPage(
        val share: ExtractedShare,
        val title: String,
        val entries: List<ResolvedEntry>,
        val folderStack: List<FolderCrumb>,
        val canLoadMore: Boolean,
        val currentPage: Int
    ) : DirectLinkResultPageData()

    data class SingleFilePage(
        val share: ExtractedShare,
        val info: DirectDownloadInfo
    ) : DirectLinkResultPageData()
}

@Composable
fun DirectLinkScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var rawInput by remember { mutableStateOf("") }
    var manualPassword by remember { mutableStateOf("") }
    var customApi by remember { mutableStateOf(DirectLinkPrefs.customLanzouApi(context)) }
    var history by remember { mutableStateOf(DirectLinkPrefs.history(context)) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val parsedPreview = remember(rawInput, manualPassword) {
        DirectLinkParser.extractFromText(rawInput, manualPassword)
    }

    var resultPage by remember { mutableStateOf<DirectLinkResultPageData?>(null) }

    val downloadFlow = remember { MutableStateFlow<DirectDownloadState?>(null) }
    val downloadState by downloadFlow.collectAsState()

    var resolvingText by remember { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<DlDialog?>(null) }

    val cancelDownloadFlag = remember { AtomicBoolean(false) }
    val activeDownloadCall = remember { AtomicReference<Call?>(null) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    var resolveJob by remember { mutableStateOf<Job?>(null) }

    fun cancelActiveDownload() {
        cancelDownloadFlag.set(true)
        runCatching { activeDownloadCall.get()?.cancel() }
        downloadJob?.cancel()
        downloadFlow.value?.let { cur ->
            if (cur.isActive) {
                downloadFlow.value = cur.copy(
                    phase = DirectDownloadPhase.CANCELLED,
                    speedBytesPerSec = 0L,
                    errorMessage = context.getString(R.string.dl_cancelled)
                )
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            resolveJob?.cancel()
            cancelDownloadFlag.set(true)
            runCatching { activeDownloadCall.get()?.cancel() }
            downloadJob?.cancel()
        }
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, context.getString(R.string.dl_copied), Toast.LENGTH_SHORT).show()
    }

    fun launchDownload(
        initialFileName: String,
        directInfo: DirectDownloadInfo? = null,
        sourceEntry: ResolvedEntry? = null
    ) {
        cancelDownloadFlag.set(false)
        downloadJob?.cancel()
        val initialExpected = directInfo?.expectedSize?.takeIf { it > 0L }
            ?: sourceEntry?.size?.takeIf { it > 0L }
            ?: -1L

        downloadFlow.value = DirectDownloadState(
            fileName = initialFileName,
            info = directInfo,
            sourceEntry = sourceEntry,
            phase = DirectDownloadPhase.PREPARING,
            downloadedBytes = 0L,
            totalBytes = initialExpected,
            speedBytesPerSec = 0L
        )

        downloadJob = scope.launch {
            try {
                val resolvedInfo = if (sourceEntry != null) {
                    DirectLinkRepository.resolveEntryDirect(
                        entry = sourceEntry,
                        customLanzouApi = if (sourceEntry.provider == ShareProvider.LANZOU) customApi else ""
                    )
                } else {
                    directInfo ?: throw IllegalStateException("缺少下载信息")
                }

                if (cancelDownloadFlag.get()) {
                    throw CancellationException("cancelled")
                }

                val knownTotal = resolvedInfo.expectedSize.takeIf { it > 0L } ?: initialExpected
                downloadFlow.value = downloadFlow.value?.copy(
                    fileName = resolvedInfo.fileName,
                    info = resolvedInfo,
                    totalBytes = knownTotal
                )

                val savedFile = DirectLinkRepository.downloadToDownloads(
                    info = resolvedInfo,
                    cancelled = cancelDownloadFlag,
                    activeCallRef = activeDownloadCall,
                    onProgress = { done, total, speed ->
                        val cur = downloadFlow.value ?: return@downloadToDownloads
                        if (cur.phase == DirectDownloadPhase.CANCELLED) return@downloadToDownloads
                        downloadFlow.value = cur.copy(
                            phase = DirectDownloadPhase.DOWNLOADING,
                            downloadedBytes = done,
                            totalBytes = if (total > 0L) total else cur.totalBytes,
                            speedBytesPerSec = speed
                        )
                    }
                )

                val cur = downloadFlow.value
                val finalSize = savedFile.length().takeIf { it > 0L }
                    ?: cur?.downloadedBytes
                    ?: 0L
                downloadFlow.value = (cur ?: DirectDownloadState(fileName = savedFile.name)).copy(
                    fileName = savedFile.name,
                    phase = DirectDownloadPhase.DONE,
                    downloadedBytes = finalSize,
                    totalBytes = finalSize.takeIf { it > 0L } ?: cur?.totalBytes ?: -1L,
                    speedBytesPerSec = 0L,
                    savedFileName = savedFile.name,
                    errorMessage = null
                )
            } catch (e: CancellationException) {
                downloadFlow.value?.let { cur ->
                    if (cur.phase != DirectDownloadPhase.DONE) {
                        downloadFlow.value = cur.copy(
                            phase = DirectDownloadPhase.CANCELLED,
                            speedBytesPerSec = 0L,
                            errorMessage = context.getString(R.string.dl_cancelled)
                        )
                    }
                }
            } catch (err: Throwable) {
                val isCancelled = cancelDownloadFlag.get()
                downloadFlow.value?.let { cur ->
                    downloadFlow.value = cur.copy(
                        phase = if (isCancelled) DirectDownloadPhase.CANCELLED else DirectDownloadPhase.FAILED,
                        speedBytesPerSec = 0L,
                        errorMessage = if (isCancelled) {
                            context.getString(R.string.dl_cancelled)
                        } else {
                            err.message ?: context.getString(R.string.ssh_download_failed)
                        }
                    )
                }
            }
        }
    }

    fun parseShare(
        share: ExtractedShare,
        parentId: String = "",
        filesetId: String? = null,
        page: Int = 1,
        append: Boolean = false,
        pushCrumb: FolderCrumb? = null,
        replaceStack: List<FolderCrumb>? = null,
        subListUrl: String? = null
    ) {
        if (resolvingText != null) return
        resolvingText = context.getString(R.string.dl_resolving)
        errorText = null
        resolveJob = scope.launch {
            val result = runCatching {
                DirectLinkRepository.resolveShare(
                    share = share,
                    parentId = parentId,
                    filesetIdOverride = filesetId,
                    page = page,
                    customLanzouApi = if (share.provider == ShareProvider.LANZOU) customApi else "",
                    subListUrl = subListUrl
                )
            }
            resolvingText = null
            result.onSuccess { res ->
                when (res) {
                    is ResolveResult.SingleDirect -> {
                        DirectLinkPrefs.recordHistory(
                            context,
                            DirectLinkHistoryItem(
                                url = share.url,
                                password = share.password.orEmpty(),
                                title = res.info.fileName,
                                provider = share.provider
                            )
                        )
                        history = DirectLinkPrefs.history(context)
                        resultPage = DirectLinkResultPageData.SingleFilePage(
                            share = share,
                            info = res.info
                        )
                    }
                    is ResolveResult.FileList -> {
                        val prevList = resultPage as? DirectLinkResultPageData.ListPage
                        val mergedEntries = if (append && prevList != null) {
                            prevList.entries + res.entries
                        } else {
                            res.entries
                        }
                        val rootFilesetId = filesetId ?: res.entries.firstOrNull()?.filesetId
                        val nextStack = when {
                            replaceStack != null -> replaceStack
                            pushCrumb != null && prevList != null -> prevList.folderStack + pushCrumb
                            append && prevList != null -> prevList.folderStack
                            else -> listOf(FolderCrumb("", res.title, rootFilesetId))
                        }
                        resultPage = DirectLinkResultPageData.ListPage(
                            share = share,
                            title = nextStack.lastOrNull()?.title?.ifBlank { res.title } ?: res.title,
                            entries = mergedEntries,
                            folderStack = nextStack,
                            canLoadMore = res.canLoadMore,
                            currentPage = page
                        )
                        if (!append && parentId.isEmpty()) {
                            DirectLinkPrefs.recordHistory(
                                context,
                                DirectLinkHistoryItem(
                                    url = share.url,
                                    password = share.password.orEmpty(),
                                    title = res.title,
                                    provider = share.provider
                                )
                            )
                            history = DirectLinkPrefs.history(context)
                        }
                    }
                }
            }.onFailure { err ->
                if (err is DirectLinkException &&
                    (err.kind == DirectLinkException.Kind.NEED_PASSWORD || err.kind == DirectLinkException.Kind.WRONG_PASSWORD)
                ) {
                    errorText = err.message
                    dialog = DlDialog.InputPassword
                } else {
                    val msg = err.message ?: context.getString(R.string.dl_resolve_failed)
                    errorText = msg
                    if (resultPage != null) {
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    fun triggerParseFromInput() {
        val share = DirectLinkParser.extractFromText(rawInput, manualPassword)
        if (share == null) {
            errorText = context.getString(R.string.dl_unsupported_hint)
            return
        }
        if (!share.password.isNullOrBlank() && manualPassword.isBlank()) {
            manualPassword = share.password
        }
        parseShare(share)
    }

    fun pasteFromClipboard() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clipText = cm?.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
        if (clipText.isBlank()) {
            Toast.makeText(context, context.getString(R.string.dl_clipboard_empty), Toast.LENGTH_SHORT).show()
            return
        }
        rawInput = clipText
        val extracted = DirectLinkParser.extractFromText(clipText)
        if (extracted != null) {
            manualPassword = extracted.password.orEmpty()
            errorText = null
            parseShare(extracted)
        } else {
            errorText = context.getString(R.string.dl_unsupported_hint)
        }
    }

    fun copyEntryDirectUrl(entry: ResolvedEntry) {
        if (resolvingText != null) return
        resolvingText = context.getString(R.string.dl_resolving)
        resolveJob = scope.launch {
            val result = runCatching {
                DirectLinkRepository.resolveEntryDirect(
                    entry = entry,
                    customLanzouApi = if (entry.provider == ShareProvider.LANZOU) customApi else ""
                )
            }
            resolvingText = null
            result.onSuccess { info ->
                copyToClipboard(info.fileName, info.url)
            }.onFailure { err ->
                Toast.makeText(
                    context,
                    err.message ?: context.getString(R.string.dl_resolve_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    fun handleResultBack() {
        val page = resultPage
        if (page is DirectLinkResultPageData.ListPage && page.folderStack.size > 1) {
            val nextStack = page.folderStack.dropLast(1)
            val prev = nextStack.last()
            parseShare(
                share = page.share,
                parentId = prev.parentId,
                filesetId = prev.filesetId,
                replaceStack = nextStack,
                subListUrl = prev.subListUrl
            )
        } else {
            resultPage = null
        }
    }

    BackHandler(enabled = downloadState != null) {
        val st = downloadState ?: return@BackHandler
        if (st.isActive) {
            dialog = DlDialog.ConfirmCancelDownload
        } else {
            downloadFlow.value = null
        }
    }
    BackHandler(enabled = downloadState == null && resolvingText != null) {
        resolveJob?.cancel()
        resolvingText = null
    }
    BackHandler(enabled = downloadState == null && resolvingText == null && resultPage != null) {
        handleResultBack()
    }

    Box(Modifier.fillMaxSize()) {
        val activeResult = resultPage
        if (activeResult == null) {
            DirectLinkInputPage(
                rawInput = rawInput,
                manualPassword = manualPassword,
                parsedPreview = parsedPreview,
                errorText = errorText,
                history = history,
                customApi = customApi,
                isResolving = resolvingText != null,
                onPasteAndParse = ::pasteFromClipboard,
                onClickInput = { dialog = DlDialog.InputShareText },
                onClickPassword = { dialog = DlDialog.InputPassword },
                onParseNow = ::triggerParseFromInput,
                onClickHistory = { item ->
                    rawInput = item.url
                    manualPassword = item.password
                    parseShare(ExtractedShare(item.provider, item.url, item.password.ifBlank { null }))
                },
                onClickCustomApi = { dialog = DlDialog.CustomApi },
                onBack = onBack
            )
        } else {
            DirectLinkResultPage(
                data = activeResult,
                onBack = ::handleResultBack,
                onOpenFolder = { listPage, dirEntry ->
                    parseShare(
                        share = listPage.share,
                        parentId = dirEntry.id,
                        filesetId = dirEntry.filesetId,
                        pushCrumb = FolderCrumb(dirEntry.id, dirEntry.name, dirEntry.filesetId, dirEntry.directParserUrl),
                        subListUrl = dirEntry.directParserUrl
                    )
                },
                onClickFileEntry = { entry ->
                    dialog = DlDialog.EntryActions(entry)
                },
                onLoadMore = { listPage ->
                    parseShare(listPage.share, page = listPage.currentPage + 1, append = true)
                },
                onDownloadDirect = { info ->
                    launchDownload(initialFileName = info.fileName, directInfo = info)
                },
                onCopyDirect = { info ->
                    copyToClipboard(info.fileName, info.url)
                }
            )
        }

        FadingOverlay(visible = resolvingText != null && downloadState == null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.82f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    ),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 24.dp)
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = resolvingText.orEmpty(),
                        color = Color.White,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        val shownDownload = remember { mutableStateOf<DirectDownloadState?>(null) }
        if (downloadState != null) shownDownload.value = downloadState

        AnimatedVisibility(
            visible = downloadState != null,
            enter = fadeIn(tween(180)) + scaleIn(tween(200), initialScale = 0.95f),
            exit = fadeOut(tween(160)) + scaleOut(tween(160), targetScale = 0.96f),
            modifier = Modifier.fillMaxSize()
        ) {
            shownDownload.value?.let { st ->
                DirectLinkDownloadPage(
                    state = st,
                    onRequestCancel = { dialog = DlDialog.ConfirmCancelDownload },
                    onRetry = {
                        launchDownload(
                            initialFileName = st.fileName,
                            directInfo = if (st.sourceEntry == null) st.info else null,
                            sourceEntry = st.sourceEntry
                        )
                    },
                    onDismiss = { downloadFlow.value = null }
                )
            }
        }
    }

    when (val d = dialog) {
        DlDialog.InputShareText -> WearInputDialog(
            title = stringResource(R.string.dl_input_share_title),
            initialValue = rawInput,
            placeholder = stringResource(R.string.dl_input_share_placeholder),
            maxLines = 5,
            onConfirm = { input ->
                rawInput = input.trim()
                val extracted = DirectLinkParser.extractFromText(rawInput)
                if (extracted != null) {
                    manualPassword = extracted.password.orEmpty()
                    errorText = null
                } else {
                    errorText = context.getString(R.string.dl_unsupported_hint)
                }
            },
            onDismiss = { dialog = null }
        )

        DlDialog.InputPassword -> WearInputDialog(
            title = stringResource(R.string.dl_pwd_label),
            initialValue = manualPassword,
            placeholder = stringResource(R.string.dl_pwd_optional),
            onConfirm = { pwd ->
                val clean = if (pwd.trim() == "-") "" else pwd.trim()
                manualPassword = clean
                val share = DirectLinkParser.extractFromText(rawInput, clean)
                if (share != null) {
                    errorText = null
                    parseShare(share)
                }
            },
            onDismiss = { dialog = null }
        )

        DlDialog.CustomApi -> WearInputDialog(
            title = stringResource(R.string.dl_custom_api_title),
            initialValue = customApi,
            placeholder = "https://host/api?url={url}&pwd={pwd}",
            maxLines = 3,
            onConfirm = { tpl ->
                val clean = if (tpl.trim() == "-") "" else tpl.trim()
                customApi = clean
                DirectLinkPrefs.setCustomLanzouApi(context, clean)
            },
            onDismiss = { dialog = null }
        )

        is DlDialog.EntryActions -> AlertDialog(
            visible = true,
            onDismissRequest = { dialog = null },
            title = { Text(d.entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            content = {
                item {
                    WearListButton(
                        icon = Icons.Default.Download,
                        label = stringResource(R.string.dl_download_to_watch),
                        onClick = {
                            dialog = null
                            launchDownload(initialFileName = d.entry.name, sourceEntry = d.entry)
                        }
                    )
                }
                item {
                    WearListButton(
                        icon = Icons.Default.ContentCopy,
                        label = stringResource(R.string.dl_copy_direct_url),
                        onClick = {
                            dialog = null
                            copyEntryDirectUrl(d.entry)
                        }
                    )
                }
            }
        )

        DlDialog.ConfirmCancelDownload -> WearConfirmDialog(
            title = stringResource(R.string.dl_cancel_confirm_title),
            confirmText = stringResource(R.string.dl_cancel_confirm_btn),
            onConfirm = {
                dialog = null
                cancelActiveDownload()
            },
            onDismiss = { dialog = null }
        )

        null -> Unit
    }
}

@Composable
private fun DirectLinkInputPage(
    rawInput: String,
    manualPassword: String,
    parsedPreview: ExtractedShare?,
    errorText: String?,
    history: List<DirectLinkHistoryItem>,
    customApi: String,
    isResolving: Boolean,
    onPasteAndParse: () -> Unit,
    onClickInput: () -> Unit,
    onClickPassword: () -> Unit,
    onParseNow: () -> Unit,
    onClickHistory: (DirectLinkHistoryItem) -> Unit,
    onClickCustomApi: () -> Unit,
    onBack: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme

    WearPage(
        title = stringResource(R.string.dl_title),
        edgeButton = { BackEdgeButton(onBack) }
    ) {
        item("paste_now") {
            Button(
                onClick = onPasteAndParse,
                enabled = !isResolving,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.ContentPaste, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.dl_paste_and_parse), maxLines = 1)
            }
        }

        item("share_input_card") {
            Card(onClick = onClickInput, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = stringResource(R.string.dl_input_share_title),
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = rawInput.ifBlank { stringResource(R.string.dl_input_share_hint) },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (rawInput.isBlank()) scheme.onSurfaceVariant else scheme.onSurface,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (parsedPreview != null) {
            item("parsed_preview") {
                val providerLabel = if (parsedPreview.provider == ShareProvider.QQ_FLASH) {
                    stringResource(R.string.dl_qq_short)
                } else {
                    stringResource(R.string.dl_lanzou_short)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(scheme.primaryContainer.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = scheme.primary,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = stringResource(R.string.dl_detected_tag, providerLabel),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.primary,
                                maxLines = 1
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = parsedPreview.url,
                            fontSize = 10.sp,
                            color = scheme.onSurface.copy(alpha = 0.9f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!parsedPreview.password.isNullOrBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.dl_detected_pwd, parsedPreview.password),
                                fontSize = 10.sp,
                                color = scheme.primary,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        if (parsedPreview?.provider == ShareProvider.LANZOU || manualPassword.isNotBlank()) {
            item("pwd_row") {
                WearEditRow(
                    label = stringResource(R.string.dl_pwd_label),
                    value = manualPassword.ifBlank { parsedPreview?.password.orEmpty() },
                    placeholder = stringResource(R.string.dl_pwd_optional),
                    onClick = onClickPassword
                )
            }
        }

        if (rawInput.isNotBlank()) {
            item("parse_btn") {
                FilledTonalButton(
                    onClick = onParseNow,
                    enabled = parsedPreview != null && !isResolving,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Link, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.dl_parse_now), maxLines = 1)
                }
            }
        }

        errorText?.let { err ->
            item("err") {
                Text(
                    text = err,
                    color = scheme.error,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        if (history.isNotEmpty()) {
            item("hist_hdr") { ListHeader { Text(stringResource(R.string.dl_recent)) } }
            items(history, key = { "h_${it.url}" }) { item ->
                val tag = if (item.provider == ShareProvider.QQ_FLASH) {
                    stringResource(R.string.dl_qq_short)
                } else {
                    stringResource(R.string.dl_lanzou_short)
                }
                WearListButton(
                    icon = Icons.Default.History,
                    label = item.title,
                    secondary = tag,
                    onClick = { onClickHistory(item) }
                )
            }
        }

        item("custom_api") {
            WearListButton(
                icon = Icons.Default.Settings,
                label = stringResource(R.string.dl_custom_api_title),
                secondary = if (customApi.isBlank()) stringResource(R.string.dl_custom_api_unset) else customApi,
                onClick = onClickCustomApi
            )
        }
    }
}

@Composable
private fun DirectLinkResultPage(
    data: DirectLinkResultPageData,
    onBack: () -> Unit,
    onOpenFolder: (DirectLinkResultPageData.ListPage, ResolvedEntry) -> Unit,
    onClickFileEntry: (ResolvedEntry) -> Unit,
    onLoadMore: (DirectLinkResultPageData.ListPage) -> Unit,
    onDownloadDirect: (DirectDownloadInfo) -> Unit,
    onCopyDirect: (DirectDownloadInfo) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val pageTitle = when (data) {
        is DirectLinkResultPageData.ListPage -> data.title.ifBlank { stringResource(R.string.dl_result_header) }
        is DirectLinkResultPageData.SingleFilePage -> stringResource(R.string.dl_single_file_title)
    }
    val qqTag = stringResource(R.string.dl_qq_short)
    val lanzouTag = stringResource(R.string.dl_lanzou_short)

    WearPage(
        title = pageTitle,
        edgeButton = { BackEdgeButton(onBack) }
    ) {
        when (data) {
            is DirectLinkResultPageData.SingleFilePage -> {
                val info = data.info
                val providerTag = if (data.share.provider == ShareProvider.QQ_FLASH) qqTag else lanzouTag
                item("single_card") {
                    Card(onClick = { onDownloadDirect(info) }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.InsertDriveFile,
                                    contentDescription = null,
                                    tint = scheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = info.fileName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = scheme.onSurface,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            val meta = if (info.expectedSize > 0L) {
                                "$providerTag · ${formatFileSize(info.expectedSize)}"
                            } else {
                                providerTag
                            }
                            Text(
                                text = meta,
                                fontSize = 11.sp,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                }
                item("single_download") {
                    Button(
                        onClick = { onDownloadDirect(info) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Download, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.dl_download_to_watch), maxLines = 1)
                    }
                }
                item("single_copy") {
                    WearListButton(
                        icon = Icons.Default.ContentCopy,
                        label = stringResource(R.string.dl_copy_direct_url),
                        onClick = { onCopyDirect(info) }
                    )
                }
            }

            is DirectLinkResultPageData.ListPage -> {
                if (data.folderStack.size > 1) {
                    item("up_dir") {
                        WearListButton(
                            icon = Icons.AutoMirrored.Filled.ArrowBack,
                            label = stringResource(R.string.picker_up_dir),
                            onClick = onBack
                        )
                    }
                }
                if (data.entries.isEmpty()) {
                    item("empty") {
                        Text(
                            text = stringResource(R.string.dl_empty_list),
                            color = scheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp)
                        )
                    }
                } else {
                    item("count_hint") {
                        val providerTag = if (data.share.provider == ShareProvider.QQ_FLASH) {
                            stringResource(R.string.dl_qq_short)
                        } else {
                            stringResource(R.string.dl_lanzou_short)
                        }
                        Text(
                            text = stringResource(R.string.dl_result_count_meta, providerTag, data.entries.size),
                            fontSize = 10.sp,
                            color = scheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    items(data.entries, key = { "${it.provider}_${it.id}_${it.name}" }) { entry ->
                        val sizeDesc = when {
                            entry.isDirectory -> stringResource(R.string.type_folder)
                            !entry.sizeText.isNullOrBlank() -> entry.sizeText
                            entry.size > 0L -> formatFileSize(entry.size)
                            else -> if (entry.provider == ShareProvider.QQ_FLASH) {
                                stringResource(R.string.dl_qq_short)
                            } else {
                                stringResource(R.string.dl_lanzou_short)
                            }
                        }
                        WearListButton(
                            icon = if (entry.isDirectory) Icons.Default.Folder else Icons.Default.InsertDriveFile,
                            label = entry.name,
                            secondary = sizeDesc,
                            onClick = {
                                if (entry.isDirectory) {
                                    onOpenFolder(data, entry)
                                } else {
                                    onClickFileEntry(entry)
                                }
                            }
                        )
                    }
                }
                if (data.canLoadMore) {
                    item("load_more") {
                        FilledTonalButton(
                            onClick = { onLoadMore(data) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.dl_load_more), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectLinkDownloadPage(
    state: DirectDownloadState,
    onRequestCancel: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val isRound = LocalConfiguration.current.isScreenRound
    val scrollState = rememberScrollState()

    DisposableEffect(state.isActive) {
        val window = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>()
            .firstOrNull()?.window
        if (state.isActive) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            if (state.isActive) {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    val isDone = state.phase == DirectDownloadPhase.DONE
    val isError = state.phase == DirectDownloadPhase.FAILED || state.phase == DirectDownloadPhase.CANCELLED
    val accent = if (isError) scheme.error else scheme.primary

    val animatedFraction by animateFloatAsState(
        targetValue = state.fraction,
        animationSpec = tween(140),
        label = "directDownloadFraction"
    )

    val headline = when (state.phase) {
        DirectDownloadPhase.PREPARING -> stringResource(R.string.dl_phase_preparing)
        DirectDownloadPhase.DOWNLOADING -> stringResource(R.string.dl_phase_downloading)
        DirectDownloadPhase.DONE -> stringResource(R.string.dl_phase_done)
        DirectDownloadPhase.CANCELLED -> stringResource(R.string.dl_cancelled)
        DirectDownloadPhase.FAILED -> stringResource(R.string.ssh_download_failed)
    }

    val sizeLine = remember(state.phase, state.downloadedBytes, state.totalBytes) {
        when {
            state.totalBytes > 0L && (state.phase == DirectDownloadPhase.DOWNLOADING || isDone) -> {
                val got = formatFileSize(state.downloadedBytes.coerceAtMost(state.totalBytes))
                val total = formatFileSize(state.totalBytes)
                "$got / $total"
            }
            state.downloadedBytes > 0L -> formatFileSize(state.downloadedBytes)
            state.totalBytes > 0L -> formatFileSize(state.totalBytes)
            else -> ""
        }
    }

    val speedLine = remember(state.phase, state.speedBytesPerSec) {
        if (state.phase == DirectDownloadPhase.DOWNLOADING && state.speedBytesPerSec > 0L) {
            "${formatFileSize(state.speedBytesPerSec)}/s"
        } else {
            ""
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            ),
        contentAlignment = Alignment.Center
    ) {
        when {
            (state.phase == DirectDownloadPhase.DOWNLOADING && state.hasKnownTotal) || isDone -> {
                CircularProgressIndicator(
                    progress = { animatedFraction },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(4.dp),
                    strokeWidth = 4.dp,
                    colors = ProgressIndicatorDefaults.colors(
                        indicatorColor = accent,
                        trackColor = scheme.surfaceContainerHigh
                    )
                )
            }
            state.isActive -> {
                CircularProgressIndicator(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(4.dp),
                    strokeWidth = 3.5.dp,
                    colors = ProgressIndicatorDefaults.colors(
                        indicatorColor = accent,
                        trackColor = scheme.surfaceContainerHigh
                    )
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(
                    horizontal = if (isRound) 24.dp else 16.dp,
                    vertical = if (isRound) 24.dp else 16.dp
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = when {
                    isDone -> Icons.Default.CheckCircle
                    isError -> Icons.Default.ErrorOutline
                    else -> Icons.Default.Download
                },
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(28.dp)
            )

            Spacer(Modifier.height(4.dp))

            Text(
                text = headline,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1
            )

            if (state.phase == DirectDownloadPhase.DOWNLOADING && state.hasKnownTotal) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${(animatedFraction * 100f).toInt()}%",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    textAlign = TextAlign.Center
                )
            } else if (state.phase == DirectDownloadPhase.DOWNLOADING && state.downloadedBytes > 0L) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = formatFileSize(state.downloadedBytes),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = state.savedFileName ?: state.fileName,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            val detailMeta = listOf(sizeLine, speedLine).filter { it.isNotEmpty() }.joinToString(" · ")
            if (detailMeta.isNotEmpty() && !isError) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = detailMeta,
                    fontSize = 11.sp,
                    color = scheme.onSurfaceVariant.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )
            }

            if (isDone) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.dl_saved_to_download),
                    fontSize = 10.sp,
                    color = scheme.primary.copy(alpha = 0.9f),
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )
            }

            if (isError && !state.errorMessage.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = state.errorMessage,
                    fontSize = 11.sp,
                    color = scheme.error,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(12.dp))

            when {
                state.isActive -> {
                    FilledTonalButton(
                        onClick = onRequestCancel,
                        modifier = Modifier
                            .fillMaxWidth(0.76f)
                            .height(38.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = scheme.surfaceContainerHigh,
                            contentColor = scheme.onSurface
                        )
                    ) {
                        Icon(Icons.Default.Close, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.dl_cancel_download), fontSize = 12.sp, maxLines = 1)
                    }
                }
                isDone -> {
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier
                            .fillMaxWidth(0.76f)
                            .height(38.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = scheme.primaryContainer,
                            contentColor = scheme.onPrimaryContainer
                        )
                    ) {
                        Icon(Icons.Default.Check, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.dl_done_btn), fontSize = 12.sp, maxLines = 1)
                    }
                }
                else -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = onRetry,
                            modifier = Modifier
                                .fillMaxWidth(0.76f)
                                .height(36.dp)
                        ) {
                            Icon(Icons.Default.Refresh, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.dl_retry_btn), fontSize = 12.sp, maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .fillMaxWidth(0.76f)
                                .height(36.dp)
                        ) {
                            Icon(Icons.Default.Close, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.common_back), fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
