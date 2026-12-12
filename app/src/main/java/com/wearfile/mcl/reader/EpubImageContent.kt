package com.wearfile.mcl.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.wearfile.mcl.reader.EpubImageExtractor
import com.wearfile.mcl.reader.LocalLibrary

@Composable
internal fun EpubAwareText(
    text: String,
    bookId: String,
    modifier: Modifier = Modifier,
    maxImageHeight: androidx.compose.ui.unit.Dp = 220.dp,
    textContent: @Composable (String) -> Unit
) {
    val context = LocalContext.current
    val matches = EpubImageExtractor.markerRegex.findAll(text).toList()
    if (matches.isEmpty()) {
        textContent(text)
        return
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        var cursor = 0
        for (match in matches) {
            val preceding = text.substring(cursor, match.range.first).trim()
            if (preceding.isNotEmpty()) textContent(preceding)
            val file = LocalLibrary.resolveEpubImage(context, bookId, match.groupValues[1])
            if (file != null) {
                AsyncImage(
                    model = ImageRequest.Builder(context).data(file).crossfade(false).build(),
                    contentDescription = "章节插图",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxImageHeight)
                        .clip(RoundedCornerShape(6.dp)),
                    onLoading = {  }
                )
            }
            cursor = match.range.last + 1
        }
        val trailing = text.substring(cursor).trim()
        if (trailing.isNotEmpty()) textContent(trailing)
    }
}
