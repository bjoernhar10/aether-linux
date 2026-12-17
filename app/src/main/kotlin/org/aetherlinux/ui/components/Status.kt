package org.aetherlinux.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.aetherlinux.R
import org.aetherlinux.compat.CheckStatus
import org.aetherlinux.ui.theme.Spacing

/** Prüfergebnis → monochromer Zustand (Form statt Farbe). */
fun CheckStatus.tone(): Tone = when (this) {
    CheckStatus.PASS -> Tone.ACTIVE
    CheckStatus.INFO -> Tone.IDLE
    CheckStatus.WARN, CheckStatus.FAIL -> Tone.ATTENTION
}

@Composable
fun StatusIcon(status: CheckStatus, modifier: Modifier = Modifier) {
    val label = stringResource(
        when (status) {
            CheckStatus.PASS -> R.string.status_pass
            CheckStatus.INFO -> R.string.status_info
            CheckStatus.WARN -> R.string.status_warn
            CheckStatus.FAIL -> R.string.status_fail
        },
    )
    Box(modifier.size(24.dp).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        StatusDot(status.tone())
    }
}

/** Karte mit Statussymbol, Titel, Text und optionalem Hinweis. */
@Composable
fun StatusCard(status: CheckStatus, title: String, body: String, modifier: Modifier = Modifier, advice: String? = null) {
    Panel(modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.l), verticalAlignment = Alignment.Top) {
            StatusIcon(status)
            Column(Modifier.padding(top = Spacing.xxs), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodyMedium)
                if (advice != null) {
                    Text(advice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
