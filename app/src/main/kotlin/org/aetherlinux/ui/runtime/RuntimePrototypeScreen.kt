package org.aetherlinux.ui.runtime

import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import org.aetherlinux.ui.components.AetherCard
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.aetherlinux.R
import org.aetherlinux.compat.CheckStatus
import org.aetherlinux.ui.components.StatusCard

@Composable
fun RuntimePrototypeScreen(viewModel: RuntimePrototypeViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val shareTitle = stringResource(R.string.runtime_share_title)
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text(stringResource(R.string.runtime_title), style = MaterialTheme.typography.headlineMedium) }
        item { Text(stringResource(R.string.runtime_intro), style = MaterialTheme.typography.bodyMedium) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = viewModel::execute, enabled = !state.running, modifier = Modifier.testTag("runtime_run")) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                    Text(stringResource(R.string.runtime_run), Modifier.padding(start = 8.dp))
                }
                val run = state.run
                if (run != null) {
                    OutlinedButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, shareTitle)
                            putExtra(Intent.EXTRA_TEXT, run.toShareText())
                        }
                        context.startActivity(Intent.createChooser(send, shareTitle))
                    }) {
                        Icon(Icons.Filled.Share, contentDescription = null)
                        Text(stringResource(R.string.runtime_share), Modifier.padding(start = 8.dp))
                    }
                }
                if (state.running) CircularProgressIndicator()
            }
        }
        state.error?.let { error ->
            item { StatusCard(CheckStatus.FAIL, stringResource(R.string.status_fail), stringResource(R.string.error_prefix, error)) }
        }
        state.run?.let { run ->
            item {
                StatusCard(
                    if (run.packaging.passed) CheckStatus.PASS else CheckStatus.FAIL,
                    stringResource(R.string.runtime_packaging),
                    run.packaging.checks.joinToString("\n") { "${if (it.passed) "✓" else "✗"} ${it.id}: ${it.detail}" },
                )
            }
            item {
                val noop = run.noopExecution
                StatusCard(
                    if (run.executionWorks) CheckStatus.PASS else CheckStatus.FAIL,
                    stringResource(R.string.runtime_execution),
                    when {
                        noop == null -> stringResource(R.string.runtime_not_started)
                        noop.launchError != null -> noop.launchError!!
                        else -> "execve aus nativeLibraryDir: Exit-Code ${noop.exitCode}, ${noop.durationMillis} ms" +
                            (run.probeExecution?.let { "\nMesslauf: Exit-Code ${it.exitCode}, ${it.durationMillis} ms" } ?: "")
                    },
                )
            }
            run.probeExecution?.let { result ->
                item {
                    AetherCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.runtime_output), style = MaterialTheme.typography.titleSmall)
                            SelectionContainer {
                                Text(
                                    (result.stdout + result.stderr.map { "stderr: $it" }).joinToString("\n"),
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.horizontalScroll(rememberScrollState()).testTag("runtime_output"),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
