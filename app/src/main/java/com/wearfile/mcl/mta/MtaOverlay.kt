package com.wearfile.mcl.mta

import android.app.Activity
import android.content.ContextWrapper
import android.text.format.Formatter
import android.view.WindowManager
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ProgressIndicatorDefaults
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.ui.wear.WearConfirmDialog

@Composable
fun MtaOverlay() {
    val context = LocalContext.current
    val progress by MtaManager.progress.collectAsState()
    val prompt by MtaManager.pendingPrompt.collectAsState()
    val lastText by MtaManager.lastText.collectAsState()
    var confirmCancel by remember { mutableStateOf(false) }

    val shown = remember { mutableStateOf<MtaProgress?>(null) }
    if (progress != null) shown.value = progress

    AnimatedVisibility(
        visible = progress != null,
        enter = fadeIn(tween(200)) + scaleIn(tween(220), initialScale = 0.94f),
        exit = fadeOut(tween(180)) + scaleOut(tween(180), targetScale = 0.96f),
        modifier = Modifier.fillMaxSize()
    ) {
        shown.value?.let { p ->
            val isActive = p.state in setOf(
                MtaTransferState.CONNECTING,
                MtaTransferState.WAITING_ACCEPT,
                MtaTransferState.RUNNING
            )
            BackHandler {
                if (isActive) confirmCancel = true else MtaManager.dismissProgress()
            }
            MtaTransferScreen(
                progress = p,
                isActive = isActive,
                onRequestCancel = { confirmCancel = true },
                onDismiss = { MtaManager.dismissProgress() }
            )
        }
    }

    prompt?.let { req ->
        val desc = if (req.textPreview != null) {
            stringResource(R.string.ls_incoming_text_desc, req.textPreview.take(160))
        } else {
            stringResource(
                R.string.ls_incoming_desc,
                req.fileCount,
                Formatter.formatFileSize(context, req.totalBytes),
                req.fileName
            )
        }
        AlertDialog(
            visible = true,
            onDismissRequest = { MtaManager.respondPrompt(false) },
            title = { Text(stringResource(R.string.ls_incoming_title, req.senderName), maxLines = 2) },
            text = { Text(desc, maxLines = 5, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                AlertDialogDefaults.ConfirmButton(onClick = { MtaManager.respondPrompt(true) })
            },
            dismissButton = {
                AlertDialogDefaults.DismissButton(onClick = { MtaManager.respondPrompt(false) })
            }
        )
    }

    lastText?.let { (sender, content) ->
        AlertDialog(
            visible = true,
            onDismissRequest = { MtaManager.dismissLastText() },
            title = { Text(stringResource(R.string.ls_text_received_title, sender), maxLines = 2) },
            text = {
                Text(
                    "$content\n\n(${stringResource(R.string.ls_text_copied)})",
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis
                )
            },
            confirmButton = {
                AlertDialogDefaults.ConfirmButton(onClick = { MtaManager.dismissLastText() })
            }
        )
    }

    if (confirmCancel) {
        WearConfirmDialog(
            title = stringResource(R.string.ls_cancel_title),
            confirmText = stringResource(R.string.ls_cancel_confirm),
            onConfirm = { MtaManager.cancelTransfer(); confirmCancel = false },
            onDismiss = { confirmCancel = false }
        )
    }
}

@Composable
private fun MtaTransferScreen(
    progress: MtaProgress,
    isActive: Boolean,
    onRequestCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val isRound = LocalConfiguration.current.isScreenRound
    val scrollState = rememberScrollState()

    DisposableEffect(isActive) {
        val window = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>()
            .firstOrNull()?.window
        if (isActive) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            if (isActive) {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    val isError = progress.state == MtaTransferState.FAILED || progress.state == MtaTransferState.CANCELLED
    val isDone = progress.state == MtaTransferState.DONE
    val accent = when {
        isError -> scheme.error
        else -> scheme.primary
    }

    val animatedFraction by animateFloatAsState(
        targetValue = when {
            isDone -> 1f
            progress.state == MtaTransferState.RUNNING -> progress.fraction
            else -> 0f
        },
        animationSpec = tween(180),
        label = "mtaFraction"
    )

    val headline = when (progress.state) {
        MtaTransferState.CONNECTING -> if (progress.sending) "正在建立连接" else "正在连接手机"
        MtaTransferState.WAITING_ACCEPT -> "等待对方确认"
        MtaTransferState.RUNNING -> if (progress.sending) "正在发送" else "正在接收"
        MtaTransferState.DONE -> if (progress.sending) "发送完成" else "接收完成"
        MtaTransferState.CANCELLED -> "已取消传输"
        MtaTransferState.FAILED -> if (progress.sending) "发送失败" else "接收失败"
    }

    val rawDetail = progress.detail.trim()
    val (mainDetail, diagCode) = remember(rawDetail) {
        val idx = rawDetail.lastIndexOf(" [")
        if (idx > 0 && rawDetail.endsWith("]")) {
            rawDetail.substring(0, idx) to rawDetail.substring(idx + 1)
        } else {
            rawDetail to null
        }
    }

    val sizeLine = remember(progress.state, progress.transferredBytes, progress.totalBytes) {
        if (progress.totalBytes > 0L && (progress.state == MtaTransferState.RUNNING || isDone)) {
            val got = Formatter.formatShortFileSize(context, progress.transferredBytes.coerceAtMost(progress.totalBytes))
            val total = Formatter.formatShortFileSize(context, progress.totalBytes)
            "$got / $total"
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
        if (progress.state == MtaTransferState.RUNNING && progress.totalBytes > 0L) {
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
        } else if (progress.state == MtaTransferState.CONNECTING || progress.state == MtaTransferState.WAITING_ACCEPT) {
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
                    progress.sending -> Icons.Default.Upload
                    else -> Icons.Default.Download
                },
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(30.dp)
            )

            Spacer(Modifier.height(6.dp))

            Text(
                text = headline,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1
            )

            if (progress.state == MtaTransferState.RUNNING && progress.totalBytes > 0L) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${(animatedFraction * 100).toInt()}%",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    textAlign = TextAlign.Center
                )
            }

            if (mainDetail.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = mainDetail,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isError) scheme.error else scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = if (isError) 4 else 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (sizeLine.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = sizeLine,
                    fontSize = 11.sp,
                    color = scheme.onSurfaceVariant.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )
            }

            if (isDone && !progress.sending) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "已存入 Download/MutualTransfer",
                    fontSize = 10.sp,
                    color = scheme.primary.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (diagCode != null) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = diagCode,
                    fontSize = 9.sp,
                    color = scheme.onSurfaceVariant.copy(alpha = 0.5f),
                    textAlign = TextAlign.Center,
                    maxLines = 2
                )
            }

            Spacer(Modifier.height(12.dp))

            if (isActive) {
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
                    Text("取消传输", fontSize = 12.sp, maxLines = 1)
                }
            } else {
                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth(0.76f)
                        .height(38.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isError) scheme.errorContainer else scheme.primaryContainer,
                        contentColor = if (isError) scheme.onErrorContainer else scheme.onPrimaryContainer
                    )
                ) {
                    Icon(
                        if (isDone) Icons.Default.Check else Icons.Default.Close,
                        null,
                        Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (isDone) "完成" else "关闭", fontSize = 12.sp, maxLines = 1)
                }
            }
        }
    }
}
