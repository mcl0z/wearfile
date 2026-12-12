package com.wearfile.mcl.quark

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.wear.compose.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.StorageAccess
import com.wearfile.mcl.ui.wear.BackEdgeButton
import com.wearfile.mcl.ui.wear.WearConfirmDialog
import com.wearfile.mcl.ui.wear.WearListButton
import com.wearfile.mcl.ui.wear.WearPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun QuarkScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val owner = (lifecycle as? ViewModelStoreOwner) ?: (context as ComponentActivity)
    val model = remember(owner) { ViewModelProvider(owner,
        ViewModelProvider.AndroidViewModelFactory.getInstance(context.applicationContext as Application)).get(QuarkViewModel::class.java) }
    val state by model.state.collectAsState()
    val download by QuarkDownloadService.status.collectAsState()
    var selected by remember { mutableStateOf<QuarkFile?>(null) }
    var loggingOut by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<QuarkFile?>(null) }
    fun downloadFile(file: QuarkFile) {
        try { QuarkDownloadService.enqueue(context, file) }
        catch (_: Exception) { Toast.makeText(context, R.string.quark_download_failed, Toast.LENGTH_LONG).show() }
    }
    fun storageReady(): Boolean = if (Build.VERSION.SDK_INT < 30) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    } else StorageAccess.hasAccess(context) || StorageAccess.hasAllFiles(context)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        val file = pending; pending = null
        if (storageReady() && file != null) downloadFile(file)
        else Toast.makeText(context, R.string.baidu_permission, Toast.LENGTH_LONG).show()
    }
    DisposableEffect(model, lifecycle) {
        val observer = LifecycleEventObserver { _, _ -> model.setActive(lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
        lifecycle.lifecycle.addObserver(observer)
        model.setActive(lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        onDispose { lifecycle.lifecycle.removeObserver(observer); model.setActive(false) }
    }
    BackHandler(state.signedIn && state.folders.size > 1) { model.up() }
    val lastResult = download?.result
    LaunchedEffect(lastResult) {
        if (lastResult != null) Toast.makeText(context, when (lastResult) {
            "done" -> R.string.quark_download_done
            "cancelled" -> R.string.quark_download_cancelled
            else -> R.string.quark_download_failed
        }, Toast.LENGTH_LONG).show()
    }
    WearPage(stringResource(R.string.quark_title), edgeButton = { BackEdgeButton {
        if (state.signedIn && state.folders.size > 1) model.up() else onBack()
    } }) {
        if (!state.signedIn) {
            if (state.login == null) item("privacy") { QuarkNote(stringResource(R.string.quark_privacy)) }
            if (state.busy) item("loading") { QuarkNote(stringResource(R.string.baidu_loading)) }
            state.login?.takeIf { state.loginStatus == "pending" }?.let { login ->
                item("qr") { QuarkQr(login.qrContent) }
                item("scan") { QuarkNote(stringResource(R.string.quark_scan)) }
            }
            if (state.loginStatus in listOf("expired", "denied", "error")) item("expired") {
                QuarkNote(stringResource(R.string.baidu_login_expired))
            }
            if (state.failed) item("error") { QuarkNote(stringResource(R.string.quark_error)) }
            if (!state.busy) item("login") {
                WearListButton(Icons.Default.Cloud, stringResource(if (state.login == null) R.string.baidu_login else R.string.baidu_new_qr),
                    { model.startLogin() }, filled = true)
            }
        } else {
            item("path") { QuarkNote(state.folders.joinToString("/") { it.name }.replace("//", "/")) }
            if (state.folders.size > 1) item("up") { WearListButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.baidu_up), { model.up() }) }
            if (!state.busy) item("refresh") { WearListButton(Icons.Default.Refresh, stringResource(R.string.baidu_refresh), { model.refresh() }) }
            if (state.busy) item("loading") { QuarkNote(stringResource(R.string.baidu_loading)) }
            if (state.failed) item("error") { QuarkNote(stringResource(R.string.quark_error)) }
            if (!state.busy && !state.failed && state.files.isEmpty()) item("empty") { QuarkNote(stringResource(R.string.baidu_empty)) }
            state.files.forEach { file ->
                item("file_${file.id}") {
                    WearListButton(if (file.directory) Icons.Default.Folder else Icons.AutoMirrored.Filled.InsertDriveFile, file.name,
                        onClick = { if (file.directory) model.open(file) else selected = file },
                        secondary = if (file.directory) null else Formatter.formatFileSize(context, file.size))
                }
            }
            if (state.more && !state.busy) item("more") { WearListButton(Icons.Default.Refresh, stringResource(R.string.baidu_more), { model.more() }) }
            download?.let { transfer ->
                item("transfer") {
                    val text = transfer.name + if (transfer.result == null) " · " +
                        (if (transfer.progress < 0) "…" else "${(transfer.progress * 100).toInt()}%") + " · +${transfer.queued}" else ""
                    QuarkNote(text)
                }
                if (transfer.result == null) item("cancel") {
                    WearListButton(Icons.Default.Close, stringResource(R.string.quark_cancel_download), { QuarkDownloadService.stop(context) })
                }
            }
            item("logout") { WearListButton(Icons.AutoMirrored.Filled.Logout, stringResource(R.string.baidu_logout), { loggingOut = true }) }
        }
    }
    selected?.let { file ->
        WearConfirmDialog(title = file.name, message = stringResource(R.string.quark_download_confirm),
            confirmText = stringResource(R.string.baidu_download), onDismiss = { selected = null }, onConfirm = {
                if (!storageReady()) {
                    pending = file; permission.launch(StorageAccess.runtimePermissions)
                } else downloadFile(file)
            })
    }
    if (loggingOut) WearConfirmDialog(title = stringResource(R.string.baidu_logout), message = stringResource(R.string.quark_logout_confirm),
        confirmText = stringResource(R.string.baidu_logout), onDismiss = { loggingOut = false }, onConfirm = { model.logout() })
}

@Composable
private fun QuarkQr(content: String) {
    val bitmap by produceState<Bitmap?>(null, content) {
        value = withContext(Dispatchers.Default) {
            val matrix = MultiFormatWriter().encode(content, BarcodeFormat.QR_CODE, 512, 512,
                mapOf(EncodeHintType.MARGIN to 3))
            val pixels = IntArray(512 * 512) { if (matrix[it % 512, it / 512]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
            Bitmap.createBitmap(pixels, 512, 512, Bitmap.Config.ARGB_8888)
        }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        bitmap?.let { Image(it.asImageBitmap(), stringResource(R.string.quark_scan), Modifier.size(148.dp).background(Color.White)) }
    }
}

@Composable
private fun QuarkNote(text: String) {
    Text(text, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp))
}
