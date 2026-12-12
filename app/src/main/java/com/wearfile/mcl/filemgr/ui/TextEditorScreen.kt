package com.wearfile.mcl.filemgr.ui

import android.widget.Toast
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.EditorDrafts
import com.wearfile.mcl.filemgr.FileApi
import com.wearfile.mcl.ui.motion.DelayedFade
import com.wearfile.mcl.ui.wear.WearConfirmDialog
import com.wearfile.mcl.ui.theme.LocalAppColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun TextEditorScreen(
    path: String,
    name: String,
    editable: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appColors = LocalAppColors.current

    var text by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var readOnly by remember { mutableStateOf(!editable) }
    var dirty by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var encodingMeta by remember { mutableStateOf<Triple<java.nio.charset.Charset, Boolean, String?>?>(null) }
    val discarded = remember { BooleanArray(1) }
    LaunchedEffect(path) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val file = java.io.File(path)
                Pair(FileApi.readTextAuto(file), file.length() > 1024 * 1024)
            }
        }
        result.onSuccess { (loaded, big) ->
            val content = loaded.text
            encodingMeta = Triple(loaded.charset, loaded.bom, loaded.label)
            val draft = if (editable && !big) EditorDrafts.take(path) else null
            text = draft ?: content
            if (draft != null && draft != content) {
                dirty = true
                Toast.makeText(context, context.getString(R.string.editor_draft_restored), Toast.LENGTH_SHORT).show()
            }
            readOnly = readOnly || big
            loading = false
        }.onFailure {
            failed = true
            loading = false
            Toast.makeText(
                context,
                when {
                    it is FileApi.BinaryFileException -> context.getString(R.string.editor_binary)
                    it.message?.startsWith("File too large") == true -> context.getString(R.string.editor_too_large)
                    else -> context.getString(R.string.editor_read_failed)
                },
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    val save: () -> Unit = {
        if (!saving) {
            saving = true
            scope.launch {
                val snapshotText = text
                val enc = encodingMeta
                val (ok, pushed) = withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                    val saved = runCatching {
                        val file = java.io.File(path)
                        if (enc != null) FileApi.writeTextAuto(file, snapshotText, enc.first, enc.second)
                        else FileApi.writeText(file, snapshotText)
                        com.wearfile.mcl.filemgr.DirectoryCache.invalidate(file.parent)
                        EditorDrafts.clear(path)
                    }.isSuccess
                    val remoteOk = if (saved && com.wearfile.mcl.remote.RemoteEdits.isRemote(path)) {
                        com.wearfile.mcl.remote.RemoteEdits.push(context, path)
                    } else true
                    Pair(saved, remoteOk)
                }
                saving = false
                if (ok && pushed) dirty = false
                Toast.makeText(
                    context,
                    context.getString(
                        when {
                            !ok -> R.string.editor_save_failed
                            !pushed -> R.string.ssh_save_failed
                            else -> R.string.editor_save_success
                        }
                    ),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    var confirmDiscard by remember { mutableStateOf(false) }
    val requestBack: () -> Unit = { if (dirty) confirmDiscard = true else onBack() }
    BackHandler(enabled = dirty) { confirmDiscard = true }
    if (confirmDiscard) {
        WearConfirmDialog(
            title = stringResource(R.string.editor_discard_title),
            confirmText = stringResource(R.string.editor_discard),
            onConfirm = { discarded[0] = true; EditorDrafts.clear(path); dirty = false; onBack() },
            onDismiss = { confirmDiscard = false }
        )
    }

    val latestText by androidx.compose.runtime.rememberUpdatedState(text)
    val latestDirty by androidx.compose.runtime.rememberUpdatedState(dirty)
    androidx.compose.runtime.DisposableEffect(path) {
        onDispose { if (latestDirty && !discarded[0]) EditorDrafts.put(path, latestText) }
    }

    val listState = rememberLazyListState()
    ScreenScaffold(
        scrollState = listState,
        edgeButton = {
            EdgeButton(onClick = requestBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    stringResource(R.string.common_back),
                    Modifier.size(20.dp)
                )
            }
        }
    ) { padding ->
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                DelayedFade(visible = true) { CircularProgressIndicator() }
            }
            failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.editor_read_failed), color = appColors.errorRed)
            }
            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 14.dp, end = 14.dp,
                    top = padding.calculateTopPadding(),
                    bottom = padding.calculateBottomPadding()
                )
            ) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        FilledTonalIconButton(
                            onClick = requestBack,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                stringResource(R.string.common_back),
                                Modifier.size(18.dp)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            name,
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.labelMedium,
                            color = appColors.darkText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        encodingMeta?.third?.let { label ->
                            Spacer(Modifier.width(6.dp))
                            Text(label, style = MaterialTheme.typography.labelSmall, color = appColors.subText, maxLines = 1)
                        }
                        if (readOnly) {
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                Icons.Default.Lock, stringResource(R.string.editor_readonly),
                                Modifier.size(12.dp), tint = appColors.subText
                            )
                        }
                    }
                }
                item {
                    BasicTextField(
                        value = text,
                        onValueChange = { text = it; dirty = true },
                        readOnly = readOnly,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = TextStyle(
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontFamily = FontFamily.Monospace,
                            color = appColors.darkText
                        ),
                        cursorBrush = SolidColor(appColors.brandBlue)
                    )
                }
                if (!readOnly) {
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Button(
                                onClick = save,
                                enabled = dirty && !saving,
                                modifier = Modifier.fillMaxWidth(0.7f)
                            ) {
                                Text(
                                    if (saving) stringResource(R.string.common_loading)
                                    else stringResource(R.string.common_save),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
