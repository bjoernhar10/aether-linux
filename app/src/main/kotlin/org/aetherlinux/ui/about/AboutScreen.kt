package org.aetherlinux.ui.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.aetherlinux.R

@Composable
fun AboutScreen(versionName: String, modifier: Modifier = Modifier) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.about_title), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.about_version, versionName), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.about_body), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.about_phase), style = MaterialTheme.typography.bodyMedium)
    }
}
