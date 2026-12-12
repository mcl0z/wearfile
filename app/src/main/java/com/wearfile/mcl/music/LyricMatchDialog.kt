package com.wearfile.mcl.music

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.wearfile.mcl.music.LyricCacheManager
import com.wearfile.mcl.music.LyricLine
import com.wearfile.mcl.music.MusicPlatform
import com.wearfile.mcl.music.Song
import com.wearfile.mcl.music.MusicApi
import com.wearfile.mcl.music.TtmlLyricApi
import com.wearfile.mcl.music.bouncingClickable
import com.wearfile.mcl.music.edgeSwipeToDismiss
import com.wearfile.mcl.music.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LyricMatchContent(
    song: Song,
    onDismiss: () -> Unit,
    onLyricMatched: (List<LyricLine>) -> Unit,
    onVibrate: () -> Unit = {}
) {
    val coroutineScope = rememberCoroutineScope()
    var searchKeyword by remember { mutableStateOf(LyricCacheManager.cleanTitle(song.title)) }
    var candidates by remember { mutableStateOf<List<Song>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var hasSearched by remember { mutableStateOf(false) }
    var toastMessage by remember { mutableStateOf<String?>(null) }

    fun doSearch(query: String) {
        val clean = query.trim()
        if (clean.isBlank()) return
        isLoading = true
        hasSearched = true
        toastMessage = null
        coroutineScope.launch {
            val res = withContext(Dispatchers.IO) {
                MusicApi.search(clean, MusicPlatform.NETEASE, page = 1, limit = 15)
            }
            candidates = res.getOrDefault(emptyList())
            isLoading = false
        }
    }

    LaunchedEffect(Unit) {
        if (searchKeyword.isNotBlank()) {
            doSearch(searchKeyword)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .height(26.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(WatchPillBackground)
                    .border(1.dp, WatchOutline, RoundedCornerShape(13.dp))
                    .bouncingClickable {
                        onVibrate()
                        onDismiss()
                    }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "返回歌词",
                    color = WatchMutedText,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        item {
            Text(
                text = "精准匹配歌词",
                color = WatchOnSurface,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold
            )
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .height(30.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(Color(0xFF161620))
                    .border(1.dp, BrandGreen.copy(alpha = 0.5f), RoundedCornerShape(15.dp))
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = null,
                    tint = BrandGreen,
                    modifier = Modifier.size(12.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                BasicTextField(
                    value = searchKeyword,
                    onValueChange = { searchKeyword = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = WatchOnSurface
                    ),
                    cursorBrush = SolidColor(BrandGreen),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        if (searchKeyword.isNotBlank()) {
                            onVibrate()
                            doSearch(searchKeyword)
                        }
                    }),
                    decorationBox = { innerTextField ->
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (searchKeyword.isBlank()) {
                                Text(
                                    text = "输入歌名搜索...",
                                    fontSize = 9.5.sp,
                                    color = WatchMutedText
                                )
                            }
                            innerTextField()
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                if (searchKeyword.isNotBlank()) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Clear",
                        tint = WatchMutedText,
                        modifier = Modifier
                            .size(13.dp)
                            .bouncingClickable {
                                searchKeyword = ""
                            }
                    )
                }
            }
        }

        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .height(28.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isLoading) WatchCardBackground else BrandGreen)
                    .bouncingClickable {
                        if (!isLoading && searchKeyword.isNotBlank()) {
                            onVibrate()
                            doSearch(searchKeyword)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (isLoading) "正在检索曲库..." else "搜索匹配",
                    color = if (isLoading) WatchMutedText else Color.Black,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        if (isLoading) {
            item {
                Text(
                    text = "正在全网检索候选歌词...",
                    color = BrandGreen,
                    fontSize = 9.sp,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }
        } else if (candidates.isEmpty() && hasSearched) {
            item {
                Text(
                    text = "未找到候选，请修改关键词重试",
                    color = WatchMutedText,
                    fontSize = 9.sp,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }

        if (toastMessage != null) {
            item {
                Text(
                    text = toastMessage!!,
                    color = Color(0xFFEF4444),
                    fontSize = 8.5.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }

        if (!isLoading && candidates.isNotEmpty()) {
            items(candidates) { itemSong ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth(0.92f)
                        .height(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(WatchCardBackground)
                        .border(1.dp, WatchOutline, RoundedCornerShape(10.dp))
                        .bouncingClickable {
                            onVibrate()
                            coroutineScope.launch {
                                isLoading = true
                                toastMessage = null
                                val lyrics = withContext(Dispatchers.IO) {
                                    TtmlLyricApi.fetchLyric(itemSong.id)
                                }
                                isLoading = false
                                if (lyrics.isNotEmpty()) {
                                    onLyricMatched(lyrics)
                                    onDismiss()
                                } else {
                                    toastMessage = "该候选暂无可用歌词，请选用其他候选"
                                }
                            }
                        }
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = BrandGreen,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (itemSong.artist.isNotBlank()) "${itemSong.title} - ${itemSong.artist}" else itemSong.title,
                        color = WatchOnSurface,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "选用",
                        color = BrandGreen,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
fun LyricMatchDialog(
    song: Song,
    onDismiss: () -> Unit,
    onLyricMatched: (List<LyricLine>) -> Unit,
    onVibrate: () -> Unit = {}
) {
    BackHandler {
        onVibrate()
        onDismiss()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0A0A10))
                .edgeSwipeToDismiss {
                    onVibrate()
                    onDismiss()
                },
            contentAlignment = Alignment.Center
        ) {
            LyricMatchContent(
                song = song,
                onDismiss = onDismiss,
                onLyricMatched = onLyricMatched,
                onVibrate = onVibrate
            )
        }
    }
}

