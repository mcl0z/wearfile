package com.wearfile.mcl.reader

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.wear.compose.foundation.lazy.ScalingLazyListItemScope
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope

inline fun <T> ScalingLazyListScope.safeItemsIndexed(
    items: List<T>,
    noinline key: ((index: Int, item: T) -> Any)? = null,
    crossinline itemContent: @Composable ScalingLazyListItemScope.(index: Int, item: T) -> Unit
) = items(
    count = items.size,
    key = if (key != null) {
        { index ->
            val item = items.getOrNull(index)
            if (item != null) key(index, item) else "safe_scaling_key_$index"
        }
    } else null
) { index ->
    val item = items.getOrNull(index)
    if (item != null) {
        itemContent(index, item)
    }
}

inline fun <T> ScalingLazyListScope.safeItems(
    items: List<T>,
    noinline key: ((item: T) -> Any)? = null,
    crossinline itemContent: @Composable ScalingLazyListItemScope.(item: T) -> Unit
) = items(
    count = items.size,
    key = if (key != null) {
        { index ->
            val item = items.getOrNull(index)
            if (item != null) key(item) else "safe_scaling_key_$index"
        }
    } else null
) { index ->
    val item = items.getOrNull(index)
    if (item != null) {
        itemContent(item)
    }
}

inline fun <T> LazyListScope.safeItemsIndexed(
    items: List<T>,
    noinline key: ((index: Int, item: T) -> Any)? = null,
    crossinline itemContent: @Composable LazyItemScope.(index: Int, item: T) -> Unit
) = items(
    count = items.size,
    key = if (key != null) {
        { index ->
            val item = items.getOrNull(index)
            if (item != null) key(index, item) else "safe_lazy_key_$index"
        }
    } else null
) { index ->
    val item = items.getOrNull(index)
    if (item != null) {
        itemContent(index, item)
    }
}

inline fun <T> LazyListScope.safeItems(
    items: List<T>,
    noinline key: ((item: T) -> Any)? = null,
    crossinline itemContent: @Composable LazyItemScope.(item: T) -> Unit
) = items(
    count = items.size,
    key = if (key != null) {
        { index ->
            val item = items.getOrNull(index)
            if (item != null) key(item) else "safe_lazy_key_$index"
        }
    } else null
) { index ->
    val item = items.getOrNull(index)
    if (item != null) {
        itemContent(item)
    }
}
