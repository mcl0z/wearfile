package com.wearfile.mcl.ui.screen

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListSubHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.BookmarkStore
import com.wearfile.mcl.filemgr.StorageAccess
import com.wearfile.mcl.ui.motion.appear
import com.wearfile.mcl.ui.wear.BackEdgeButton
import com.wearfile.mcl.ui.wear.WearConfirmDialog
import com.wearfile.mcl.ui.wear.WearListButton
import com.wearfile.mcl.ui.wear.WearPage
import java.io.File

@Composable
fun SearchHubScreen(
    onSearch: (rootPath: String) -> Unit,
    onOpenFolder: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val root = remember { StorageAccess.root(context).absolutePath }
    var bookmarks by remember { mutableStateOf(BookmarkStore.load(context)) }
    var removing by remember { mutableStateOf<String?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { bookmarks = BookmarkStore.load(context) }

    WearPage(
        title = stringResource(R.string.hub_title),
        edgeButton = { BackEdgeButton(onBack) }
    ) {
        item(key = "search") {
            WearListButton(
                Icons.Default.Search, stringResource(R.string.hub_search), { onSearch(root) },
                Modifier.appear(0), secondary = stringResource(R.string.hub_search_sub), filled = true
            )
        }
        item(key = "bm_header") {
            ListSubHeader(icon = { Icon(Icons.Default.Star, null, Modifier.size(14.dp)) }) {
                Text(stringResource(R.string.bookmarks) + " · " + bookmarks.size, maxLines = 1)
            }
        }
        if (bookmarks.isEmpty()) {
            item(key = "bm_empty") {
                Text(
                    stringResource(R.string.hub_bookmarks_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
        bookmarks.forEachIndexed { i, path ->
            item(key = path) {
                val missing = !File(path).isDirectory
                WearListButton(
                    Icons.Default.Folder,
                    path.substringAfterLast('/').ifBlank { path },
                    onClick = { if (!missing) onOpenFolder(path) else removing = path },
                    modifier = Modifier.appear(i + 1),
                    secondary = path.removePrefix(root).ifBlank { "/" },
                    onLongClick = { removing = path }
                )
            }
        }
    }

    removing?.let { path ->
        WearConfirmDialog(
            title = stringResource(R.string.hub_remove_confirm, path.substringAfterLast('/').ifBlank { path }),
            confirmText = stringResource(R.string.bookmark_remove),
            onConfirm = {
                val next = bookmarks - path
                BookmarkStore.save(context, next)
                bookmarks = next
            },
            onDismiss = { removing = null }
        )
    }
}
