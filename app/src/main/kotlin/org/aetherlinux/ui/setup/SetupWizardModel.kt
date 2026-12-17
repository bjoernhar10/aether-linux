package org.aetherlinux.ui.setup

import org.aetherlinux.compat.CheckId
import org.aetherlinux.compat.CheckResult
import org.aetherlinux.compat.CheckStatus
import org.aetherlinux.compat.CompatibilityReport
import org.aetherlinux.linux.SetupState
import org.aetherlinux.runtime.api.RuntimeAvailability
import org.aetherlinux.runtime.linux.GuestUsers
import org.aetherlinux.runtime.linux.setup.InstallProfile
import org.aetherlinux.runtime.linux.setup.ProfileSizes
import org.aetherlinux.runtime.linux.setup.SetupStage
import org.aetherlinux.runtime.linux.setup.SetupStatus
import org.aetherlinux.runtime.linux.setup.SizeEstimate

/** Die 15 Schritte des Einrichtungsassistenten (ADR-038). */
enum class WizardStep(val title: String, val stage: SetupStage? = null) {
    WELCOME("Willkommen"),
    DEVICE("Gerätekompatibilität"),
    ANDROID("Android-Version"),
    CPU("CPU-Architektur"),
    PROOT("PRoot-Kompatibilität"),
    STORAGE("Speicherplatz"),
    PROFILE("Installationsprofil"),
    USER("Linux-Benutzer"),
    DOWNLOAD("RootFS herunterladen", SetupStage.DOWNLOAD),
    VERIFY_DOWNLOAD("Download überprüfen", SetupStage.VERIFY),
    EXTRACT("RootFS entpacken", SetupStage.EXTRACT),
    PACMAN("pacman initialisieren", SetupStage.PACMAN_INIT),
    PACKAGES("Pakete installieren", SetupStage.PACKAGES),
    VERIFY_ENVIRONMENT("Linux-Umgebung überprüfen", SetupStage.VERIFY_ENVIRONMENT),
    FINISH("Installation abschließen", SetupStage.FINISH),
    ;

    val number: Int get() = ordinal + 1
    val isInstallStep: Boolean get() = stage != null

    /** Kompatibilitätsprüfungen, die dieser Schritt zeigt. */
    val checkIds: List<CheckId>
        get() = when (this) {
            DEVICE -> listOf(CheckId.MEMORY, CheckId.PAGE_SIZE, CheckId.CHILD_PROCESS_LIMIT, CheckId.BATTERY_OPTIMIZATION)
            ANDROID -> listOf(CheckId.ANDROID_VERSION)
            CPU -> listOf(CheckId.ABI)
            PROOT -> listOf(CheckId.NATIVE_PACKAGING, CheckId.NATIVE_EXECUTION, CheckId.WX_POLICY, CheckId.PTRACE, CheckId.SECCOMP, CheckId.HARDLINKS)
            STORAGE -> listOf(CheckId.STORAGE)
            else -> emptyList()
        }

    companion object {
        val COUNT = entries.size
        fun of(stage: SetupStage): WizardStep = entries.first { it.stage == stage }
    }
}

/** Zustand des Assistenten; alle Werte stammen aus echten Prüfungen oder Eingaben. */
data class SetupWizardUiState(
    val step: WizardStep = WizardStep.WELCOME,
    val checking: Boolean = false,
    val report: CompatibilityReport? = null,
    val checkError: String? = null,
    val runtime: RuntimeAvailability? = null,
    /** Freier Speicher im App-Datenverzeichnis (StatFs). */
    val freeBytes: Long? = null,
    val sizes: ProfileSizes? = null,
    val profile: InstallProfile = InstallProfile.DEVELOPER,
    val instanceName: String = "Arch Linux ARM",
    val createUser: Boolean = true,
    val userName: String = "",
    val starting: Boolean = false,
    val startError: String? = null,
    /** Installation, die der Assistent verfolgt (neu oder fortgesetzt). */
    val instanceId: String? = null,
    val setup: SetupState? = null,
) {
    fun checksFor(step: WizardStep): List<CheckResult> {
        val checks = report?.checks.orEmpty()
        val list = step.checkIds.mapNotNull { id -> checks.firstOrNull { it.id == id } }
        return if (step == WizardStep.PROOT) list + listOfNotNull(runtimeCheck()) else list
    }

    /** Verfügbarkeit von PRoot und Loader in der APK als Prüfergebnis. */
    fun runtimeCheck(): CheckResult? = when (val r = runtime) {
        null -> null
        RuntimeAvailability.Available -> CheckResult(CheckId.NATIVE_EXECUTION, CheckStatus.PASS, "PRoot und Loader sind in der App enthalten und ausführbar.")
        is RuntimeAvailability.Unavailable -> CheckResult(CheckId.NATIVE_EXECUTION, CheckStatus.FAIL, r.reason, "Die App wurde ohne PRoot gebaut; eine Installation ist so nicht möglich.")
    }

    fun estimate(profile: InstallProfile): SizeEstimate? = sizes?.estimate(profile)

    /** Reicht der freie Speicher für [profile]? `null`, solange unbekannt. */
    fun fits(profile: InstallProfile): Boolean? {
        val free = freeBytes ?: return null
        val need = estimate(profile)?.requiredFreeBytes ?: return null
        return free >= need
    }

    val userNameError: String?
        get() = when {
            !createUser -> null
            userName.isEmpty() -> "Bitte einen Namen eingeben."
            !GuestUsers.isValidName(userName) ->
                if (userName in RESERVED_HINT) "„$userName“ ist ein Systemkonto." else "Nur Kleinbuchstaben, Ziffern, „_“ und „-“; mit Buchstabe beginnen; höchstens 32 Zeichen."
            else -> null
        }

    val nameError: String? get() = if (instanceName.isBlank()) "Bitte einen Namen eingeben." else null

    /** Warum „Weiter“ gesperrt ist, oder `null`. */
    val blocker: String?
        get() = when (step) {
            WizardStep.WELCOME -> null
            WizardStep.DEVICE, WizardStep.ANDROID, WizardStep.CPU, WizardStep.PROOT -> when {
                checking -> "Prüfung läuft …"
                report == null -> checkError ?: "Prüfung noch nicht ausgeführt."
                step == WizardStep.PROOT && runtime == null -> "Prüfung läuft …"
                checksFor(step).any { it.status == CheckStatus.FAIL } -> "Dieses Gerät erfüllt eine zwingende Voraussetzung nicht."
                else -> null
            }
            WizardStep.STORAGE -> when (fits(InstallProfile.MINIMAL)) {
                null -> "Speicherplatz wird ermittelt …"
                false -> "Zu wenig freier Speicher, selbst für das Profil Minimal."
                true -> null
            }
            WizardStep.PROFILE -> if (fits(profile) == false) "Zu wenig freier Speicher für ${profile.title}." else null
            WizardStep.USER -> userNameError ?: nameError
            else -> null
        }

    /** Schritt, den die laufende Installation gerade zeigt. */
    val installStep: WizardStep?
        get() {
            val s = setup ?: return null
            if (s.record.isComplete) return WizardStep.FINISH
            val stage = s.stage ?: s.record.failedStage ?: SetupStage.entries.firstOrNull { it !in s.record.completedStages } ?: SetupStage.FINISH
            return WizardStep.of(stage)
        }

    val installRunning: Boolean get() = setup?.running == true
    val installComplete: Boolean get() = setup?.record?.isComplete == true
    val installResumable: Boolean get() = setup != null && !installRunning && setup.record.isResumable

    private companion object {
        val RESERVED_HINT = setOf("root", "bin", "daemon", "mail", "ftp", "http", "nobody", "dbus", "alpm")
    }
}

/** Bezeichnung für Fortsetzen/Wiederholen je nach gespeichertem Status. */
fun SetupStatus.resumeLabel(): String = if (this == SetupStatus.FAILED) "Wiederholen" else "Fortsetzen"

/** „1,2 GiB“, „512 MiB“ (deutsches Dezimaltrennzeichen). */
fun formatBytes(bytes: Long): String {
    val mib = bytes / (1024.0 * 1024.0)
    return when {
        mib >= 1024 -> String.format(java.util.Locale.GERMANY, "%.1f GiB", mib / 1024)
        mib >= 10 -> String.format(java.util.Locale.GERMANY, "%.0f MiB", mib)
        else -> String.format(java.util.Locale.GERMANY, "%.1f MiB", mib)
    }
}

fun formatDuration(seconds: Long): String = when {
    seconds < 60 -> "$seconds s"
    seconds < 3600 -> "${seconds / 60} min ${seconds % 60} s"
    else -> "${seconds / 3600} h ${(seconds % 3600) / 60} min"
}
