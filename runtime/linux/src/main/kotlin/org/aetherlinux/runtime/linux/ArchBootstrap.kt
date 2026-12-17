package org.aetherlinux.runtime.linux

import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.ProcessEvent
import org.aetherlinux.runtime.api.ProcessResult

/**
 * Ersteinrichtung eines Arch-Linux-ARM-RootFS im Gast (läuft unter PRoot als
 * root). Jeder Schritt ist ein normaler Befehl der Distribution – es wird
 * nichts nachgebildet.
 */
class ArchBootstrap(private val environment: LinuxEnvironment) {

    data class Step(val id: String, val title: String, val script: String, val timeout: Duration)

    data class Options(
        /** Kernel/Firmware entfernen: unter PRoot nutzlos (~700 MB), mkinitcpio-Hooks scheitern. */
        val removeKernelPackages: Boolean = true,
        /** Vollständige Aktualisierung (Arch unterstützt keine Teilaktualisierungen). */
        val fullUpgrade: Boolean = true,
        /** Optionaler normaler Benutzer (für makepkg/AUR). */
        val userName: String? = null,
    )

    sealed interface Event {
        data class StepStarted(val index: Int, val total: Int, val step: Step) : Event
        data class Output(val line: String, val isError: Boolean) : Event
        data class StepFinished(val step: Step, val result: ProcessResult) : Event
        data object Completed : Event
        data class Failed(val step: Step, val result: ProcessResult) : Event
    }

    fun steps(options: Options): List<Step> = stepsFor(options)

    fun run(options: Options = Options()): Flow<Event> = flow {
        val steps = steps(options)
        for ((index, step) in steps.withIndex()) {
            emit(Event.StepStarted(index, steps.size, step))
            var result: ProcessResult? = null
            environment.stream(GuestCommand.script(step.script), step.timeout).collect { event ->
                when (event) {
                    is ProcessEvent.Stdout -> emit(Event.Output(event.line, false))
                    is ProcessEvent.Stderr -> emit(Event.Output(event.line, true))
                    is ProcessEvent.Finished -> result = event.result
                    ProcessEvent.Started -> Unit
                }
            }
            val finished = checkNotNull(result)
            emit(Event.StepFinished(step, finished))
            if (!finished.succeeded) {
                emit(Event.Failed(step, finished))
                return@flow
            }
        }
        emit(Event.Completed)
    }

    fun isBootstrapped(): Boolean = environment.files.exists(MARKER.removePrefix("/"))

    companion object {
        const val MARKER = "/var/lib/aether/bootstrap-done"

        /** Schreibt den Abschlussmarker der Einrichtung. */
        const val FINISH_SCRIPT = "mkdir -p /var/lib/aether && date -u +%FT%TZ > $MARKER"

        fun stepsFor(options: Options): List<Step> = buildList {
            add(Step("keyring-init", "pacman-Schlüsselbund initialisieren", "pacman-key --init", 15.minutes))
            add(Step("keyring-populate", "Schlüssel von Arch Linux ARM einspielen", "pacman-key --populate archlinuxarm", 15.minutes))
            if (options.removeKernelPackages) add(Step("remove-kernel", "Kernel- und Firmware-Pakete entfernen", REMOVE_KERNEL_SCRIPT, 30.minutes))
            if (options.fullUpgrade) add(Step("upgrade", "System aktualisieren (pacman -Syu)", "pacman -Syu --noconfirm", 3.hours))
            options.userName?.let { name ->
                add(Step("user", "Benutzer '$name' anlegen", GuestUsers.createUserScript(name), 5.minutes))
            }
            add(Step("done", "Einrichtung abschließen", FINISH_SCRIPT, 1.minutes))
        }

        /**
         * Entfernt nur Pakete, die tatsächlich installiert sind. `-dd`, weil
         * Metapakete (z. B. das Board-Setup) den Kernel als Abhängigkeit nennen.
         */
        val REMOVE_KERNEL_SCRIPT = """
            |pkgs=${'$'}(pacman -Qq | grep -E '^(linux-aarch64|linux-aarch64-headers|linux-firmware(-.*)?)${'$'}' || true)
            |if [ -n "${'$'}pkgs" ]; then pacman -Rdd --noconfirm ${'$'}pkgs; else echo "keine Kernel-Pakete installiert"; fi
            |""".trimMargin()
    }
}
