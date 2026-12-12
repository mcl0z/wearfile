package com.wearfile.mcl.localsend

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.wear.compose.material3.ListSubHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.StorageAccess
import com.wearfile.mcl.ui.wear.BackEdgeButton
import com.wearfile.mcl.ui.wear.RadioPrereqs
import com.wearfile.mcl.ui.wear.WearInputDialog
import com.wearfile.mcl.ui.wear.WearListButton
import com.wearfile.mcl.ui.wear.WearPage

private sealed interface LsDialog {
    data object Alias : LsDialog
    data object Pin : LsDialog
    data object Port : LsDialog
    data object ManualIp : LsDialog
    data class SendText(val peer: LocalSendPeer) : LsDialog
    data class PeerPin(val peer: LocalSendPeer, val pendingText: String? = null) : LsDialog
}

@Composable
fun LocalSendScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val status by LocalSendManager.status.collectAsState()
    val peers by LocalSendManager.peers.collectAsState()
    val pendingSend by LocalSendManager.pendingSendFiles.collectAsState()

    var alias by remember { mutableStateOf(LocalSendPrefs.alias(context)) }
    var port by remember { mutableStateOf(LocalSendPrefs.port(context)) }
    var https by remember { mutableStateOf(LocalSendPrefs.useHttps(context)) }
    var quickSave by remember { mutableStateOf(LocalSendPrefs.quickSave(context)) }
    var pin by remember { mutableStateOf(LocalSendPrefs.pin(context)) }
    var dialog by remember { mutableStateOf<LsDialog?>(null) }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    fun applyIfRunning() { if (LocalSendManager.status.value.running) LocalSendManager.start(context) }

    var pendingStart by remember { mutableStateOf(false) }

    val wifiLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (pendingStart && RadioPrereqs.isWifiEnabled(context)) {
            pendingStart = false
            LocalSendManager.start(context)
        } else if (pendingStart) {
            pendingStart = false
            toast(context.getString(R.string.mta_enable_wifi_hint))
        }
    }

    fun ensureWifiAndStart() {
        if (RadioPrereqs.isWifiEnabled(context) || RadioPrereqs.tryEnableWifiDirectly(context)) {
            pendingStart = false
            LocalSendManager.start(context)
        } else {
            pendingStart = true
            toast(context.getString(R.string.mta_enable_wifi_hint))
            runCatching { wifiLauncher.launch(RadioPrereqs.wifiEnableIntent(context)) }
                .onFailure { pendingStart = false }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { if (StorageAccess.hasAccess(context)) ensureWifiAndStart() }

    fun turnOn() {
        if (StorageAccess.hasAccess(context)) ensureWifiAndStart()
        else permissionLauncher.launch(StorageAccess.runtimePermissions)
    }

    LaunchedEffect(pendingSend.isNotEmpty()) {
        if (pendingSend.isNotEmpty() && !LocalSendManager.status.value.running && StorageAccess.hasAccess(context)) {
            LocalSendManager.start(context)
        } else if (LocalSendManager.status.value.running) {
            LocalSendManager.refreshPeers()
        }
    }

    fun handleSendResult(peer: LocalSendPeer, res: LocalSendClient.SendResult, text: String? = null) {
        when (res) {
            LocalSendClient.SendResult.Success -> toast(context.getString(R.string.ls_send_ok))
            LocalSendClient.SendResult.PinRequired -> dialog = LsDialog.PeerPin(peer, text)
            LocalSendClient.SendResult.Rejected -> toast(context.getString(R.string.ls_send_rejected))
            LocalSendClient.SendResult.Busy -> toast(context.getString(R.string.ls_send_busy))
            LocalSendClient.SendResult.Cancelled -> toast(context.getString(R.string.ls_send_cancelled))
            is LocalSendClient.SendResult.Failed -> toast(context.getString(R.string.ls_send_failed, res.message))
        }
    }

    WearPage(
        title = stringResource(R.string.ls_title),
        edgeButton = { BackEdgeButton(onBack) }
    ) {
        if (pendingSend.isNotEmpty()) {
            item(key = "pending_banner") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.large)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text(
                        stringResource(R.string.ls_pending_send, pendingSend.size),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        stringResource(R.string.ls_pending_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
            item(key = "pending_clear") {
                WearListButton(
                    Icons.Default.Close,
                    stringResource(R.string.ls_pending_clear),
                    { LocalSendManager.clearPendingSend() }
                )
            }
        }

        item(key = "switch") {
            SwitchButton(
                checked = status.running,
                onCheckedChange = { on -> if (on) turnOn() else LocalSendManager.stop(context) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.ls_switch), maxLines = 1) },
                secondaryLabel = {
                    Text(
                        stringResource(if (status.running) R.string.home_lan_on else R.string.ls_off_sub),
                        maxLines = 1
                    )
                }
            )
        }

        if (status.failed && !status.running) {
            item(key = "failed") {
                Text(
                    stringResource(R.string.ls_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }

        if (status.running) {
            item(key = "self_card") {
                val proto = if (status.https) "HTTPS" else "HTTP"
                val addr = status.ip?.let { "$it:${status.port} · $proto" } ?: stringResource(R.string.lan_no_network)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.large)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text(
                        "${stringResource(R.string.ls_device_card)} · ${status.alias}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        addr,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        item(key = "peers_hdr") {
            ListSubHeader { Text(stringResource(R.string.ls_peers_header)) }
        }

        if (peers.isEmpty()) {
            item(key = "peers_empty") {
                Text(
                    stringResource(R.string.ls_peers_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                )
            }
        } else {
            peers.forEach { peer ->
                item(key = "peer:${peer.id}") {
                    val icon = when (peer.info.deviceType.lowercase()) {
                        "desktop", "server" -> Icons.Default.Computer
                        "mobile" -> Icons.Default.PhoneAndroid
                        else -> Icons.Default.Devices
                    }
                    val sub = buildString {
                        peer.info.deviceModel?.takeIf { it.isNotBlank() }?.let { append(it).append(" · ") }
                        append(peer.ip)
                    }
                    WearListButton(
                        icon = icon,
                        label = peer.info.alias,
                        secondary = sub,
                        onClick = {
                            if (pendingSend.isNotEmpty()) {
                                LocalSendManager.sendQueuedTo(context, peer) { res ->
                                    handleSendResult(peer, res)
                                }
                            } else {
                                dialog = LsDialog.SendText(peer)
                            }
                        }
                    )
                }
            }
        }

        item(key = "peers_refresh") {
            WearListButton(Icons.Default.Refresh, stringResource(R.string.ls_peers_refresh), {
                if (status.running) LocalSendManager.refreshPeers() else turnOn()
            })
        }
        item(key = "peer_manual") {
            WearListButton(Icons.Default.Add, stringResource(R.string.ls_peer_manual), {
                dialog = LsDialog.ManualIp
            })
        }

        item(key = "settings_hdr") {
            ListSubHeader { Text(stringResource(R.string.ls_settings_header)) }
        }
        item(key = "alias") {
            WearListButton(Icons.Default.Badge, stringResource(R.string.ls_alias), { dialog = LsDialog.Alias }, secondary = alias)
        }
        item(key = "quick_save") {
            SwitchButton(
                checked = quickSave,
                onCheckedChange = {
                    quickSave = it
                    LocalSendPrefs.setQuickSave(context, it)
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.ls_quick_save), maxLines = 1) },
                secondaryLabel = { Text(stringResource(R.string.ls_quick_save_sub), maxLines = 1) }
            )
        }
        item(key = "pin") {
            WearListButton(
                Icons.Default.Lock,
                stringResource(R.string.ls_pin),
                { dialog = LsDialog.Pin },
                secondary = pin.ifBlank { stringResource(R.string.ls_pin_none) }
            )
        }
        if (pin.isNotEmpty()) {
            item(key = "pin_clear") {
                WearListButton(
                    Icons.Default.Close,
                    stringResource(R.string.ls_pin_none),
                    {
                        pin = ""
                        LocalSendPrefs.setPin(context, "")
                    }
                )
            }
        }
        item(key = "https") {
            SwitchButton(
                checked = https,
                onCheckedChange = {
                    https = it
                    LocalSendPrefs.setUseHttps(context, it)
                    applyIfRunning()
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.ls_https), maxLines = 1) },
                secondaryLabel = { Text(stringResource(R.string.ls_https_sub), maxLines = 1) }
            )
        }
        item(key = "port") {
            WearListButton(
                Icons.Default.SettingsEthernet,
                stringResource(R.string.ls_port),
                { dialog = LsDialog.Port },
                secondary = port.toString()
            )
        }
        item(key = "save_dir") {
            Text(
                stringResource(R.string.ls_save_dir),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }

    when (val d = dialog) {
        LsDialog.Alias -> WearInputDialog(
            title = stringResource(R.string.ls_alias),
            initialValue = alias,
            onConfirm = { v ->
                val t = v.trim().take(32)
                if (t.isNotEmpty()) {
                    alias = t
                    LocalSendPrefs.setAlias(context, t)
                    applyIfRunning()
                }
            },
            onDismiss = { dialog = null }
        )
        LsDialog.Pin -> WearInputDialog(
            title = stringResource(R.string.ls_pin),
            initialValue = pin,
            placeholder = stringResource(R.string.ls_pin_hint),
            onConfirm = { v ->
                val t = v.trim()
                pin = if (t == "-") "" else t
                LocalSendPrefs.setPin(context, pin)
            },
            onDismiss = { dialog = null }
        )
        LsDialog.Port -> WearInputDialog(
            title = stringResource(R.string.ls_port),
            initialValue = port.toString(),
            keyboardType = KeyboardType.Number,
            onConfirm = { v ->
                val p = v.trim().toIntOrNull()
                if (p != null && p in 1024..65535) {
                    port = p
                    LocalSendPrefs.setPort(context, p)
                    applyIfRunning()
                } else toast(context.getString(R.string.lan_bad_port))
            },
            onDismiss = { dialog = null }
        )
        LsDialog.ManualIp -> WearInputDialog(
            title = stringResource(R.string.ls_peer_manual),
            initialValue = "",
            placeholder = stringResource(R.string.ls_peer_manual_hint),
            onConfirm = { v ->
                LocalSendManager.probeManual(context, v) { found ->
                    if (found != null) toast(context.getString(R.string.ls_peer_found, found.info.alias))
                    else toast(context.getString(R.string.ls_peer_not_found))
                }
            },
            onDismiss = { dialog = null }
        )
        is LsDialog.SendText -> WearInputDialog(
            title = stringResource(R.string.ls_send_text_title, d.peer.info.alias),
            initialValue = "",
            placeholder = stringResource(R.string.ls_send_text_hint),
            maxLines = 3,
            onConfirm = { text ->
                LocalSendManager.sendTextTo(context, d.peer, text) { res ->
                    handleSendResult(d.peer, res, text = text)
                }
            },
            onDismiss = { dialog = null }
        )
        is LsDialog.PeerPin -> WearInputDialog(
            title = stringResource(R.string.ls_send_pin_title),
            initialValue = "",
            keyboardType = KeyboardType.NumberPassword,
            onConfirm = { enteredPin ->
                if (d.pendingText != null) {
                    LocalSendManager.sendTextTo(context, d.peer, d.pendingText, pin = enteredPin) { res ->
                        handleSendResult(d.peer, res, text = d.pendingText)
                    }
                } else {
                    LocalSendManager.sendQueuedTo(context, d.peer, pin = enteredPin) { res ->
                        handleSendResult(d.peer, res)
                    }
                }
            },
            onDismiss = { dialog = null }
        )
        null -> {}
    }
}
