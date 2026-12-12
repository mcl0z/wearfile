package com.wearfile.mcl.ui.screen

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Link
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.wearfile.mcl.R
import com.wearfile.mcl.ui.wear.BackEdgeButton
import com.wearfile.mcl.ui.wear.WearListButton
import com.wearfile.mcl.ui.wear.WearPage

@Composable
fun CloudDrivesScreen(
    onBaidu: () -> Unit,
    onQuark: () -> Unit,
    onDirectLink: () -> Unit,
    onBack: () -> Unit
) {
    WearPage(stringResource(R.string.cloud_title), edgeButton = { BackEdgeButton(onBack) }) {
        item("direct_link") {
            WearListButton(
                Icons.Default.Link,
                stringResource(R.string.dl_title),
                onDirectLink,
                secondary = stringResource(R.string.dl_supported_short)
            )
        }
        item("baidu") { WearListButton(Icons.Default.Cloud, stringResource(R.string.baidu_title), onBaidu) }
        item("quark") { WearListButton(Icons.Default.Cloud, stringResource(R.string.quark_title), onQuark,
            secondary = stringResource(R.string.quark_experimental)) }
    }
}
