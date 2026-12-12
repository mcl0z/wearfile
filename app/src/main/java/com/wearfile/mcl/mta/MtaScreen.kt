package com.wearfile.mcl.mta

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Router
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.ListSubHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.ui.wear.BackEdgeButton
import com.wearfile.mcl.ui.wear.RadioPrereqs
import com.wearfile.mcl.ui.wear.WearInputDialog
import com.wearfile.mcl.ui.wear.WearListButton
import com.wearfile.mcl.ui.wear.WearPage

private sealed interface MtaDialog {
    data object Alias : MtaDialog
    data object P2pMac : MtaDialog
    data class SendText(val peer: MtaPeer) : MtaDialog
}

@Composable
fun MtaScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val status by MtaManager.status.collectAsState()
    val peers by MtaManager.peers.collectAsState()
    val pendingSend by MtaManager.pendingSendFiles.collectAsState()

    var alias by remember { mutableStateOf(MtaPrefs.alias(context)) }
    var quickSave by remember { mutableStateOf(MtaPrefs.quickSave(context)) }
    var supports5Ghz by remember { mutableStateOf(MtaPrefs.supports5Ghz(context)) }
    var manualMac by remember { mutableStateOf(MtaPrefs.manualP2pMac(context)) }
    var dialog by remember { mutableStateOf<MtaDialog?>(null) }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    lateinit var continuePrereqFlow: () -> Unit

    val btLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == android.app.Activity.RESULT_OK || RadioPrereqs.isBluetoothEnabled(context)) {
            continuePrereqFlow()
        } else {
            pendingAction = null
            toast(context.getString(R.string.mta_enable_bt_hint))
        }
    }

    val wifiLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (RadioPrereqs.isWifiEnabled(context)) {
            continuePrereqFlow()
        } else {
            pendingAction = null
            toast(context.getString(R.string.mta_enable_wifi_hint))
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (MtaManager.hasPermissions(context)) {
            continuePrereqFlow()
        } else {
            pendingAction = null
            toast(context.getString(R.string.mta_need_perm))
        }
    }

    continuePrereqFlow = {
        val action = pendingAction
        if (action != null) {
            when {
                !MtaManager.hasPermissions(context) -> {
                    permLauncher.launch(MtaManager.requiredPermissions())
                }
                !RadioPrereqs.isBluetoothEnabled(context) -> {
                    toast(context.getString(R.string.mta_enable_bt_hint))
                    runCatching { btLauncher.launch(RadioPrereqs.bluetoothEnableIntent(context)) }
                        .onFailure { pendingAction = null }
                }
                !RadioPrereqs.isWifiEnabled(context) -> {
                    if (RadioPrereqs.tryEnableWifiDirectly(context)) {
                        pendingAction = null
                        action()
                    } else {
                        toast(context.getString(R.string.mta_enable_wifi_hint))
                        runCatching { wifiLauncher.launch(RadioPrereqs.wifiEnableIntent(context)) }
                            .onFailure { pendingAction = null }
                    }
                }
                else -> {
                    pendingAction = null
                    action()
                }
            }
        }
    }

    fun withPermissions(action: () -> Unit) {
        pendingAction = action
        continuePrereqFlow()
    }

    LaunchedEffect(pendingSend.isNotEmpty()) {
        if (pendingSend.isNotEmpty()) {
            withPermissions { MtaManager.startScan(context) }
        }
    }

    DisposableEffect(Unit) {
        onDispose { MtaManager.stopScan() }
    }

    fun handleSendResult(res: MtaTransferServer.Result) {
        when (res) {
            MtaTransferServer.Result.Success -> toast(context.getString(R.string.mta_send_ok))
            MtaTransferServer.Result.Rejected -> toast(context.getString(R.string.mta_send_rejected))
            MtaTransferServer.Result.Cancelled -> toast(context.getString(R.string.mta_send_cancelled))
            is MtaTransferServer.Result.Failed -> toast(context.getString(R.string.mta_send_failed, res.message))
        }
    }

    WearPage(
        title = stringResource(R.string.mta_title),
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
                    { MtaManager.clearPendingSend() }
                )
            }
        }

        item(key = "recv_switch") {
            SwitchButton(
                checked = status.receiving,
                onCheckedChange = { on ->
                    if (on) withPermissions { MtaManager.startReceiving(context) }
                    else MtaManager.stopReceiving(context)
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.mta_switch), maxLines = 1) },
                secondaryLabel = {
                    Text(
                        stringResource(if (status.receiving) R.string.home_lan_on else R.string.mta_off_sub),
                        maxLines = 1
                    )
                }
            )
        }

        status.error?.takeIf { it.isNotBlank() }?.let { msg ->
            item(key = "err") {
                val isProgress = msg.endsWith("…") || msg.startsWith("正在") || msg.startsWith("收到") || msg.startsWith("已连上热点，")
                val bgColor = if (isProgress) {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                } else {
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f)
                }
                val fgColor = if (isProgress) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onErrorContainer
                }
                Text(
                    msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = fgColor,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(bgColor, MaterialTheme.shapes.medium)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }

        if (status.receiving) {
            item(key = "visible_card") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.large)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text(
                        stringResource(R.string.mta_visible_card),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "${status.alias} · #${status.senderId}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        item(key = "peers_hdr") {
            ListSubHeader { Text(stringResource(R.string.mta_peers_header)) }
        }
        item(key = "scan_btn") {
            WearListButton(
                icon = Icons.AutoMirrored.Filled.BluetoothSearching,
                label = stringResource(if (status.scanning) R.string.mta_scan_stop else R.string.mta_scan_start),
                onClick = {
                    if (status.scanning) MtaManager.stopScan()
                    else withPermissions { MtaManager.startScan(context) }
                }
            )
        }

        if (peers.isEmpty()) {
            item(key = "peers_empty") {
                Text(
                    if (status.scanning) "正在扫描… 请在手机下拉控制中心开启“互传”并保持亮屏"
                    else stringResource(R.string.mta_peers_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        } else {
            peers.forEach { peer ->
                item(key = "peer:${peer.bleAddress}") {
                    WearListButton(
                        icon = Icons.Default.PhoneAndroid,
                        label = peer.name,
                        secondary = "${peer.brand} · ${peer.rssi} dBm",
                        onClick = {
                            withPermissions {
                                if (pendingSend.isNotEmpty()) {
                                    MtaManager.sendQueuedTo(context, peer, ::handleSendResult)
                                } else {
                                    dialog = MtaDialog.SendText(peer)
                                }
                            }
                        }
                    )
                }
            }
        }

        item(key = "settings_hdr") {
            ListSubHeader { Text(stringResource(R.string.ls_settings_header)) }
        }
        item(key = "alias") {
            WearListButton(Icons.Default.Badge, stringResource(R.string.ls_alias), { dialog = MtaDialog.Alias }, secondary = alias)
        }
        item(key = "quick_save") {
            SwitchButton(
                checked = quickSave,
                onCheckedChange = {
                    quickSave = it
                    MtaPrefs.setQuickSave(context, it)
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.ls_quick_save), maxLines = 1) },
                secondaryLabel = { Text(stringResource(R.string.ls_quick_save_sub), maxLines = 1) }
            )
        }
        item(key = "5ghz") {
            SwitchButton(
                checked = supports5Ghz,
                onCheckedChange = {
                    supports5Ghz = it
                    MtaPrefs.setSupports5Ghz(context, it)
                    if (status.receiving) MtaManager.startReceiving(context)
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.mta_5ghz), maxLines = 1) },
                secondaryLabel = { Text(stringResource(R.string.mta_5ghz_sub), maxLines = 1) }
            )
        }
        item(key = "p2p_mac") {
            WearListButton(
                Icons.Default.Router,
                stringResource(R.string.mta_mac_title),
                { dialog = MtaDialog.P2pMac },
                secondary = manualMac.ifBlank { stringResource(R.string.mta_mac_auto) }
            )
        }
        if (manualMac.isNotEmpty()) {
            item(key = "p2p_mac_clear") {
                WearListButton(
                    Icons.Default.Close,
                    stringResource(R.string.mta_mac_auto),
                    {
                        manualMac = ""
                        MtaPrefs.setManualP2pMac(context, "")
                    }
                )
            }
        }
        item(key = "mac_note") {
            Text(
                stringResource(R.string.mta_mac_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
        item(key = "save_dir") {
            Text(
                stringResource(R.string.mta_save_dir),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
    }

    when (val d = dialog) {
        MtaDialog.Alias -> WearInputDialog(
            title = stringResource(R.string.ls_alias),
            initialValue = alias,
            onConfirm = { v ->
                val t = v.trim().take(24)
                if (t.isNotEmpty()) {
                    alias = t
                    MtaPrefs.setAlias(context, t)
                    if (status.receiving) MtaManager.startReceiving(context)
                }
            },
            onDismiss = { dialog = null }
        )
        MtaDialog.P2pMac -> WearInputDialog(
            title = stringResource(R.string.mta_mac_title),
            initialValue = manualMac,
            placeholder = stringResource(R.string.mta_mac_hint),
            onConfirm = { v ->
                if (MtaPrefs.setManualP2pMac(context, v)) {
                    manualMac = MtaPrefs.manualP2pMac(context)
                } else {
                    toast(context.getString(R.string.mta_mac_bad))
                }
            },
            onDismiss = { dialog = null }
        )
        is MtaDialog.SendText -> WearInputDialog(
            title = stringResource(R.string.ls_send_text_title, d.peer.name),
            initialValue = "",
            placeholder = stringResource(R.string.ls_send_text_hint),
            maxLines = 3,
            onConfirm = { text ->
                MtaManager.sendTextTo(context, d.peer, text, ::handleSendResult)
            },
            onDismiss = { dialog = null }
        )
        null -> {}
    }
}
