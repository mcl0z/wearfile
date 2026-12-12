package com.wearfile.mcl.baidu

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.wearfile.mcl.R
import com.wearfile.mcl.ui.wear.BackEdgeButton
import com.wearfile.mcl.ui.wear.WearConfirmDialog
import com.wearfile.mcl.ui.wear.WearListButton
import com.wearfile.mcl.ui.wear.WearPage

@Composable
fun BaiduScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val owner = (lifecycle as? ViewModelStoreOwner) ?: (context as ComponentActivity)
    val model = remember(owner) {
        ViewModelProvider(owner, ViewModelProvider.AndroidViewModelFactory.getInstance(context.applicationContext as Application))
            .get(BaiduViewModel::class.java)
    }
    val state by model.state.collectAsState()
    var selected by remember { mutableStateOf<BaiduFile?>(null) }
    var loggingOut by remember { mutableStateOf(false) }
    var qrFailed by remember(state.session) { mutableStateOf(false) }
    var pendingDownload by remember { mutableStateOf<BaiduFile?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val file = pendingDownload
        pendingDownload = null
        if (granted && file != null) model.download(file)
        else Toast.makeText(context, R.string.baidu_permission, Toast.LENGTH_LONG).show()
    }
    DisposableEffect(model, lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            model.setActive(lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        }
        lifecycle.lifecycle.addObserver(observer)
        model.setActive(lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        onDispose { lifecycle.lifecycle.removeObserver(observer); model.setActive(false) }
    }
    BackHandler(state.signedIn && state.path != "/") { model.up() }
    LaunchedEffect(state.downloadResult) {
        state.downloadResult?.let {
            Toast.makeText(context, if (it) R.string.baidu_download_started else R.string.baidu_download_failed, Toast.LENGTH_LONG).show()
            model.clearDownloadResult()
        }
    }
    WearPage(stringResource(R.string.baidu_title), edgeButton = { BackEdgeButton {
        if (state.signedIn && state.path != "/") model.up() else onBack()
    } }) {
        if (!state.signedIn) {
            if (state.session == null) item("privacy") { BaiduNote(stringResource(R.string.baidu_privacy)) }
            if (state.busy) item("loading") { BaiduNote(stringResource(R.string.baidu_loading)) }
            state.session?.takeIf { state.loginStatus == "pending" }?.let { session ->
                item("qr") {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (!session.qrImageUrl.isNullOrEmpty() && !qrFailed) {
                            AsyncImage(model = ImageRequest.Builder(context).data(session.qrImageUrl)
                                .diskCachePolicy(CachePolicy.DISABLED).memoryCachePolicy(CachePolicy.DISABLED).build(),
                                contentDescription = stringResource(R.string.baidu_scan),
                                modifier = Modifier.size(136.dp).background(Color.White).padding(4.dp),
                                onError = { qrFailed = true })
                        } else BaiduNote(stringResource(R.string.baidu_qr_failed))
                        session.userCode?.let { Text(it) }
                        BaiduNote(stringResource(R.string.baidu_scan))
                    }
                }
            }
            if (state.loginStatus in listOf("expired", "denied", "error")) {
                item("login_error") { BaiduNote(stringResource(R.string.baidu_login_expired)) }
            }
            if (state.failed) item("error") { BaiduNote(stringResource(R.string.baidu_error)) }
            if (!state.busy) item("login") {
                WearListButton(Icons.Default.Cloud,
                    stringResource(if (state.session == null) R.string.baidu_login else R.string.baidu_new_qr),
                    onClick = { model.startLogin() }, filled = true)
            }
        } else {
            item("path") { BaiduNote(state.path) }
            if (state.path != "/") item("up") {
                WearListButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.baidu_up), { model.up() })
            }
            if (!state.busy) item("refresh") {
                WearListButton(Icons.Default.Refresh, stringResource(R.string.baidu_refresh), { model.load() })
            }
            if (state.busy) item("loading") { BaiduNote(stringResource(R.string.baidu_loading)) }
            if (state.failed) item("error") { BaiduNote(stringResource(R.string.baidu_error)) }
            if (!state.busy && !state.failed && state.files.isEmpty()) item("empty") {
                BaiduNote(stringResource(R.string.baidu_empty))
            }
            state.files.forEach { file ->
                item("file_${file.id}") {
                    WearListButton(if (file.isDirectory) Icons.Default.Folder else Icons.Default.InsertDriveFile,
                        file.name, onClick = { if (file.isDirectory) model.load(file.path) else if (!state.downloading) selected = file },
                        secondary = if (file.isDirectory) null else Formatter.formatFileSize(context, file.size))
                }
            }
            if (state.hasMore && !state.busy) item("more") {
                WearListButton(Icons.Default.Refresh, stringResource(R.string.baidu_more), { model.load(more = true) })
            }
            if (state.downloading) item("enqueuing") { BaiduNote(stringResource(R.string.baidu_loading)) }
            item("downloads") {
                WearListButton(Icons.Default.Download, stringResource(R.string.baidu_downloads), {
                    try { BaiduDownloads.openDownloads(context) }
                    catch (_: Exception) { Toast.makeText(context, R.string.baidu_downloads_unavailable, Toast.LENGTH_LONG).show() }
                })
            }
            item("logout") {
                WearListButton(Icons.Default.Logout, stringResource(R.string.baidu_logout), { loggingOut = true })
            }
        }
    }
    selected?.let { file ->
        WearConfirmDialog(title = file.name, message = stringResource(R.string.baidu_download_confirm),
            confirmText = stringResource(R.string.baidu_download),
            onDismiss = { selected = null }, onConfirm = {
                if (Build.VERSION.SDK_INT < 29 && ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                    pendingDownload = file; permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } else model.download(file)
            })
    }
    if (loggingOut) WearConfirmDialog(title = stringResource(R.string.baidu_logout),
        message = stringResource(R.string.baidu_logout_confirm), confirmText = stringResource(R.string.baidu_logout),
        onDismiss = { loggingOut = false }, onConfirm = { model.logout() })
}

@Composable
private fun BaiduNote(text: String) {
    Text(text, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp))
}
