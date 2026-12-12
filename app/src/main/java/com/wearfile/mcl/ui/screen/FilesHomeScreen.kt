package com.wearfile.mcl.ui.screen

import android.os.Environment
import android.os.StatFs
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import com.wearfile.mcl.lan.LanTransfer
import com.wearfile.mcl.localsend.LocalSendManager
import com.wearfile.mcl.mta.MtaManager
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.ScrollIndicator
import androidx.wear.compose.material3.ScrollIndicatorDefaults
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.StorageAccess
import com.wearfile.mcl.ui.motion.appear
import com.wearfile.mcl.ui.motion.pressScale
import com.wearfile.mcl.ui.wear.ScrollHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private object FilesColors {
    val Background = Color(0xFF000000)
    val Text = Color(0xFFF4F5F6)
    val SubText = Color(0xFFA8ABB3)
    val Primary = Color(0xFFC1FF80)
    val OnPrimary = Color(0xFF102000)
    val Count = Color(0xFF435333)
    val Button = Color(0xFF1C1F21)
    val StorageTrack = Color(0xFF202426)
    val ScrollTrack = Color(0xFF42464A)
    val ScrollThumb = Color(0xFFF4F5F6)
}

data class FilesHomeUi(
    val usedBytes: Long? = null,
    val totalBytes: Long? = null,
    val downloadCount: Int? = null,
    val lanRunning: Boolean = false
)

@Composable
fun FilesHomeScreen(
    onDownload: () -> Unit,
    onImages: () -> Unit,
    onAudio: () -> Unit,
    onAllFiles: () -> Unit,
    onLan: () -> Unit,
    onRemote: () -> Unit,
    onSearchAndBookmarks: () -> Unit,
    onQuickAccess: () -> Unit,
    onSettings: () -> Unit,
    onCloudDrives: () -> Unit = {}
) {
    val context = LocalContext.current
    val lan by LanTransfer.status.collectAsState()
    val localSend by LocalSendManager.status.collectAsState()
    val mta by MtaManager.status.collectAsState()
    var ui by remember { mutableStateOf(FilesHomeUi()) }
    var tick by remember { mutableStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    LaunchedEffect(tick) {
        ui = withContext(Dispatchers.IO) { readFilesHomeUi(StorageAccess.root(context)) }
    }
    FilesHomeContent(
        ui.copy(lanRunning = lan.running || localSend.running || mta.receiving),
        onDownload, onImages, onAudio, onAllFiles, onLan, onRemote, onSearchAndBookmarks, onQuickAccess, onSettings, onCloudDrives
    )
}

private fun readFilesHomeUi(root: File): FilesHomeUi {
    var used: Long? = null
    var total: Long? = null
    runCatching {
        val st = StatFs(root.path)
        total = (st.blockCountLong * st.blockSizeLong).takeIf { it > 0 }
        used = total?.let { (it - st.availableBlocksLong * st.blockSizeLong).coerceAtLeast(0) }
    }
    val count = File(root, Environment.DIRECTORY_DOWNLOADS).list()?.size
    return FilesHomeUi(used, total, count)
}

@Composable
fun FilesHomeContent(
    ui: FilesHomeUi,
    onDownload: () -> Unit,
    onImages: () -> Unit,
    onAudio: () -> Unit,
    onAllFiles: () -> Unit,
    onLan: () -> Unit = {},
    onRemote: () -> Unit = {},
    onSearchAndBookmarks: () -> Unit = {},
    onQuickAccess: () -> Unit = {},
    onSettings: () -> Unit = {},
    onCloudDrives: () -> Unit = {}
) {
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    ScrollHaptics(listState)
    val base = MaterialTheme.colorScheme
    MaterialTheme(
        colorScheme = base.copy(background = FilesColors.Background, onBackground = FilesColors.Text)
    ) {
    AppScaffold {
        Box(Modifier.fillMaxSize().background(FilesColors.Background)) {
            ScreenScaffold(
                scrollState = listState,
                scrollIndicator = {
                    ScrollIndicator(
                        state = listState,
                        colors = ScrollIndicatorDefaults.colors(
                            indicatorColor = FilesColors.ScrollThumb,
                            trackColor = FilesColors.ScrollTrack
                        )
                    )
                }
            ) { contentPadding ->
                ScalingLazyColumn(
                    state = listState,
                    autoCentering = null,
                    contentPadding = PaddingValues(
                        start = contentPadding.calculateStartPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
                        end = contentPadding.calculateEndPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
                        top = contentPadding.calculateTopPadding(),
                        bottom = contentPadding.calculateBottomPadding() + 20.dp
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item(key = "header") { StorageHeader(ui) }
                    item(key = "download") {
                        DownloadButton(ui.downloadCount, onDownload, Modifier.appear(0))
                    }
                    item(key = "categories") {
                        Row(
                            Modifier.fillMaxWidth(0.8f).appear(1),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            CategoryButton(
                                Icons.Default.Image, stringResource(R.string.files_images), onImages,
                                Modifier.weight(1f)
                            )
                            CategoryButton(
                                Icons.Default.MusicNote, stringResource(R.string.files_audio), onAudio,
                                Modifier.weight(1f)
                            )
                        }
                    }
                    item(key = "all") {
                        PillButton(
                            onClick = onAllFiles,
                            modifier = Modifier.fillMaxWidth(0.85f).appear(2)
                        ) {
                            Icon(Icons.Default.FolderOpen, null, Modifier.size(20.dp), tint = FilesColors.Text)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(R.string.files_all), fontSize = 14.sp, color = FilesColors.Text,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    item(key = "lan") {
                        ListPill(
                            Icons.Default.Wifi, stringResource(R.string.home_lan), onLan,
                            Modifier.appear(3),
                            trailing = stringResource(if (ui.lanRunning) R.string.home_lan_on else R.string.home_lan_off),
                            trailingColor = if (ui.lanRunning) FilesColors.Primary else FilesColors.SubText
                        )
                    }
                    item(key = "cloud_drives") {
                        ListPill(Icons.Default.Cloud, stringResource(R.string.cloud_title), onCloudDrives, Modifier.appear(4))
                    }
                    item(key = "ssh") {
                        ListPill(Icons.Default.Cloud, stringResource(R.string.ssh_title), onRemote, Modifier.appear(4))
                    }
                    item(key = "hub") {
                        ListPill(Icons.Default.Star, stringResource(R.string.home_hub), onSearchAndBookmarks, Modifier.appear(4))
                    }
                    item(key = "quick") {
                        ListPill(Icons.Default.Bolt, stringResource(R.string.home_quick), onQuickAccess, Modifier.appear(5))
                    }
                    item(key = "settings") {
                        PillButton(
                            onClick = onSettings,
                            modifier = Modifier.widthIn(min = 124.dp).fillMaxWidth(0.48f).appear(6)
                        ) {
                            Icon(Icons.Default.Settings, null, Modifier.size(20.dp), tint = FilesColors.SubText)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(R.string.common_settings), fontSize = 14.sp, color = FilesColors.SubText,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun StorageHeader(ui: FilesHomeUi) {
    val used = ui.usedBytes
    val total = ui.totalBytes
    val context = LocalContext.current
    val fraction = if (used != null && total != null && total > 0) (used.toFloat() / total).coerceIn(0f, 1f) else 0f
    Column(Modifier.fillMaxWidth(0.62f).padding(top = 2.dp, bottom = 4.dp)) {
        Text(
            stringResource(R.string.files_title),
            fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold,
            color = FilesColors.Text, maxLines = 1
        )
        Text(
            if (used != null && total != null)
                stringResource(
                    R.string.files_used_of,
                    Formatter.formatFileSize(context, used), Formatter.formatFileSize(context, total)
                )
            else stringResource(R.string.files_used_unknown),
            fontSize = 12.sp, lineHeight = 15.sp, color = FilesColors.SubText, maxLines = 2
        )
        Spacer(Modifier.size(6.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(FilesColors.StorageTrack)) {
            Box(Modifier.fillMaxWidth(fraction).height(6.dp).clip(CircleShape).background(FilesColors.Primary))
        }
    }
}

@Composable
private fun DownloadButton(count: Int?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.folder_download)
    val cd = if (count != null) stringResource(R.string.files_download_cd, count) else label
    PillButton(
        onClick = onClick,
        color = FilesColors.Primary,
        modifier = modifier.fillMaxWidth(0.85f),
        description = cd,
        horizontalPadding = 16.dp,
        center = false
    ) {
        Icon(Icons.Default.Download, null, Modifier.size(20.dp), tint = FilesColors.OnPrimary)
        Spacer(Modifier.width(8.dp))
        Text(
            label, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = FilesColors.OnPrimary,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 4.dp)
        )
        Text(
            count?.toString() ?: "–", fontSize = 14.sp, color = FilesColors.Count, maxLines = 1
        )
    }
}

@Composable
private fun CategoryButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        val stacked = maxWidth < 84.dp
        PillButton(onClick = onClick, modifier = Modifier.fillMaxWidth(), horizontalPadding = 6.dp) {
            if (stacked) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 4.dp)) {
                    Icon(icon, null, Modifier.size(20.dp), tint = FilesColors.Text)
                    Text(label, fontSize = 13.sp, color = FilesColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else {
                Icon(icon, null, Modifier.size(20.dp), tint = FilesColors.Text)
                Spacer(Modifier.width(4.dp))
                Text(label, fontSize = 14.sp, color = FilesColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun ListPill(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    trailingColor: Color = FilesColors.SubText
) {
    PillButton(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(0.85f),
        horizontalPadding = 16.dp,
        center = false
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = FilesColors.Text)
        Spacer(Modifier.width(8.dp))
        Text(
            label, fontSize = 14.sp, lineHeight = 16.sp, color = FilesColors.Text, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 4.dp, top = 4.dp, bottom = 4.dp)
        )
        if (trailing != null) Text(trailing, fontSize = 12.sp, color = trailingColor, maxLines = 1)
    }
}

@Composable
private fun PillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = FilesColors.Button,
    description: String? = null,
    horizontalPadding: androidx.compose.ui.unit.Dp = 10.dp,
    center: Boolean = true,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit
) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier
            .heightIn(min = 48.dp)
            .pressScale(source)
            .clip(CircleShape)
            .background(color)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .then(
                if (description != null) Modifier.clearAndSetSemantics {
                    contentDescription = description
                    role = Role.Button
                } else Modifier
            )
            .padding(horizontal = horizontalPadding),
        horizontalArrangement = if (center) Arrangement.Center else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

private val sample = FilesHomeUi(usedBytes = 3_200_000_000, totalBytes = 16_000_000_000, downloadCount = 12)

@Preview(name = "Round large", device = "id:wearos_large_round", showSystemUi = true)
@Composable
private fun PreviewLarge() = FilesHomeContent(sample, {}, {}, {}, {})

@Preview(name = "Round small", device = "id:wearos_small_round", showSystemUi = true)
@Composable
private fun PreviewSmall() = FilesHomeContent(sample, {}, {}, {}, {})

@Preview(name = "Large font", device = "id:wearos_small_round", fontScale = 1.4f, showSystemUi = true)
@Composable
private fun PreviewLargeFont() = FilesHomeContent(sample, {}, {}, {}, {})

@Preview(name = "Unknown data", device = "id:wearos_large_round", showSystemUi = true)
@Composable
private fun PreviewUnknown() = FilesHomeContent(FilesHomeUi(), {}, {}, {}, {})
