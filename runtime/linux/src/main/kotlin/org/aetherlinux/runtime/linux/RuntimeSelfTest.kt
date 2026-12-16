package org.aetherlinux.runtime.linux

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.api.ProcessResult

/**
 * Prüft eine laufende Instanz mit echten Befehlen der Distribution. Jede
 * Prüfung meldet die tatsächliche Ausgabe – es gibt keine simulierten Werte.
 */
class RuntimeSelfTest(private val environment: LinuxEnvironment) {

    enum class Outcome { PASS, FAIL }

    data class Check(val id: String, val title: String, val script: String, val timeout: Duration, val user: GuestUser = GuestUser.ROOT, val accept: (ProcessResult) -> Boolean)

    data class CheckResult(val check: Check, val outcome: Outcome, val result: ProcessResult) {
        val output: String get() = (result.stdout + result.stderr).joinToString("\n").trim()
    }

    fun checks(testPackage: String = "tree", user: GuestUser? = null, dnsHost: String = "archlinuxarm.org"): List<Check> = buildList {
        require(HOST.matches(dnsHost)) { "invalid host name" }
        add(Check("arch", "Architektur (uname -m)", "uname -m", 30.seconds) { it.succeeded && it.stdout.firstOrNull() == "aarch64" })
        add(Check("os-release", "Distribution (/etc/os-release)", "cat /etc/os-release", 30.seconds) { r ->
            r.succeeded && r.stdout.any { it == "ID=archarm" }
        })
        add(Check("pacman", "pacman --version", "pacman --version", 30.seconds) { r -> r.succeeded && r.stdout.any { "Pacman v" in it } })
        add(Check("dns", "DNS-Auflösung (getent $dnsHost)", "getent ahosts $dnsHost", 60.seconds) { it.succeeded && it.stdout.isNotEmpty() })
        add(Check("network", "Netzwerk (HTTPS mit curl)", "curl -sS -o /dev/null -w '%{http_code}\\n' https://archlinuxarm.org/", 90.seconds) { r ->
            r.succeeded && r.stdout.lastOrNull()?.toIntOrNull() in 200..399
        })
        add(Check("process", "Prozesse, Pipes, Signale", PROCESS_SCRIPT, 60.seconds) { it.succeeded && it.stdout.lastOrNull() == "OK" })
        add(Check("package", "Testpaket installieren ($testPackage)", "${PackageProfiles.installScript(listOf(testPackage))} && pacman -Q $testPackage", 60.minutes) { r ->
            r.succeeded && r.stdout.any { it.startsWith("$testPackage ") }
        })
        add(Check("persistence", "Persistenz", PERSISTENCE_SCRIPT, 30.seconds) { it.succeeded })
        user?.let { u ->
            add(Check("user", "Benutzer-Sitzung (${u.name})", "id -un; echo \$HOME", 30.seconds, u) { r ->
                r.succeeded && r.stdout.firstOrNull() == u.name
            })
        }
    }

    suspend fun run(checks: List<Check> = checks(), onResult: (CheckResult) -> Unit = {}): List<CheckResult> =
        checks.map { check ->
            val result = environment.run(GuestCommand.script(check.script, check.user), check.timeout)
            CheckResult(check, if (check.accept(result)) Outcome.PASS else Outcome.FAIL, result).also(onResult)
        }

    companion object {
        private val HOST = Regex("[A-Za-z0-9.-]{1,253}")

        /**
         * Liest die Marke des vorigen Laufs (falls vorhanden) und schreibt eine
         * neue. Läuft der Test nach einem Neustart erneut, belegt die
         * Ausgabe „vorher:“ die Persistenz.
         */
        const val PERSISTENCE_SCRIPT = """f=/var/lib/aether/persistence-marker
mkdir -p /var/lib/aether
if [ -f ${'$'}f ]; then echo "vorher: ${'$'}(cat ${'$'}f)"; else echo "vorher: (keine Marke, erster Lauf)"; fi
echo "${'$'}(date -u +%FT%TZ) pid=${'$'}${'$'}" > ${'$'}f
echo "jetzt: ${'$'}(cat ${'$'}f)""""

        const val PROCESS_SCRIPT = """set -e
test "${'$'}(echo aether | tr a-z A-Z)" = AETHER
sleep 30 & p=${'$'}!; kill -TERM ${'$'}p; wait ${'$'}p || true
( exit 7 ) || test ${'$'}? -eq 7
echo OK"""
    }
}
