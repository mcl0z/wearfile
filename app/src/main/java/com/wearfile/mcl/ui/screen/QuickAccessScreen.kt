package com.wearfile.mcl.ui.screen

import android.content.Context
import android.os.Environment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Description
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.StorageAccess
import com.wearfile.mcl.ui.motion.appear
import com.wearfile.mcl.ui.wear.BackEdgeButton
import com.wearfile.mcl.ui.wear.WearListButton
import com.wearfile.mcl.ui.wear.WearPage
import java.io.File

private data class QuickEntry(val icon: ImageVector, val label: String, val path: String, val secondary: String? = null)

private fun quickEntries(context: Context): List<QuickEntry> {
    val root = StorageAccess.root(context)
    val out = ArrayList<QuickEntry>()

    val last = context.getSharedPreferences("wearfile_prefs", Context.MODE_PRIVATE)
        .getString("last_path", null)?.takeIf { it.isNotBlank() }
    if (last != null && File(last).isDirectory && File(last).absolutePath != root.absolutePath) {
        out += QuickEntry(
            Icons.Default.History, context.getString(R.string.quick_last), last,
            File(last).name
        )
    }
    fun add(icon: ImageVector, dir: String, label: Int) {
        val f = File(root, dir)
        if (f.isDirectory) out += QuickEntry(icon, context.getString(label), f.absolutePath)
    }
    add(Icons.Default.Download, Environment.DIRECTORY_DOWNLOADS, R.string.folder_download)
    add(Icons.Default.Description, Environment.DIRECTORY_DOCUMENTS, R.string.folder_documents)
    add(Icons.Default.PhotoCamera, Environment.DIRECTORY_DCIM, R.string.folder_dcim)
    add(Icons.Default.Image, Environment.DIRECTORY_PICTURES, R.string.folder_pictures)
    add(Icons.Default.Movie, Environment.DIRECTORY_MOVIES, R.string.folder_movies)
    add(Icons.Default.MusicNote, Environment.DIRECTORY_MUSIC, R.string.folder_music)
    add(Icons.Default.Mic, "Recordings", R.string.folder_recordings)
    return out
}

@Composable
fun QuickAccessScreen(onOpenPath: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val entries = remember { quickEntries(context) }

    WearPage(
        title = stringResource(R.string.home_quick),
        edgeButton = { BackEdgeButton(onBack) }
    ) {
        if (entries.isEmpty()) {
            item(key = "empty") {
                Text(
                    stringResource(R.string.quick_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(16.dp)
                )
            }
        }
        entries.forEachIndexed { i, e ->
            item(key = e.path) {
                WearListButton(
                    e.icon, e.label, { onOpenPath(e.path) }, Modifier.appear(i),
                    secondary = e.secondary,
                    filled = i == 0 && e.secondary != null
                )
            }
        }
    }
}
