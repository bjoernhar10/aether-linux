package org.aetherlinux.compat

import org.aetherlinux.core.ByteSize
import org.aetherlinux.runtime.nativeprobe.ProbeRun

enum class CheckStatus { PASS, INFO, WARN, FAIL }

enum class CheckId {
    ANDROID_VERSION, ABI, PAGE_SIZE, MEMORY, STORAGE,
    NATIVE_PACKAGING, NATIVE_EXECUTION, WX_POLICY, PTRACE, SECCOMP, HARDLINKS,
    CHILD_PROCESS_LIMIT, BATTERY_OPTIMIZATION,
}

data class CheckResult(
    val id: CheckId,
    val status: CheckStatus,
    val summary: String,
    val advice: String? = null,
)

data class CompatibilityReport(val facts: DeviceFacts, val checks: List<CheckResult>) {
    /** Schlechtester Einzelstatus; INFO zählt wie PASS. */
    val overall: CheckStatus
        get() = when {
            checks.any { it.status == CheckStatus.FAIL } -> CheckStatus.FAIL
            checks.any { it.status == CheckStatus.WARN } -> CheckStatus.WARN
            else -> CheckStatus.PASS
        }
}

/**
 * Bewertet ein Gerät gegen die Anforderungen aus docs/FEASIBILITY.md.
 * Schwellenwerte sind bewusst als Konstanten sichtbar.
 */
object CompatibilityEvaluator {
    const val TARGET_SDK = 36 // Android 16
    const val MIN_SDK = 29
    const val RECOMMENDED_RAM = 6L * ByteSize.GIB
    const val MINIMUM_RAM = 3L * ByteSize.GIB
    const val RECOMMENDED_STORAGE = 8L * ByteSize.GIB
    const val MINIMUM_STORAGE = 3L * ByteSize.GIB

    fun evaluate(facts: DeviceFacts, probe: ProbeRun?): CompatibilityReport {
        val checks = buildList {
            add(androidVersion(facts))
            add(abi(facts))
            add(pageSize(facts, probe))
            add(memory(facts))
            add(storage(facts))
            addAll(nativeChecks(probe))
            add(childProcessLimit(facts))
            add(battery(facts))
        }
        return CompatibilityReport(facts, checks)
    }

    private fun androidVersion(f: DeviceFacts) = when {
        f.sdkInt >= TARGET_SDK -> CheckResult(CheckId.ANDROID_VERSION, CheckStatus.PASS, "Android ${f.release} (API ${f.sdkInt})")
        f.sdkInt >= MIN_SDK -> CheckResult(
            CheckId.ANDROID_VERSION, CheckStatus.WARN,
            "Android ${f.release} (API ${f.sdkInt}) – Zielplattform ist Android 16 (API $TARGET_SDK)",
            "Funktioniert voraussichtlich, wird aber nicht gezielt getestet.",
        )
        else -> CheckResult(CheckId.ANDROID_VERSION, CheckStatus.FAIL, "API ${f.sdkInt} wird nicht unterstützt (mindestens $MIN_SDK)")
    }

    private fun abi(f: DeviceFacts) = if ("arm64-v8a" in f.supportedAbis) {
        CheckResult(CheckId.ABI, CheckStatus.PASS, "ARM64 (arm64-v8a) verfügbar – ${f.supportedAbis.joinToString()}")
    } else {
        CheckResult(CheckId.ABI, CheckStatus.FAIL, "Kein ARM64: ${f.supportedAbis.joinToString()}", "Aether Linux benötigt ein AArch64-Gerät.")
    }

    private fun pageSize(f: DeviceFacts, probe: ProbeRun?): CheckResult {
        val size = f.pageSizeBytes ?: probe?.report?.pageSize
        return when (size) {
            null -> CheckResult(CheckId.PAGE_SIZE, CheckStatus.INFO, "Seitengröße unbekannt")
            4096L -> CheckResult(CheckId.PAGE_SIZE, CheckStatus.PASS, "4 KB Speicherseiten")
            16384L -> CheckResult(
                CheckId.PAGE_SIZE, CheckStatus.PASS, "16 KB Speicherseiten",
                "Einzelne Linux-Pakete mit fest kodierter 4-KB-Seitengröße könnten fehlschlagen (RISKS R-08).",
            )
            else -> CheckResult(CheckId.PAGE_SIZE, CheckStatus.WARN, "Ungewöhnliche Seitengröße: $size Bytes")
        }
    }

    private fun memory(f: DeviceFacts): CheckResult {
        val ram = f.totalRamBytes ?: return CheckResult(CheckId.MEMORY, CheckStatus.INFO, "Arbeitsspeicher unbekannt")
        val text = "${ByteSize.format(ram)} Arbeitsspeicher"
        return when {
            ram >= RECOMMENDED_RAM -> CheckResult(CheckId.MEMORY, CheckStatus.PASS, text)
            ram >= MINIMUM_RAM -> CheckResult(CheckId.MEMORY, CheckStatus.WARN, text, "Für KDE Plasma werden mindestens 6 GiB empfohlen; das Terminal funktioniert.")
            else -> CheckResult(CheckId.MEMORY, CheckStatus.FAIL, text, "Zu wenig Arbeitsspeicher für eine Linux-Umgebung.")
        }
    }

    private fun storage(f: DeviceFacts): CheckResult {
        val free = f.availableStorageBytes ?: return CheckResult(CheckId.STORAGE, CheckStatus.INFO, "Freier Speicher unbekannt")
        val text = "${ByteSize.format(free)} frei"
        return when {
            free >= RECOMMENDED_STORAGE -> CheckResult(CheckId.STORAGE, CheckStatus.PASS, text)
            free >= MINIMUM_STORAGE -> CheckResult(CheckId.STORAGE, CheckStatus.WARN, text, "Für einen Desktop werden etwa 8 GiB benötigt.")
            else -> CheckResult(CheckId.STORAGE, CheckStatus.FAIL, text, "Das Basissystem benötigt mindestens 3 GiB.")
        }
    }

    private fun nativeChecks(probe: ProbeRun?): List<CheckResult> {
        if (probe == null) {
            return listOf(CheckResult(CheckId.NATIVE_EXECUTION, CheckStatus.INFO, "Natives Testprogramm wurde noch nicht ausgeführt"))
        }
        val results = ArrayList<CheckResult>()
        val failedPackaging = probe.packaging.checks.filterNot { it.passed }
        results += if (failedPackaging.isEmpty()) {
            CheckResult(CheckId.NATIVE_PACKAGING, CheckStatus.PASS, "Testprogramm korrekt paketiert (ELF, AArch64, PIE, ausführbar)")
        } else {
            CheckResult(
                CheckId.NATIVE_PACKAGING, CheckStatus.FAIL,
                "Paketierung fehlerhaft: " + failedPackaging.joinToString { "${it.id} (${it.detail})" },
                "APK neu installieren; native Bibliotheken müssen extrahiert werden (useLegacyPackaging).",
            )
        }
        val noop = probe.noopExecution
        results += when {
            noop == null -> CheckResult(CheckId.NATIVE_EXECUTION, CheckStatus.FAIL, "Testprogramm nicht gestartet")
            noop.succeeded -> CheckResult(CheckId.NATIVE_EXECUTION, CheckStatus.PASS, "Start aus nativeLibraryDir funktioniert (${noop.durationMillis} ms)")
            else -> CheckResult(
                CheckId.NATIVE_EXECUTION, CheckStatus.FAIL,
                "Start fehlgeschlagen: " + (noop.launchError ?: "Exit-Code ${noop.exitCode}"),
                "Ohne ausführbare native Programme ist keine Linux-Umgebung möglich.",
            )
        }
        val report = probe.report ?: return results

        val execWritable = report.valueOf("wx_execve_writable")
        val mmapExec = report.isOk("wx_mmap_exec_writable")
        results += when {
            !mmapExec -> CheckResult(
                CheckId.WX_POLICY, CheckStatus.FAIL,
                "mmap(PROT_EXEC) aus App-Daten verweigert – PRoot-Loader nicht nutzbar",
                "Siehe RISKS R-01: Rückfallebene erforderlich.",
            )
            execWritable == "denied" -> CheckResult(CheckId.WX_POLICY, CheckStatus.PASS, "W^X wie erwartet: execve aus App-Daten verboten, mmap-Laden erlaubt")
            else -> CheckResult(CheckId.WX_POLICY, CheckStatus.INFO, "execve aus App-Daten: $execWritable (unerwartet freizügig)")
        }
        results += if (report.isOk("ptrace_syscall_trace")) {
            CheckResult(CheckId.PTRACE, CheckStatus.PASS, "ptrace auf Kindprozesse funktioniert (${report["ptrace_syscall_trace"]?.detail})")
        } else {
            CheckResult(
                CheckId.PTRACE, CheckStatus.FAIL,
                "ptrace nicht nutzbar: ${report.valueOf("ptrace_traceme")} ${report.valueOf("ptrace_syscall_trace") ?: ""}".trim(),
                "PRoot benötigt ptrace.",
            )
        }
        val blocked = report.seccompBlockedSyscalls
        results += if (blocked.isEmpty()) {
            CheckResult(CheckId.SECCOMP, CheckStatus.PASS, "Kein geprüfter Syscall vom App-seccomp-Filter blockiert")
        } else {
            CheckResult(
                CheckId.SECCOMP, CheckStatus.INFO,
                "Vom seccomp-Filter blockiert: ${blocked.joinToString()}",
                "PRoot muss diese Aufrufe abfangen bzw. emulieren (FEASIBILITY §5.3).",
            )
        }
        report.valueOf("fs_hardlink")?.let { v ->
            results += CheckResult(
                CheckId.HARDLINKS, CheckStatus.INFO,
                if (v == "ok") "Hardlinks erlaubt" else "Hardlinks verweigert – PRoot --link2symlink erforderlich",
            )
        }
        return results
    }

    private fun childProcessLimit(f: DeviceFacts) = when (f.developerOptionsEnabled) {
        true -> CheckResult(
            CheckId.CHILD_PROCESS_LIMIT, CheckStatus.WARN,
            "Entwickleroptionen aktiv – Kindprozess-Beschränkung bitte manuell prüfen",
            "Einstellungen → System → Entwickleroptionen → „Beschränkungen für untergeordnete Prozesse deaktivieren“. " +
                "Ohne diese Einstellung beendet Android ab 32 Prozessen Teile des Desktops.",
        )
        false -> CheckResult(
            CheckId.CHILD_PROCESS_LIMIT, CheckStatus.WARN,
            "Android-Limit für Kindprozesse aktiv (systemweit 32)",
            "Für KDE Plasma die Entwickleroptionen aktivieren und „Beschränkungen für untergeordnete Prozesse deaktivieren“ einschalten. Für das Terminal nicht nötig.",
        )
        null -> CheckResult(CheckId.CHILD_PROCESS_LIMIT, CheckStatus.INFO, "Status der Kindprozess-Beschränkung unbekannt")
    }

    private fun battery(f: DeviceFacts) = when (f.ignoringBatteryOptimizations) {
        true -> CheckResult(CheckId.BATTERY_OPTIMIZATION, CheckStatus.PASS, "Von Akku-Optimierung ausgenommen")
        false -> CheckResult(
            CheckId.BATTERY_OPTIMIZATION, CheckStatus.INFO,
            "Akku-Optimierung aktiv",
            "Für lange Hintergrund-Sitzungen kann eine Ausnahme sinnvoll sein (optional).",
        )
        null -> CheckResult(CheckId.BATTERY_OPTIMIZATION, CheckStatus.INFO, "Akku-Optimierung unbekannt")
    }
}
