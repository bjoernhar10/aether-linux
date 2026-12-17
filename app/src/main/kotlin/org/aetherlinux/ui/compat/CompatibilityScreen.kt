package org.aetherlinux.ui.compat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.aetherlinux.R
import org.aetherlinux.compat.CheckId
import org.aetherlinux.compat.CheckStatus
import org.aetherlinux.ui.components.StatusCard
import org.aetherlinux.ui.components.StatusIcon

@Composable
fun CompatibilityScreen(viewModel: CompatibilityViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text(stringResource(R.string.compat_title), style = MaterialTheme.typography.headlineMedium) }
        item { Text(stringResource(R.string.compat_intro), style = MaterialTheme.typography.bodyMedium) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = viewModel::runCheck, enabled = !state.running, modifier = Modifier.testTag("compat_run")) {
                    Text(stringResource(if (state.report == null) R.string.compat_run else R.string.compat_rerun))
                }
                if (state.running) CircularProgressIndicator()
            }
        }
        state.error?.let { error ->
            item { StatusCard(CheckStatus.FAIL, stringResource(R.string.status_fail), stringResource(R.string.error_prefix, error)) }
        }
        state.report?.let { report ->
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusIcon(report.overall)
                    Text(
                        stringResource(
                            when (report.overall) {
                                CheckStatus.PASS, CheckStatus.INFO -> R.string.compat_overall_pass
                                CheckStatus.WARN -> R.string.compat_overall_warn
                                CheckStatus.FAIL -> R.string.compat_overall_fail
                            },
                        ),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.testTag("compat_overall"),
                    )
                }
            }
            items(report.checks, key = { it.id }) { check ->
                StatusCard(check.status, check.id.title(), check.summary, advice = check.advice)
            }
        }
    }
}

private fun CheckId.title(): String = when (this) {
    CheckId.ANDROID_VERSION -> "Android-Version"
    CheckId.ABI -> "Prozessorarchitektur"
    CheckId.PAGE_SIZE -> "Speicherseiten"
    CheckId.MEMORY -> "Arbeitsspeicher"
    CheckId.STORAGE -> "Freier Speicher"
    CheckId.NATIVE_PACKAGING -> "Paketierung nativer Programme"
    CheckId.NATIVE_EXECUTION -> "Ausführung nativer Programme"
    CheckId.WX_POLICY -> "W^X-Richtlinie"
    CheckId.PTRACE -> "ptrace (Grundlage von PRoot)"
    CheckId.SECCOMP -> "seccomp-Filter"
    CheckId.HARDLINKS -> "Hardlinks"
    CheckId.CHILD_PROCESS_LIMIT -> "Kindprozess-Beschränkung"
    CheckId.BATTERY_OPTIMIZATION -> "Akku-Optimierung"
}
