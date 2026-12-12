package com.wearfile.mcl.filemgr.ui

import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.ArchiveApi.isArchive
import com.wearfile.mcl.filemgr.FileEntry
import com.wearfile.mcl.filemgr.isAudioFile
import com.wearfile.mcl.filemgr.isImageFile
import com.wearfile.mcl.filemgr.isVideoFile
import com.wearfile.mcl.filemgr.isTextFile
import com.wearfile.mcl.reader.BookFileFormats
import com.wearfile.mcl.reader.BookReaderActivity
import java.io.File

@Composable
fun rememberEntryOpener(
    onOpenFolder: (String) -> Unit,
    onOpenText: (path: String, name: String) -> Unit,
    onOpenImage: (path: String, name: String) -> Unit,
    onOpenMedia: (path: String, name: String, audioOnly: Boolean) -> Unit,
    onOpenArchive: (FileEntry) -> Unit
): (FileEntry) -> Unit {
    val context = LocalContext.current
    val installApk = rememberApkInstaller()
    var choice by remember { mutableStateOf<FileEntry?>(null) }
    choice?.let { entry ->
        AlertDialog(visible = true, onDismissRequest = { choice = null },
            title = { Text(entry.name, maxLines = 2) }, content = {
                item { MenuButton(stringResource(R.string.reader_read), Icons.Default.Description) {
                    choice = null
                    BookReaderActivity.open(context, entry)
                } }
                item { MenuButton(stringResource(R.string.reader_editor), Icons.Default.Description) {
                    choice = null
                    onOpenText(entry.path, entry.name)
                } }
                item { MenuButton(stringResource(R.string.reader_system), Icons.AutoMirrored.Filled.OpenInNew) {
                    choice = null
                    openWithSystem(context, entry)
                } }
            })
    }
    return { entry ->
        try {
            when {
                entry.isDirectory -> onOpenFolder(entry.path)
                entry.contentUri != null && !File(entry.path).isFile -> openWithSystem(context, entry)
                entry.isApk() -> installApk(entry)
                BookFileFormats.extension(entry.name) == "epub" -> BookReaderActivity.open(context, entry)
                BookFileFormats.extension(entry.name) in setOf("cbz", "cbr") -> BookReaderActivity.open(context, entry, comic = true)
                entry.isArchive() -> onOpenArchive(entry)
                entry.isImageFile() -> onOpenImage(entry.path, entry.name)
                entry.isVideoFile() -> onOpenMedia(entry.path, entry.name, false)
                entry.isAudioFile() -> onOpenMedia(entry.path, entry.name, true)
                entry.isTextFile() -> choice = entry
                else -> choice = entry
            }
        } catch (e: Exception) {
            Toast.makeText(context, e.message ?: context.getString(R.string.common_error), Toast.LENGTH_SHORT).show()
        }
    }
}
