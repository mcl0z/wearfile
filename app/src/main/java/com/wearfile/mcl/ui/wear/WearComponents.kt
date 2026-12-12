package com.wearfile.mcl.ui.wear

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.LocalContentColor
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R

@Composable
fun WearTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    maxLines: Int = 1,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(color = scheme.surfaceContainerHigh, shape = MaterialTheme.shapes.small)
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = maxLines == 1,
            maxLines = maxLines,
            textStyle = textStyle,
            cursorBrush = SolidColor(scheme.primary),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
            keyboardActions = KeyboardActions(
                onDone = { onImeAction?.invoke() },
                onGo = { onImeAction?.invoke() },
                onSearch = { onImeAction?.invoke() },
                onSend = { onImeAction?.invoke() }
            ),
            decorationBox = { innerTextField ->
                Box(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    if (value.isEmpty() && placeholder != null) {
                        Text(
                            text = placeholder,
                            style = textStyle,
                            color = scheme.onSurfaceVariant
                        )
                    }
                    innerTextField()
                }
            }
        )
    }
}

@Composable
fun WearEditRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    placeholder: String = "—",
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Card(onClick = onClick, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value.ifBlank { placeholder },
                style = MaterialTheme.typography.bodyMedium,
                color = if (value.isBlank()) scheme.onSurfaceVariant else scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun WearInputDialog(
    title: String,
    initialValue: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    placeholder: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    maxLines: Int = 1
) {
    var text by remember(title, initialValue) { mutableStateOf(initialValue) }
    val canConfirm = text.isNotBlank()
    val confirm = { if (canConfirm) { onConfirm(text); onDismiss() } }
    AlertDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            WearTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = placeholder,
                maxLines = maxLines,
                keyboardType = keyboardType,
                onImeAction = { confirm() }
            )
        },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(
                onClick = { confirm() },
                modifier = Modifier.alpha(if (canConfirm) 1f else 0.38f)
            )
        },
        dismissButton = { AlertDialogDefaults.DismissButton(onClick = onDismiss) }
    )
}

@Composable
fun WearConfirmDialog(
    title: String,
    message: String? = null,
    confirmText: String = stringResource(R.string.common_confirm),
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = { Text(title, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                Text(
                    confirmText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(onClick = { onConfirm(); onDismiss() })
        },
        dismissButton = { AlertDialogDefaults.DismissButton(onClick = onDismiss) }
    )
}

@Composable
fun WearPage(
    title: String,
    edgeButton: (@Composable BoxScope.() -> Unit)? = null,
    content: ScalingLazyListScope.() -> Unit
) {
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    ScrollHaptics(listState)
    val body: @Composable BoxScope.(androidx.compose.foundation.layout.PaddingValues) -> Unit = { contentPadding ->
        ScalingLazyColumn(
            state = listState,
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            item(key = "__title__") {
                ListHeader { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            content()
        }
    }
    AppScaffold {
        if (edgeButton != null) ScreenScaffold(scrollState = listState, edgeButton = edgeButton, content = body)
        else ScreenScaffold(scrollState = listState, content = body)
    }
}

@Composable
fun BoxScope.BackEdgeButton(onBack: () -> Unit) {
    EdgeButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back), Modifier.size(20.dp))
    }
}

@Composable
fun WearListButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    secondary: String? = null,
    iconTint: Color? = null,
    onLongClick: (() -> Unit)? = null,
    filled: Boolean = false
) {
    val iconSlot: @Composable BoxScope.() -> Unit = {
        Icon(icon, null, Modifier.size(20.dp), tint = iconTint ?: LocalContentColor.current)
    }
    val secondarySlot: (@Composable RowScope.() -> Unit)? = secondary?.let {
        { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
    val labelSlot: @Composable RowScope.() -> Unit = { Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    if (filled) {
        Button(
            onClick = onClick, onLongClick = onLongClick, modifier = modifier.fillMaxWidth(),
            icon = iconSlot, secondaryLabel = secondarySlot, label = labelSlot
        )
    } else {
        FilledTonalButton(
            onClick = onClick, onLongClick = onLongClick, modifier = modifier.fillMaxWidth(),
            icon = iconSlot, secondaryLabel = secondarySlot, label = labelSlot
        )
    }
}
