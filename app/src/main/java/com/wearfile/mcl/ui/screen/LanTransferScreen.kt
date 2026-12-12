package com.wearfile.mcl.ui.screen

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.StorageAccess
import com.wearfile.mcl.lan.LanPrefs
import com.wearfile.mcl.lan.LanTransfer
import com.wearfile.mcl.ui.wear.BackEdgeButton
import com.wearfile.mcl.ui.wear.WearInputDialog
import com.wearfile.mcl.ui.wear.WearListButton
import com.wearfile.mcl.ui.wear.WearPage

private enum class LanDialog { PIN, PORT }

@Composable
fun LanTransferScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val status by LanTransfer.status.collectAsState()
    var pin by remember { mutableStateOf(LanPrefs.pin(context)) }
    var port by remember { mutableStateOf(LanPrefs.port(context)) }
    var write by remember { mutableStateOf(LanPrefs.allowWrite(context)) }
    var dialog by remember { mutableStateOf<LanDialog?>(null) }

    fun toast(res: Int) = Toast.makeText(context, context.getString(res), Toast.LENGTH_SHORT).show()
    fun applyIfRunning() { if (LanTransfer.status.value.running) LanTransfer.start(context) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { if (StorageAccess.hasAccess(context)) LanTransfer.start(context) }

    fun turnOn() {
        if (StorageAccess.hasAccess(context)) LanTransfer.start(context)
        else permissionLauncher.launch(StorageAccess.runtimePermissions)
    }

    WearPage(
        title = stringResource(R.string.lan_title),
        edgeButton = { BackEdgeButton(onBack) }
    ) {
        item(key = "switch") {
            SwitchButton(
                checked = status.running,
                onCheckedChange = { on -> if (on) turnOn() else LanTransfer.stop(context) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.lan_switch), maxLines = 1) },
                secondaryLabel = {
                    Text(
                        stringResource(if (status.running) R.string.home_lan_on else R.string.lan_off_sub),
                        maxLines = 1
                    )
                }
            )
        }

        if (status.failed && !status.running) {
            item(key = "failed") {
                Text(
                    stringResource(R.string.lan_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }

        if (status.running) {
            item(key = "address") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.large)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text(
                        stringResource(R.string.lan_address),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SelectionContainer {
                        Text(
                            status.url ?: stringResource(R.string.lan_no_network),
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
            item(key = "how") {
                Text(
                    stringResource(R.string.lan_how),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }

        item(key = "pin") {
            WearListButton(
                Icons.Default.Lock, stringResource(R.string.lan_pin), { dialog = LanDialog.PIN },
                secondary = pin
            )
        }
        item(key = "pin_new") {
            WearListButton(
                Icons.Default.Refresh, stringResource(R.string.lan_pin_new),
                {
                    pin = LanPrefs.regeneratePin(context)
                    applyIfRunning()
                }
            )
        }
        item(key = "port") {
            WearListButton(
                Icons.Default.SettingsEthernet, stringResource(R.string.lan_port), { dialog = LanDialog.PORT },
                secondary = port.toString()
            )
        }
        item(key = "write") {
            SwitchButton(
                checked = write,
                onCheckedChange = {
                    write = it
                    LanPrefs.setAllowWrite(context, it)
                    applyIfRunning()
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.lan_write), maxLines = 1) },
                secondaryLabel = { Text(stringResource(R.string.lan_write_sub), maxLines = 1) }
            )
        }
        item(key = "note") {
            Text(
                stringResource(R.string.lan_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }

    when (dialog) {
        LanDialog.PIN -> WearInputDialog(
            title = stringResource(R.string.lan_pin),
            initialValue = pin,
            keyboardType = KeyboardType.NumberPassword,
            onConfirm = { v ->
                val t = v.trim()
                if (t.length in 4..8 && t.all { it.isDigit() }) {
                    pin = t
                    LanPrefs.setPin(context, t)
                    applyIfRunning()
                } else toast(R.string.lan_bad_pin)
            },
            onDismiss = { dialog = null }
        )
        LanDialog.PORT -> WearInputDialog(
            title = stringResource(R.string.lan_port),
            initialValue = port.toString(),
            keyboardType = KeyboardType.Number,
            onConfirm = { v ->
                val p = v.trim().toIntOrNull()
                if (p != null && p in 1024..65535) {
                    port = p
                    LanPrefs.setPort(context, p)
                    applyIfRunning()
                } else toast(R.string.lan_bad_port)
            },
            onDismiss = { dialog = null }
        )
        null -> {}
    }
}
