package com.wearfile.mcl.ui.screen

import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.wearfile.mcl.R
import com.wearfile.mcl.remote.HostStore
import com.wearfile.mcl.remote.RemoteHost
import com.wearfile.mcl.ui.wear.BackEdgeButton
import com.wearfile.mcl.ui.wear.WearInputDialog
import com.wearfile.mcl.ui.wear.WearListButton
import com.wearfile.mcl.ui.wear.WearPage
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material.icons.filled.Folder
import java.io.File

private enum class Field { NAME, HOST, PORT, USER, PASSWORD, KEYFILE, PASSPHRASE }

@Composable
fun RemoteHostEditScreen(hostId: String?, onDone: () -> Unit) {
    val context = LocalContext.current
    val existing = remember { hostId?.let { HostStore.get(context, it) } }

    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var host by remember { mutableStateOf(existing?.host.orEmpty()) }
    var port by remember { mutableStateOf((existing?.port ?: 22).toString()) }
    var user by remember { mutableStateOf(existing?.username.orEmpty()) }
    var useKey by remember { mutableStateOf(existing?.useKey ?: false) }
    var password by remember { mutableStateOf(if (existing?.useKey == false) existing.secret else "") }
    var keyContent by remember { mutableStateOf(if (existing?.useKey == true) existing.secret else "") }
    var keyPath by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf(existing?.passphrase.orEmpty()) }
    var editing by remember { mutableStateOf<Field?>(null) }

    fun toast(res: Int) = Toast.makeText(context, context.getString(res), Toast.LENGTH_SHORT).show()

    WearPage(
        title = stringResource(if (existing == null) R.string.ssh_new_host else R.string.ssh_edit_host),
        edgeButton = { BackEdgeButton(onDone) }
    ) {
        item { WearListButton(Icons.Default.Edit, stringResource(R.string.ssh_f_name), { editing = Field.NAME }, secondary = name.ifBlank { "—" }) }
        item { WearListButton(Icons.Default.Dns, stringResource(R.string.ssh_f_host), { editing = Field.HOST }, secondary = host.ifBlank { "—" }) }
        item { WearListButton(Icons.Default.SettingsEthernet, stringResource(R.string.ssh_f_port), { editing = Field.PORT }, secondary = port) }
        item { WearListButton(Icons.Default.Person, stringResource(R.string.ssh_f_user), { editing = Field.USER }, secondary = user.ifBlank { "—" }) }
        item {
            WearListButton(
                Icons.Default.Key, stringResource(R.string.ssh_f_auth), { useKey = !useKey },
                secondary = stringResource(if (useKey) R.string.ssh_auth_key else R.string.ssh_auth_password)
            )
        }
        if (!useKey) {
            item {
                WearListButton(
                    Icons.Default.Lock, stringResource(R.string.ssh_f_password), { editing = Field.PASSWORD },
                    secondary = if (password.isEmpty()) "—" else "••••••"
                )
            }
        } else {
            item {
                WearListButton(
                    Icons.Default.Folder, stringResource(R.string.ssh_f_keyfile), { editing = Field.KEYFILE },
                    secondary = keyPath.ifBlank { if (keyContent.isNotEmpty()) stringResource(R.string.ssh_key_saved) else "—" }
                )
            }
            item {
                WearListButton(
                    Icons.Default.Lock, stringResource(R.string.ssh_f_passphrase), { editing = Field.PASSPHRASE },
                    secondary = if (passphrase.isEmpty()) "—" else "••••••"
                )
            }
        }
        item {
            WearListButton(
                Icons.Default.Check, stringResource(R.string.ssh_save),
                onClick = onClick@{
                    val p = port.trim().toIntOrNull()
                    if (host.isBlank() || user.isBlank()) return@onClick
                    if (p == null || p !in 1..65535) { toast(R.string.ssh_bad_port); return@onClick }
                    var secret = if (useKey) keyContent else password
                    if (useKey && keyPath.isNotBlank()) {
                        secret = runCatching {
                            val f = File(keyPath.trim())
                            require(f.isFile && f.length() in 1..64 * 1024)
                            f.readText()
                        }.getOrNull() ?: run { toast(R.string.ssh_key_unreadable); return@onClick }
                    }
                    HostStore.save(
                        context,
                        RemoteHost(
                            id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                            name = name.trim(), host = host.trim(), port = p, username = user.trim(),
                            useKey = useKey, secret = secret, passphrase = if (useKey) passphrase else ""
                        )
                    )
                    onDone()
                },
                filled = true
            )
        }
    }

    editing?.let { f ->
        val (title, initial, kb) = when (f) {
            Field.NAME -> Triple(R.string.ssh_f_name, name, KeyboardType.Text)
            Field.HOST -> Triple(R.string.ssh_f_host, host, KeyboardType.Uri)
            Field.PORT -> Triple(R.string.ssh_f_port, port, KeyboardType.Number)
            Field.USER -> Triple(R.string.ssh_f_user, user, KeyboardType.Text)
            Field.PASSWORD -> Triple(R.string.ssh_f_password, password, KeyboardType.Password)
            Field.KEYFILE -> Triple(R.string.ssh_f_keyfile, keyPath, KeyboardType.Uri)
            Field.PASSPHRASE -> Triple(R.string.ssh_f_passphrase, passphrase, KeyboardType.Password)
        }
        WearInputDialog(
            title = stringResource(title),
            initialValue = initial,
            keyboardType = kb,
            onConfirm = { v ->
                when (f) {
                    Field.NAME -> name = v
                    Field.HOST -> host = v.trim()
                    Field.PORT -> port = v.trim()
                    Field.USER -> user = v.trim()
                    Field.PASSWORD -> password = v
                    Field.KEYFILE -> keyPath = v.trim()
                    Field.PASSPHRASE -> passphrase = v
                }
            },
            onDismiss = { editing = null }
        )
    }
}
