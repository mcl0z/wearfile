package com.wearfile.mcl.ui.screen

import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Close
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
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.ui.MenuButton
import com.wearfile.mcl.remote.HostStore
import com.wearfile.mcl.remote.RemoteEdits
import com.wearfile.mcl.remote.RemoteHost
import com.wearfile.mcl.remote.RemoteSessions
import com.wearfile.mcl.ui.wear.BackEdgeButton
import com.wearfile.mcl.ui.wear.WearConfirmDialog
import com.wearfile.mcl.ui.wear.WearListButton
import com.wearfile.mcl.ui.wear.WearPage

@Composable
fun RemoteHostsScreen(
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onConnect: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var hosts by remember { mutableStateOf(HostStore.list(context)) }
    var menuFor by remember { mutableStateOf<RemoteHost?>(null) }
    var deleting by remember { mutableStateOf<RemoteHost?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        RemoteSessions.close()
        RemoteEdits.clearCache(context)
        hosts = HostStore.list(context)
    }

    WearPage(
        title = stringResource(R.string.ssh_title),
        edgeButton = { BackEdgeButton(onBack) }
    ) {
        item(key = "add") {
            WearListButton(
                Icons.Default.Add, stringResource(R.string.ssh_add_host), onAdd, filled = true
            )
        }
        if (hosts.isEmpty()) {
            item(key = "empty") {
                Text(
                    stringResource(R.string.ssh_no_hosts),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
        hosts.forEach { h ->
            item(key = h.id) {
                WearListButton(
                    if (h.useKey) Icons.Default.Key else Icons.Default.Cloud,
                    h.title,
                    onClick = { onConnect(h.id) },
                    secondary = "${h.username}@${h.host}" + if (h.port != 22) ":${h.port}" else "",
                    onLongClick = { menuFor = h }
                )
            }
        }
    }

    menuFor?.let { h ->
        AlertDialog(
            visible = true,
            onDismissRequest = { menuFor = null },
            title = { Text(h.title, maxLines = 2) },
            content = {
                item { MenuButton(stringResource(R.string.common_edit), Icons.Default.Edit) { menuFor = null; onEdit(h.id) } }
                item {
                    MenuButton(stringResource(R.string.ssh_forget_key), Icons.Default.Key) {
                        HostStore.forgetHostKey(context, h.host, h.port)
                        Toast.makeText(context, context.getString(R.string.ssh_key_forgotten), Toast.LENGTH_SHORT).show()
                        menuFor = null
                    }
                }
                item { MenuButton(stringResource(R.string.common_delete), Icons.Default.Delete, destructive = true) { deleting = h; menuFor = null } }
                item { MenuButton(stringResource(R.string.common_close), Icons.Default.Close) { menuFor = null } }
            }
        )
    }
    deleting?.let { h ->
        WearConfirmDialog(
            title = stringResource(R.string.ssh_delete_host_confirm, h.title),
            confirmText = stringResource(R.string.common_delete),
            onConfirm = { HostStore.delete(context, h.id); hosts = HostStore.list(context) },
            onDismiss = { deleting = null }
        )
    }
}
