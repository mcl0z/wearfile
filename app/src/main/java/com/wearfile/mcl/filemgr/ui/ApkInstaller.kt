package com.wearfile.mcl.filemgr.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.FileEntry

private const val APK_MIME = "application/vnd.android.package-archive"

fun FileEntry.isApk(): Boolean = !isDirectory && name.substringAfterLast('.', "").equals("apk", ignoreCase = true)

private fun canInstall(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

@Composable
fun rememberApkInstaller(): (FileEntry) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<FileEntry?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val entry = pending
        pending = null
        if (entry != null) {
            if (canInstall(context)) startInstall(context, entry)
            else Toast.makeText(context, context.getString(R.string.apk_install_not_allowed), Toast.LENGTH_LONG).show()
        }
    }

    return { entry ->
        if (canInstall(context)) {
            startInstall(context, entry)
        } else {
            pending = entry
            try {
                launcher.launch(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                )
            } catch (_: ActivityNotFoundException) {
                pending = null
                Toast.makeText(context, context.getString(R.string.apk_install_adb_hint, context.packageName), Toast.LENGTH_LONG).show()
            }
        }
    }
}

private fun startInstall(context: Context, entry: FileEntry) {
    try {
        val uri = entry.contentUri?.let { Uri.parse(it) } ?: FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", java.io.File(entry.path)
        )
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension("apk") ?: APK_MIME
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, context.getString(R.string.apk_install_unavailable), Toast.LENGTH_LONG).show()
    }
}
