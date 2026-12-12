package com.wearfile.mcl.ui.screen

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.lan.LanTransfer
import com.wearfile.mcl.localsend.LocalSendManager
import com.wearfile.mcl.mta.MtaManager
import com.wearfile.mcl.ui.wear.BackEdgeButton
import com.wearfile.mcl.ui.wear.WearListButton
import com.wearfile.mcl.ui.wear.WearPage

@Composable
fun TransferHubScreen(
    onWebTransfer: () -> Unit,
    onLocalSend: () -> Unit,
    onMta: () -> Unit,
    onBack: () -> Unit
) {
    val lan by LanTransfer.status.collectAsState()
    val ls by LocalSendManager.status.collectAsState()
    val mta by MtaManager.status.collectAsState()

    WearPage(
        title = stringResource(R.string.transfer_hub_title),
        edgeButton = { BackEdgeButton(onBack) }
    ) {
        item(key = "localsend") {
            WearListButton(
                icon = Icons.Default.Devices,
                label = stringResource(R.string.ls_title),
                onClick = onLocalSend,
                secondary = stringResource(if (ls.running) R.string.home_lan_on else R.string.home_lan_off)
            )
        }
        item(key = "mta") {
            WearListButton(
                icon = Icons.Default.WifiTethering,
                label = stringResource(R.string.mta_title),
                onClick = onMta,
                secondary = stringResource(if (mta.receiving) R.string.home_lan_on else R.string.mta_subtitle)
            )
        }
        item(key = "web") {
            WearListButton(
                icon = Icons.Default.Language,
                label = stringResource(R.string.transfer_web_title),
                onClick = onWebTransfer,
                secondary = stringResource(if (lan.running) R.string.home_lan_on else R.string.home_lan_off)
            )
        }
        item(key = "note") {
            Text(
                stringResource(R.string.transfer_hub_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}
