package com.wearfile.mcl.localsend

import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.ui.wear.WearConfirmDialog

@Composable
fun LocalSendOverlay() {
    val context = LocalContext.current
    val progress by LocalSendManager.progress.collectAsState()
    val prompt by LocalSendManager.pendingPrompt.collectAsState()
    val lastText by LocalSendManager.lastText.collectAsState()
    var confirmCancel by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = progress != null,
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it },
            exit = fadeOut(tween(200)) + slideOutVertically(tween(220)) { it },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            val shown = remember { mutableStateOf<TransferProgress?>(null) }
            if (progress != null) shown.value = progress
            shown.value?.let { p ->
                val active = p.state == TransferState.RUNNING || p.state == TransferState.WAITING_ACCEPT
                TransferPill(p) { if (active) confirmCancel = true }
            }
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
                req.firstFileName
            )
        }
        AlertDialog(
            visible = true,
            onDismissRequest = { LocalSendManager.respondPrompt(false) },
            title = { Text(stringResource(R.string.ls_incoming_title, req.senderAlias), maxLines = 2) },
            text = { Text(desc, maxLines = 5, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                AlertDialogDefaults.ConfirmButton(onClick = { LocalSendManager.respondPrompt(true) })
            },
            dismissButton = {
                AlertDialogDefaults.DismissButton(onClick = { LocalSendManager.respondPrompt(false) })
            }
        )
    }

    lastText?.let { (sender, content) ->
        AlertDialog(
            visible = true,
            onDismissRequest = { LocalSendManager.dismissLastText() },
            title = { Text(stringResource(R.string.ls_text_received_title, sender), maxLines = 2) },
            text = {
                Text(
                    "$content\n\n(${stringResource(R.string.ls_text_copied)})",
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis
                )
            },
            confirmButton = {
                AlertDialogDefaults.ConfirmButton(onClick = { LocalSendManager.dismissLastText() })
            }
        )
    }

    if (confirmCancel) {
        WearConfirmDialog(
            title = stringResource(R.string.ls_cancel_title),
            confirmText = stringResource(R.string.ls_cancel_confirm),
            onConfirm = { LocalSendManager.cancelTransfer(); confirmCancel = false },
            onDismiss = { confirmCancel = false }
        )
    }
}

@Composable
private fun TransferPill(p: TransferProgress, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val round = LocalConfiguration.current.isScreenRound
    val tint = when (p.state) {
        TransferState.FAILED, TransferState.CANCELLED -> scheme.error
        else -> scheme.primary
    }
    val label = p.currentFileName.ifBlank { p.peerName }
    val statusText = when (p.state) {
        TransferState.WAITING_ACCEPT -> stringResource(R.string.ls_waiting_accept)
        TransferState.DONE -> stringResource(R.string.ls_done_short)
        TransferState.FAILED -> stringResource(R.string.ls_failed_short)
        TransferState.CANCELLED -> stringResource(R.string.ls_cancelled_short)
        TransferState.RUNNING -> "${(p.fraction * 100).toInt()}%"
    }
    Row(
        Modifier
            .padding(bottom = if (round) 16.dp else 8.dp)
            .fillMaxWidth(if (round) 0.66f else 0.82f)
            .background(scheme.surfaceContainer.copy(alpha = 0.96f), RoundedCornerShape(50))
            .border(1.dp, tint.copy(alpha = 0.55f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            when (p.state) {
                TransferState.DONE -> Icons.Default.CheckCircle
                TransferState.FAILED, TransferState.CANCELLED -> Icons.Default.ErrorOutline
                else -> if (p.direction == TransferDirection.SEND) Icons.Default.Upload else Icons.Default.Download
            },
            null, tint = tint, modifier = Modifier.width(14.dp)
        )
        Spacer(Modifier.width(5.dp))
        Text(
            label,
            color = scheme.onSurface, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(5.dp))
        Text(statusText, color = tint, fontSize = 10.sp, maxLines = 1)
    }
}
