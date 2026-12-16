package org.aetherlinux.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.aetherlinux.R
import org.aetherlinux.compat.CheckStatus

@Composable
fun StatusIcon(status: CheckStatus, modifier: Modifier = Modifier) {
    val (icon, tint, label) = when (status) {
        CheckStatus.PASS -> Triple(Icons.Filled.CheckCircle, Color(0xFF16A34A), R.string.status_pass)
        CheckStatus.INFO -> Triple(Icons.Filled.Info, MaterialTheme.colorScheme.primary, R.string.status_info)
        CheckStatus.WARN -> Triple(Icons.Filled.Warning, Color(0xFFD97706), R.string.status_warn)
        CheckStatus.FAIL -> Triple(Icons.Filled.Close, MaterialTheme.colorScheme.error, R.string.status_fail)
    }
    Icon(icon, contentDescription = stringResource(label), tint = tint, modifier = modifier.size(24.dp))
}

/** Karte mit Statussymbol, Titel, Text und optionalem Hinweis. */
@Composable
fun StatusCard(status: CheckStatus, title: String, body: String, advice: String? = null) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.Top,
        ) {
            StatusIcon(status)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodyMedium)
                if (advice != null) {
                    Text(advice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
