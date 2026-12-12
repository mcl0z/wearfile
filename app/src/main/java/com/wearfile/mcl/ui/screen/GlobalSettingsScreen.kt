package com.wearfile.mcl.ui.screen

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Palette
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.i18n.AppLanguage
import com.wearfile.mcl.ui.theme.ThemeMode
import com.wearfile.mcl.ui.wear.ScrollHapticsPref

@Composable
fun GlobalSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("wearfile_prefs", Context.MODE_PRIVATE) }
    val listState = rememberScalingLazyListState()

    var themeMode by remember {
        mutableStateOf(prefs.getString("theme_mode", ThemeMode.DARK.name) ?: ThemeMode.DARK.name)
    }
    var language by remember { mutableStateOf(AppLanguage.current(context)) }
    var scrollHaptics by remember { mutableStateOf(ScrollHapticsPref.isEnabled(context)) }
    var pickTheme by remember { mutableStateOf(false) }
    var pickLang by remember { mutableStateOf(false) }

    val themeLabel = when (themeMode) {
        ThemeMode.LIGHT.name -> stringResource(R.string.settings_theme_light)
        ThemeMode.DARK.name -> stringResource(R.string.settings_theme_dark)
        else -> stringResource(R.string.settings_theme_system)
    }
    val langLabel = when (language) {
        "zh" -> "简体中文"
        "en" -> "English"
        else -> stringResource(R.string.settings_language_system)
    }
    val versionName = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
        } catch (_: Exception) { "?" }
    }

    AppScaffold {
        ScreenScaffold(
            scrollState = listState,
            edgeButton = {
                EdgeButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.edge_up), maxLines = 1)
                }
            }
        ) { contentPadding ->
            ScalingLazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item { ListHeader { Text(stringResource(R.string.common_settings)) } }
                item {
                    Button(onClick = { pickTheme = true }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Palette, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(R.string.settings_theme) + " · " + themeLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                item {
                    Button(onClick = { pickLang = true }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Language, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(R.string.settings_language) + " · " + langLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                item {
                    SwitchButton(
                        checked = scrollHaptics,
                        onCheckedChange = {
                            scrollHaptics = it
                            ScrollHapticsPref.setEnabled(context, it)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.settings_scroll_haptics), maxLines = 2) },
                        secondaryLabel = { Text(stringResource(R.string.settings_scroll_haptics_sub), maxLines = 2) }
                    )
                }
                item { ListHeader { Text(stringResource(R.string.settings_about)) } }
                item { AboutLine(stringResource(R.string.settings_version), versionName) }
                item { AboutLine(stringResource(R.string.settings_developer), "mcl0") }
                item {
                    val copied = stringResource(R.string.settings_group_copied)
                    FilledTonalButton(
                        onClick = {
                            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("group", "1095760276"))
                            android.widget.Toast.makeText(context, copied, android.widget.Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.settings_group), maxLines = 1) },
                        secondaryLabel = { Text("1095760276", maxLines = 1) }
                    )
                }
            }
        }
    }

    if (pickTheme) {
        OptionPickerDialog(title = stringResource(R.string.settings_theme), current = themeMode) {
            pickTheme = false
            it?.let { mode ->
                themeMode = mode
                prefs.edit().putString("theme_mode", mode).apply()
            }
        }
    }
    if (pickLang) {
        OptionPickerDialog(
            title = stringResource(R.string.settings_language),
            current = language,
            options = listOf(
                "system" to stringResource(R.string.settings_language_system),
                "zh" to "简体中文",
                "en" to "English"
            )
        ) {
            pickLang = false
            it?.let { lang ->
                language = lang
                AppLanguage.set(context, lang)
                (context as? Activity)?.recreate()
            }
        }
    }
}

@Composable
private fun OptionPickerDialog(
    title: String,
    current: String,
    options: List<Pair<String, String>> = emptyList(),
    onPick: (String?) -> Unit
) {
    val opts = options.ifEmpty {
        listOf(
            ThemeMode.LIGHT.name to stringResource(R.string.settings_theme_light),
            ThemeMode.DARK.name to stringResource(R.string.settings_theme_dark),
            ThemeMode.SYSTEM.name to stringResource(R.string.settings_theme_system)
        )
    }
    androidx.wear.compose.material3.AlertDialog(
        visible = true,
        onDismissRequest = { onPick(null) },
        title = { Text(title, maxLines = 1) },
        content = {
            opts.forEach { (key, label) ->
                item {
                    val isCurrent = key == current
                    if (isCurrent) {
                        Button(onClick = { onPick(key) }, modifier = Modifier.fillMaxWidth()) {
                            Text(label, maxLines = 1, modifier = Modifier.weight(1f))
                            Icon(Icons.Default.Check, stringResource(R.string.settings_current), Modifier.size(16.dp))
                        }
                    } else {
                        FilledTonalButton(onClick = { onPick(key) }, modifier = Modifier.fillMaxWidth()) {
                            Text(label, maxLines = 1)
                        }
                    }
                }
            }
        }
    )
}

@Composable
private fun AboutLine(label: String, value: String) {
    Text(
        "$label  $value",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 8.dp)
    )
}
