package org.aetherlinux.ui.instance

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.aetherlinux.R
import org.aetherlinux.compat.CheckStatus
import org.aetherlinux.instance.InstanceState
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.linux.GuestUsers
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import org.aetherlinux.runtime.linux.RuntimeSelfTest
import org.aetherlinux.ui.components.StatusCard

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InstanceScreen(viewModel: InstanceViewModel, onOpenTerminal: (Int) -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val instance = state.instance
    var confirmDelete by remember { mutableStateOf(false) }
    var addUser by remember { mutableStateOf(false) }
    var chooseShell by remember { mutableStateOf<List<GuestUser>?>(null) }
    val context = LocalContext.current

    LazyColumn(modifier, contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            TextButton(onClick = onBack) { Text("← " + stringResource(R.string.back)) }
            Text(instance?.name ?: "…", style = MaterialTheme.typography.headlineMedium)
            Text("${instance?.id} · ${instance?.state}", style = MaterialTheme.typography.bodyMedium)
        }
        state.message?.let { msg ->
            item { StatusCard(CheckStatus.INFO, msg, ""); TextButton(onClick = viewModel::dismissMessage) { Text("OK") } }
        }
        val progress = state.progress
        if (instance?.state == InstanceState.INSTALLING || (progress != null && !progress.finished)) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(progress?.phase ?: "…", style = MaterialTheme.typography.titleMedium, modifier = Modifier.fillMaxWidth())
                        val fraction = progress?.fraction
                        if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(progress?.detail.orEmpty(), style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = viewModel::cancelInstall) { Text(stringResource(R.string.cancel)) }
                    }
                }
            }
        }
        if (instance?.state == InstanceState.BROKEN || progress?.error != null) {
            item {
                StatusCard(CheckStatus.FAIL, "Installation unvollständig", instance?.lastError ?: progress?.error.orEmpty())
                Button(onClick = viewModel::retryInstall) { Text(stringResource(R.string.instance_retry)) }
            }
        }
        if (instance?.state == InstanceState.READY) {
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { viewModel.openTerminal(GuestUser.ROOT, "root")?.let(onOpenTerminal) }) {
                        Text(stringResource(R.string.instance_terminal_root))
                    }
                    state.users.forEach { user ->
                        Button(onClick = { viewModel.openTerminal(user, user.name)?.let(onOpenTerminal) }) {
                            Text(stringResource(R.string.instance_terminal_user, user.name))
                        }
                    }
                    OutlinedButton(onClick = { viewModel.upgrade()?.let(onOpenTerminal) }) { Text(stringResource(R.string.instance_upgrade)) }
                    OutlinedButton(onClick = { viewModel.installTerminalTools()?.let(onOpenTerminal) }) { Text(stringResource(R.string.instance_terminal_tools)) }
                    OutlinedButton(onClick = { viewModel.installDevTools()?.let(onOpenTerminal) }) { Text(stringResource(R.string.instance_devtools)) }
                    OutlinedButton(onClick = { chooseShell = viewModel.shellUsers() }) { Text(stringResource(R.string.instance_default_shell)) }
                    OutlinedButton(onClick = { addUser = true }) { Text(stringResource(R.string.instance_add_user)) }
                    OutlinedButton(onClick = viewModel::runSelfTest, enabled = !state.selfTestRunning) { Text(stringResource(R.string.instance_selftest)) }
                }
            }
            item { StatusCard(CheckStatus.INFO, "Grenzen von PRoot", stringResource(R.string.instance_limits)) }
        }
        if (state.selfTest.isNotEmpty() || state.selfTestRunning) {
            item {
                Text(stringResource(R.string.instance_selftest), style = MaterialTheme.typography.titleMedium)
                if (state.selfTestRunning) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            items(state.selfTest) { r ->
                StatusCard(
                    if (r.outcome == RuntimeSelfTest.Outcome.PASS) CheckStatus.PASS else CheckStatus.FAIL,
                    r.check.title,
                    r.output.lines().take(8).joinToString("\n"),
                )
            }
            if (!state.selfTestRunning) item {
                OutlinedButton(onClick = {
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, viewModel.selfTestReport()), null))
                }) { Text("Bericht teilen") }
            }
        }
        if (progress != null && progress.log.isNotEmpty()) {
            item {
                Text("Protokoll", style = MaterialTheme.typography.titleMedium)
                SelectionContainer {
                    Text(progress.log.takeLast(60).joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item { OutlinedButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.instance_delete)) } }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.instance_delete)) },
            text = { Text(stringResource(R.string.instance_delete_confirm)) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; viewModel.delete(onBack) }) { Text(stringResource(R.string.instance_delete)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    chooseShell?.let { users ->
        AlertDialog(
            onDismissRequest = { chooseShell = null },
            confirmButton = { TextButton(onClick = { chooseShell = null }) { Text(stringResource(R.string.cancel)) } },
            title = { Text(stringResource(R.string.instance_default_shell_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.instance_default_shell_text), style = MaterialTheme.typography.bodySmall)
                    users.forEach { user ->
                        val current = GuestUsers.LoginShell.of(user.shell)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(user.name, modifier = Modifier.padding(end = 8.dp))
                            GuestUsers.LoginShell.entries.forEach { shell ->
                                FilterChip(
                                    selected = shell == current,
                                    onClick = {
                                        chooseShell = null
                                        if (shell != current) viewModel.changeShell(user, shell)?.let(onOpenTerminal)
                                    },
                                    label = { Text(shell.title) },
                                )
                            }
                        }
                    }
                }
            },
        )
    }

    if (addUser) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addUser = false },
            title = { Text(stringResource(R.string.instance_add_user)) },
            text = { OutlinedTextField(name, { name = it.lowercase().trim() }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { addUser = false; viewModel.addUser(name) }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { addUser = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
