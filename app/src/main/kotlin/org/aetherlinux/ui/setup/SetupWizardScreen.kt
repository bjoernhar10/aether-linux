package org.aetherlinux.ui.setup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.aetherlinux.compat.CheckStatus
import org.aetherlinux.compat.CompatibilityReport
import org.aetherlinux.compat.DeviceFacts
import org.aetherlinux.linux.SetupState
import org.aetherlinux.runtime.linux.setup.InstallProfile
import org.aetherlinux.runtime.linux.setup.ProfileSizes
import org.aetherlinux.runtime.linux.setup.SetupRecord
import org.aetherlinux.runtime.linux.setup.SetupStage
import org.aetherlinux.runtime.linux.setup.SetupStatus
import org.aetherlinux.ui.components.InlineMessage
import org.aetherlinux.ui.components.KeyValue
import org.aetherlinux.ui.components.Meter
import org.aetherlinux.ui.components.Panel
import org.aetherlinux.ui.components.SectionLabel
import org.aetherlinux.ui.components.StatusCard
import org.aetherlinux.ui.components.StatusChip
import org.aetherlinux.ui.components.StatusDot
import org.aetherlinux.ui.components.Tone
import org.aetherlinux.ui.components.interactive
import org.aetherlinux.ui.theme.AetherPalette
import org.aetherlinux.ui.theme.AetherPreview
import org.aetherlinux.ui.theme.AetherText
import org.aetherlinux.ui.theme.Spacing

/** Aktionen des Assistenten (zustandslos testbar). */
data class SetupWizardActions(
    val onNext: () -> Unit = {},
    val onBack: () -> Unit = {},
    val onGoTo: (WizardStep) -> Unit = {},
    val onRunChecks: () -> Unit = {},
    val onSelectProfile: (InstallProfile) -> Unit = {},
    val onInstanceName: (String) -> Unit = {},
    val onCreateUser: (Boolean) -> Unit = {},
    val onUserName: (String) -> Unit = {},
    val onCancel: () -> Unit = {},
    val onResume: () -> Unit = {},
    val onReset: () -> Unit = {},
    val onClose: () -> Unit = {},
    /** Nach erfolgreicher Installation: Instanz öffnen. */
    val onFinished: (String) -> Unit = {},
)

@Composable
fun SetupWizardScreen(viewModel: SetupWizardViewModel, onClose: () -> Unit, onFinished: (String) -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { if (state.report == null && state.instanceId == null) viewModel.runChecks() }
    SetupWizardContent(
        state,
        SetupWizardActions(
            onNext = viewModel::next,
            onBack = viewModel::back,
            onGoTo = viewModel::goTo,
            onRunChecks = viewModel::runChecks,
            onSelectProfile = viewModel::selectProfile,
            onInstanceName = viewModel::setInstanceName,
            onCreateUser = viewModel::setCreateUser,
            onUserName = viewModel::setUserName,
            onCancel = viewModel::cancelInstall,
            onResume = viewModel::resumeInstall,
            onReset = viewModel::resetInstall,
            onClose = onClose,
            onFinished = onFinished,
        ),
        modifier,
        logPath = viewModel.logFile()?.path,
    )
}

/**
 * Bildschirm des Assistenten: auf breiten Fenstern eine Schrittliste links,
 * sonst Schrittzähler mit Balken oben. Schritte 9–15 folgen der laufenden
 * Installation und sind nicht manuell wählbar.
 */
@Composable
fun SetupWizardContent(state: SetupWizardUiState, actions: SetupWizardActions, modifier: Modifier = Modifier, logPath: String? = null) {
    val step = state.installStep ?: state.step
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
        val wide = maxWidth >= 840.dp
        Row(Modifier.fillMaxSize()) {
            if (wide) {
                StepList(step, state, actions.onGoTo, Modifier.width(300.dp).fillMaxHeight())
                androidx.compose.material3.VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                WizardHeader(step, state, wide, actions.onClose)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        Modifier
                            .widthIn(max = 820.dp)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = if (wide) Spacing.xxl else Spacing.l, vertical = Spacing.l),
                        verticalArrangement = Arrangement.spacedBy(Spacing.l),
                    ) {
                        when {
                            step == WizardStep.WELCOME -> WelcomeStep()
                            step.checkIds.isNotEmpty() && step != WizardStep.STORAGE -> CheckStep(step, state, actions.onRunChecks)
                            step == WizardStep.STORAGE -> StorageStep(state)
                            step == WizardStep.PROFILE -> ProfileStep(state, actions.onSelectProfile)
                            step == WizardStep.USER -> UserStep(state, actions)
                            else -> InstallStep(step, state, logPath)
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ActionBar(step, state, actions, onReset = { confirmReset = true }, compact = !wide)
            }
        }
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Installation zurücksetzen?") },
            text = {
                Text(
                    "Löscht das RootFS, teilweise heruntergeladene Daten, den gespeicherten Installationsstand und das " +
                        "Protokoll dieser Instanz. Danach beginnt der Assistent wieder bei der Profilauswahl. " +
                        "Das lässt sich nicht rückgängig machen.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    actions.onReset()
                }) { Text("Zurücksetzen") }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Abbrechen") } },
        )
    }
}

// ---------------------------------------------------------------- Rahmen

@Composable
private fun WizardHeader(step: WizardStep, state: SetupWizardUiState, wide: Boolean, onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = if (wide) Spacing.xxl else Spacing.l, vertical = Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("SCHRITT ${step.number} VON ${WizardStep.COUNT}", style = AetherText.Overline, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            TextButton(onClick = onClose) { Text(if (state.installRunning) "Im Hintergrund fortsetzen" else "Schließen") }
        }
        Text(step.title, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
        if (!wide) Meter(step.number.toFloat() / WizardStep.COUNT)
    }
}

@Composable
private fun StepList(current: WizardStep, state: SetupWizardUiState, onGoTo: (WizardStep) -> Unit, modifier: Modifier) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(vertical = Spacing.l, horizontal = Spacing.m),
        verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
    ) {
        Text("Arch Linux einrichten", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s))
        val groups = listOf("Prüfen" to WizardStep.WELCOME..WizardStep.STORAGE, "Auswählen" to WizardStep.PROFILE..WizardStep.USER, "Installieren" to WizardStep.DOWNLOAD..WizardStep.FINISH)
        for ((label, range) in groups) {
            SectionLabel(label, Modifier.padding(horizontal = Spacing.m))
            for (step in WizardStep.entries.filter { it in range }) {
                val status = stepStatus(step, current, state)
                val clickable = !step.isInstallStep && !current.isInstallStep && step.ordinal < current.ordinal
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp)
                        .let { m ->
                            if (clickable) m.interactive(MaterialTheme.shapes.medium, onClick = { onGoTo(step) }) else m
                        }
                        .semantics { stateDescription = status.label; if (step == current) selected = true }
                        .padding(horizontal = Spacing.m),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.m),
                ) {
                    Text("%02d".format(step.number), style = AetherText.MonoSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        step.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (step == current) MaterialTheme.colorScheme.onSurface else if (status == StepStatus.PENDING) AetherPalette.TextTertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    StatusDot(status.tone, size = 8.dp)
                }
            }
        }
    }
}

private enum class StepStatus(val label: String, val tone: Tone) {
    DONE("erledigt", Tone.ACTIVE),
    CURRENT("aktuell", Tone.BUSY),
    FAILED("fehlgeschlagen", Tone.ATTENTION),
    PENDING("ausstehend", Tone.IDLE),
}

private fun stepStatus(step: WizardStep, current: WizardStep, state: SetupWizardUiState): StepStatus {
    val record = state.setup?.record
    val stage = step.stage
    if (stage != null && record != null) {
        return when {
            stage in record.completedStages -> StepStatus.DONE
            record.status != SetupStatus.RUNNING && state.setup.running.not() && record.failedStage == stage -> StepStatus.FAILED
            step == current -> StepStatus.CURRENT
            else -> StepStatus.PENDING
        }
    }
    return when {
        step == current -> StepStatus.CURRENT
        step.ordinal < current.ordinal -> StepStatus.DONE
        else -> StepStatus.PENDING
    }
}

@Composable
private fun ActionBar(step: WizardStep, state: SetupWizardUiState, actions: SetupWizardActions, onReset: () -> Unit, compact: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = if (compact) Spacing.l else Spacing.xxl, vertical = Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        if (!step.isInstallStep) {
            OutlinedButton(onClick = actions.onBack, enabled = step != WizardStep.WELCOME) { Text("Zurück") }
            // Eingabefehler stehen am Feld; die Leiste nennt nur den Grund für die Sperre.
            val blocker = (if (step == WizardStep.USER && state.blocker != null) "Bitte die Eingaben prüfen." else state.blocker) ?: state.startError
            Text(
                blocker.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Button(onClick = actions.onNext, enabled = state.blocker == null && !state.starting) {
                Text(if (step == WizardStep.USER) "Installation starten" else "Weiter")
            }
        } else {
            val record = state.setup?.record
            Spacer(Modifier.weight(1f))
            when {
                state.installComplete -> Button(onClick = { state.instanceId?.let(actions.onFinished) }) { Text("Fertig") }
                state.installRunning -> OutlinedButton(onClick = actions.onCancel) { Text("Abbrechen") }
                record != null && state.installResumable -> {
                    OutlinedButton(onClick = onReset) { Text("Zurücksetzen") }
                    Button(onClick = actions.onResume) { Text(record.status.resumeLabel()) }
                }
                else -> OutlinedButton(onClick = actions.onCancel, enabled = false) { Text("Abbrechen") }
            }
        }
    }
}

// ---------------------------------------------------------------- Schritte 1–8

@Composable
private fun WelcomeStep() {
    Text(
        "Der Assistent richtet Arch Linux ARM in dieser App ein – ohne Root, ohne ADB und ohne Terminal-Befehle. " +
            "Er prüft zuerst, ob dieses Gerät geeignet ist, und installiert dann das gewählte Profil.",
        style = MaterialTheme.typography.bodyLarge,
    )
    Panel(Modifier.fillMaxWidth()) {
        SectionLabel("Ablauf")
        Bullet("Gerät, Android-Version, CPU, PRoot und Speicher prüfen")
        Bullet("Profil und Linux-Benutzer wählen")
        Bullet("Offizielles RootFS per HTTPS laden und die OpenPGP-Signatur von Arch Linux ARM prüfen")
        Bullet("Entpacken, pacman einrichten, Pakete installieren, die Umgebung tatsächlich testen")
    }
    Panel(Modifier.fillMaxWidth()) {
        SectionLabel("Gut zu wissen")
        Bullet("Linux läuft unter PRoot als normale App: kein systemd, kein Docker, keine Kernelmodule.")
        Bullet("Daten kommen nur von den offiziellen Spiegeln von archlinuxarm.org. Keine Telemetrie.")
        Bullet("Eine unterbrochene Installation lässt sich später fortsetzen; sie gilt erst nach bestandener Prüfung als fertig.")
        Bullet("Je nach Profil und Verbindung dauert die Installation zwischen einigen Minuten und über einer Stunde.")
    }
}

@Composable
private fun Bullet(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 7.dp).size(5.dp).border(1.dp, MaterialTheme.colorScheme.onSurfaceVariant, CircleShape))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun CheckStep(step: WizardStep, state: SetupWizardUiState, onRetry: () -> Unit) {
    Text(
        when (step) {
            WizardStep.DEVICE -> "Arbeitsspeicher, Speicherseitengröße und Hintergrundbeschränkungen dieses Geräts."
            WizardStep.ANDROID -> "Aether Linux benötigt Android 10 oder neuer; geprüft wird die tatsächlich laufende Version."
            WizardStep.CPU -> "Arch Linux ARM wird für 64-Bit-ARM (aarch64) installiert. Andere Architekturen werden nicht emuliert."
            else -> "Ein echter Testlauf nativer Programme aus der App: Ausführung, ptrace, seccomp, Speicherschutz und Hardlinks."
        },
        style = MaterialTheme.typography.bodyLarge,
    )
    val facts = state.report?.facts
    if (facts != null) FactsPanel(step, facts)
    when {
        state.checking && state.report == null -> InlineMessage("Prüfung läuft …", tone = Tone.BUSY)
        state.checkError != null -> InlineMessage(state.checkError, action = { TextButton(onClick = onRetry) { Text("Erneut prüfen") } })
    }
    state.checksFor(step).forEach { c -> StatusCard(c.status, c.summary, statusText(c.status), advice = c.advice) }
    if (state.report != null) {
        TextButton(onClick = onRetry, enabled = !state.checking) { Text(if (state.checking) "Prüfung läuft …" else "Erneut prüfen") }
    }
}

private fun statusText(status: CheckStatus) = when (status) {
    CheckStatus.PASS -> "Erfüllt"
    CheckStatus.INFO -> "Hinweis"
    CheckStatus.WARN -> "Eingeschränkt – Installation möglich"
    CheckStatus.FAIL -> "Nicht erfüllt – Installation nicht möglich"
}

@Composable
private fun FactsPanel(step: WizardStep, facts: DeviceFacts) {
    Panel(Modifier.fillMaxWidth()) {
        when (step) {
            WizardStep.DEVICE -> {
                KeyValue("Gerät", "${facts.manufacturer} ${facts.model}")
                facts.totalRamBytes?.let { KeyValue("Arbeitsspeicher", formatBytes(it), mono = true) }
                facts.pageSizeBytes?.let { KeyValue("Seitengröße", "${it / 1024} KiB", mono = true) }
            }
            WizardStep.ANDROID -> KeyValue("Android", "${facts.release} (API ${facts.sdkInt})", mono = true)
            WizardStep.CPU -> KeyValue("ABIs", facts.supportedAbis.joinToString(", "), mono = true)
            else -> KeyValue("Gerät", "${facts.manufacturer} ${facts.model} · Android ${facts.release}")
        }
    }
}

@Composable
private fun StorageStep(state: SetupWizardUiState) {
    Text(
        "Benötigt wird Platz für das Archiv, das entpackte System und die Pakete des Profils. Der Bedarf wird aus den " +
            "Paketdatenbanken von Arch Linux ARM berechnet und nach der pacman-Einrichtung im Gast noch einmal genau gemessen.",
        style = MaterialTheme.typography.bodyLarge,
    )
    Panel(Modifier.fillMaxWidth()) {
        SectionLabel("Frei im App-Speicher")
        Text(state.freeBytes?.let(::formatBytes) ?: "wird ermittelt …", style = AetherText.Metric)
    }
    Panel(Modifier.fillMaxWidth()) {
        SectionLabel("Bedarf je Profil")
        InstallProfile.entries.forEach { p ->
            val e = state.estimate(p)
            val fits = state.fits(p)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                StatusDot(if (fits == false) Tone.ATTENTION else if (fits == true) Tone.ACTIVE else Tone.IDLE)
                Text(p.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(e?.let { formatBytes(it.requiredFreeBytes) } ?: "–", style = AetherText.Mono)
                Text(if (fits == false) "zu wenig" else if (fits == true) "passt" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(64.dp))
            }
        }
        state.sizes?.let { Text("Stand der Paketdaten: ${it.generated}. Enthält 512 MiB Reserve.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    state.checksFor(WizardStep.STORAGE).forEach { c -> StatusCard(c.status, c.summary, statusText(c.status), advice = c.advice) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileStep(state: SetupWizardUiState, onSelect: (InstallProfile) -> Unit) {
    Text("Jedes Profil enthält alle Bestandteile des vorherigen. Weitere Pakete lassen sich später mit pacman installieren.", style = MaterialTheme.typography.bodyLarge)
    InstallProfile.entries.forEach { p ->
        val selected = p == state.profile
        val fits = state.fits(p)
        val e = state.estimate(p)
        Surface(
            onClick = { onSelect(p) },
            enabled = fits != false,
            shape = MaterialTheme.shapes.large,
            color = if (selected) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth().semantics {
                role = Role.RadioButton
                this.selected = selected
                contentDescription = "Profil ${p.title}"
            },
        ) {
            Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    RadioMark(selected)
                    Text(p.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (fits == false) StatusChip(Tone.ATTENTION, "Zu wenig Speicher")
                }
                Text(p.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    p.components.forEach { c ->
                        Text(
                            c,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small).padding(horizontal = Spacing.s, vertical = Spacing.xxs),
                        )
                    }
                }
                if (e != null) {
                    Text(
                        "Download ${formatBytes(e.downloadBytes)} · belegt danach ${formatBytes(e.installedBytes)} · benötigt frei ${formatBytes(e.requiredFreeBytes)} · " +
                            "${e.additionalPackages} zusätzliche Pakete",
                        style = AetherText.MonoSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (selected && p.limitations.isNotEmpty()) {
                    p.limitations.forEach { Bullet(it) }
                }
            }
        }
    }
    state.sizes?.let {
        Text(
            "Schätzung aus den Paketdatenbanken vom ${it.generated} (Download komprimiert, Belegung inklusive Dateisystem-Zuschlag und pacman-Cache).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RadioMark(selected: Boolean) {
    Box(Modifier.size(20.dp).border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape), contentAlignment = Alignment.Center) {
        if (selected) Surface(Modifier.size(10.dp), shape = CircleShape, color = MaterialTheme.colorScheme.onSurface) {}
    }
}

@Composable
private fun UserStep(state: SetupWizardUiState, actions: SetupWizardActions) {
    Text(
        "Linux-Benutzer sind unter PRoot eine Darstellung: Alle Prozesse laufen unter der Android-Kennung dieser App. " +
            "Ein normaler Benutzer ist trotzdem sinnvoll, z. B. für makepkg und eigene Einstellungen. sudo gibt es nicht; " +
            "Verwaltungsaufgaben laufen in einer Root-Sitzung.",
        style = MaterialTheme.typography.bodyLarge,
    )
    OutlinedTextField(
        state.instanceName,
        actions.onInstanceName,
        label = { Text("Name der Instanz") },
        singleLine = true,
        isError = state.nameError != null,
        supportingText = state.nameError?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
        Column(Modifier.weight(1f)) {
            Text("Normalen Benutzer anlegen", style = MaterialTheme.typography.titleSmall)
            Text("Mitglied der Gruppe wheel, Login-Shell Bash.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(state.createUser, actions.onCreateUser, modifier = Modifier.semantics { contentDescription = "Normalen Benutzer anlegen" })
    }
    if (state.createUser) {
        OutlinedTextField(
            state.userName,
            actions.onUserName,
            label = { Text("Benutzername") },
            singleLine = true,
            isError = state.userName.isNotEmpty() && state.userNameError != null,
            supportingText = { Text(state.userNameError?.takeIf { state.userName.isNotEmpty() } ?: "Kleinbuchstaben, z. B. „alex“") },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
            textStyle = AetherText.Mono,
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        InlineMessage("Es wird nur root verwendet.", tone = Tone.IDLE)
    }
    Panel(Modifier.fillMaxWidth()) {
        SectionLabel("Zusammenfassung")
        KeyValue("Profil", state.profile.title)
        state.estimate(state.profile)?.let {
            KeyValue("Download", formatBytes(it.downloadBytes), mono = true)
            KeyValue("Belegt danach", formatBytes(it.installedBytes), mono = true)
        }
        KeyValue("Benutzer", if (state.createUser) state.userName.ifEmpty { "–" } else "nur root", mono = true)
    }
}

// ---------------------------------------------------------------- Schritte 9–15

@Composable
private fun InstallStep(step: WizardStep, state: SetupWizardUiState, logPath: String?) {
    val setup = state.setup
    if (setup == null) {
        InlineMessage(if (state.starting) "Installation wird vorbereitet …" else "Keine Installation aktiv.", tone = Tone.BUSY)
        return
    }
    val record = setup.record
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Text("${(setup.overallFraction * 100).toInt()} %", style = AetherText.Metric, modifier = Modifier.semantics { contentDescription = "Gesamtfortschritt ${(setup.overallFraction * 100).toInt()} Prozent" })
            Text("${record.profile.title} · Versuch ${record.attempts.coerceAtLeast(1)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).padding(bottom = Spacing.xs))
            StatusChip(statusTone(state), statusLabel(state))
        }
        Meter(setup.overallFraction)
    }
    if (!state.installComplete) CurrentStage(step, setup, state.installRunning)
    when {
        state.installComplete -> CompletedSummary(record)
        record.status == SetupStatus.FAILED && !setup.running -> InlineMessage(
            "Fehlgeschlagen bei „${record.failedStage?.title ?: "?"}“${record.failedStep?.let { " ($it)" } ?: ""}: ${record.error.orEmpty()}",
        )
        record.status == SetupStatus.CANCELLED && !setup.running -> InlineMessage("Abgebrochen. Bereits Erledigtes bleibt erhalten; „Fortsetzen“ macht dort weiter.", tone = Tone.IDLE)
        record.status == SetupStatus.INTERRUPTED && !setup.running -> InlineMessage("Die App wurde während der Installation beendet. „Fortsetzen“ macht beim letzten gesicherten Schritt weiter.", tone = Tone.IDLE)
    }
    StageList(setup)
    if (setup.verification.isNotEmpty()) {
        Panel(Modifier.fillMaxWidth()) {
            SectionLabel("Überprüfung der Linux-Umgebung")
            setup.verification.forEach { v ->
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.Top) {
                    Box(Modifier.padding(top = 5.dp)) { StatusDot(if (v.passed) Tone.ACTIVE else Tone.ATTENTION) }
                    Column(Modifier.weight(1f)) {
                        Text(v.title + if (v.passed) "" else " – fehlgeschlagen", style = MaterialTheme.typography.bodyMedium)
                        Text(v.output.lines().take(3).joinToString(" · "), style = AetherText.MonoSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
    LogPanel(setup.log, logPath)
}

private fun statusTone(state: SetupWizardUiState) = when {
    state.installComplete -> Tone.ACTIVE
    state.installRunning -> Tone.BUSY
    else -> Tone.ATTENTION
}

private fun statusLabel(state: SetupWizardUiState) = when {
    state.installComplete -> "Abgeschlossen"
    state.installRunning -> "Läuft"
    state.setup?.record?.status == SetupStatus.CANCELLED -> "Abgebrochen"
    state.setup?.record?.status == SetupStatus.INTERRUPTED -> "Unterbrochen"
    else -> "Fehlgeschlagen"
}

@Composable
private fun CurrentStage(step: WizardStep, setup: SetupState, running: Boolean) {
    Panel(Modifier.fillMaxWidth()) {
        SectionLabel("Aktuell")
        Text(step.title, style = MaterialTheme.typography.titleMedium)
        val fraction = setup.stageFraction
        if (running) {
            if (fraction != null) Meter(fraction) else Text("Fortschritt unbestimmt …", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (setup.detail.isNotEmpty()) Text(setup.detail, style = AetherText.MonoSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        setup.transfer?.takeIf { running && step == WizardStep.DOWNLOAD }?.let { t ->
            val parts = buildList {
                add(formatBytes(t.bytesDone) + (t.bytesTotal?.let { " / " + formatBytes(it) } ?: ""))
                t.bytesPerSecond?.let { add(formatBytes(it) + "/s") }
                t.remainingSeconds?.let { add("noch " + formatDuration(it)) }
            }
            Text(parts.joinToString(" · "), style = AetherText.Mono, modifier = Modifier.semantics { contentDescription = "Download " + parts.joinToString(", ") })
        }
    }
}

@Composable
private fun StageList(setup: SetupState) {
    val record = setup.record
    Panel(Modifier.fillMaxWidth()) {
        SectionLabel("Installationsschritte")
        SetupStage.entries.forEach { stage ->
            val step = WizardStep.of(stage)
            val (tone, label) = when {
                stage in record.completedStages -> Tone.ACTIVE to "erledigt"
                setup.running && setup.stage == stage -> Tone.BUSY to "läuft"
                !setup.running && record.failedStage == stage && record.status != SetupStatus.COMPLETED -> Tone.ATTENTION to when (record.status) {
                    SetupStatus.FAILED -> "fehlgeschlagen"
                    SetupStatus.CANCELLED -> "abgebrochen"
                    else -> "unterbrochen"
                }
                else -> Tone.IDLE to "ausstehend"
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m), modifier = Modifier.semantics(mergeDescendants = true) {}) {
                Text("%02d".format(step.number), style = AetherText.MonoSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(step.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                StatusDot(tone, size = 8.dp)
            }
        }
    }
}

@Composable
private fun CompletedSummary(record: SetupRecord) {
    Panel(Modifier.fillMaxWidth()) {
        SectionLabel("Installation abgeschlossen")
        Text("Arch Linux ARM ist eingerichtet und wurde erfolgreich überprüft.", style = MaterialTheme.typography.bodyLarge)
        KeyValue("Profil", record.profile.title)
        KeyValue("Benutzer", record.userName ?: "nur root", mono = true)
        record.measuredDownloadBytes?.let { KeyValue("Pakete geladen", formatBytes(it), mono = true) }
        KeyValue("Prüfungen", "${record.verification.count { it.passed }} von ${record.verification.size} bestanden")
        if (record.profile == InstallProfile.DESKTOP) {
            Text(
                "Die grafische Sitzung startest du im Bereich Desktop: KDE Plasma 6 mit Software-Rendering " +
                    "(auf dem Gerät noch ungetestet) oder die einfache Openbox-Sitzung.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LogPanel(log: List<String>, logPath: String?) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Panel(Modifier.fillMaxWidth()) {
        SectionLabel("Protokoll") {
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Ausblenden" else "Details anzeigen") }
        }
        val visible = if (expanded) log else log.takeLast(4)
        val listState = rememberLazyListState()
        LaunchedEffect(visible.size, expanded) { if (visible.isNotEmpty()) listState.scrollToItem(visible.lastIndex) }
        Surface(color = AetherPalette.Black, shape = MaterialTheme.shapes.medium, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp, max = if (expanded) 360.dp else 96.dp).padding(Spacing.m),
            ) {
                if (visible.isEmpty()) item { Text("Noch keine Ausgabe.", style = AetherText.MonoSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                itemsIndexed(visible) { _, line ->
                    Text(
                        line,
                        style = AetherText.MonoSmall,
                        color = if (line.startsWith("! ")) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (expanded) 4 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (expanded && logPath != null) {
            Text("Vollständiges Protokoll: $logPath", style = AetherText.MonoSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------- Vorschauen

/** Nur für Vorschau und Tests: deutlich gekennzeichnete Beispielwerte, keine Gerätedaten. */
internal object SetupWizardSamples {
    val facts = DeviceFacts(36, "16", "Beispiel", "Vorschau-Tablet", listOf("arm64-v8a"), 4096, 8L shl 30, 64L shl 30, false, true)

    fun report(): CompatibilityReport = org.aetherlinux.compat.CompatibilityEvaluator.evaluate(facts, null)

    fun installing(stage: SetupStage = SetupStage.DOWNLOAD, status: SetupStatus = SetupStatus.RUNNING): SetupWizardUiState {
        val done = SetupStage.entries.takeWhile { it != stage }.toSet()
        val record = SetupRecord(instanceId = "vorschau", profile = InstallProfile.DEVELOPER, userName = "alex", status = status, currentStage = stage, completedStages = done, attempts = 1, failedStage = stage.takeIf { status == SetupStatus.FAILED }, error = "Beispielfehler".takeIf { status == SetupStatus.FAILED })
        return SetupWizardUiState(
            sizes = ProfileSizes.bundled,
            freeBytes = 40L shl 30,
            instanceId = "vorschau",
            setup = SetupState(
                record,
                running = status == SetupStatus.RUNNING,
                stage = stage,
                stageFraction = 0.42f,
                detail = "Beispiel-Detail",
                transfer = org.aetherlinux.runtime.linux.setup.Transfer(348L shl 20, 791L shl 20, 6L shl 20, 74),
                log = listOf("== Beispielprotokoll ==", "Vorschauzeile 1", "! Vorschau-Fehlerzeile"),
            ),
        )
    }
}

@Preview(name = "Assistent – Profil", widthDp = 1280, heightDp = 800, backgroundColor = 0xFF000000, showBackground = true)
@Composable
internal fun SetupWizardProfilePreview() = AetherPreview {
    SetupWizardContent(SetupWizardUiState(step = WizardStep.PROFILE, sizes = ProfileSizes.bundled, freeBytes = 6L shl 30), SetupWizardActions())
}

@Preview(name = "Assistent – Download (kompakt)", widthDp = 400, heightDp = 860, backgroundColor = 0xFF000000, showBackground = true)
@Composable
internal fun SetupWizardDownloadPreview() = AetherPreview {
    SetupWizardContent(SetupWizardSamples.installing(), SetupWizardActions())
}
