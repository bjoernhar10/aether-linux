package org.aetherlinux.runtime.proot

import java.io.File
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.LaunchSpec

/**
 * Übersetzt einen [GuestCommand] in eine PRoot-Kommandozeile.
 * Reine Funktion – vollständig auf dem Host testbar.
 */
object ProotCommandBuilder {

    /** Minimale, deterministische Gast-Umgebung (die Android-Umgebung wird nicht vererbt). */
    val BASE_GUEST_ENVIRONMENT = mapOf(
        "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/bin:/usr/sbin",
        "TERM" to "xterm-256color",
        "LANG" to "C.UTF-8",
        "TMPDIR" to "/tmp",
    )

    /** Zulässige Variablennamen (POSIX). Alles andere könnte `env` als Option oder Befehl deuten. */
    val ENV_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

    fun guestEnvironment(command: GuestCommand): Map<String, String> {
        val user = command.user
        val environment = BASE_GUEST_ENVIRONMENT + mapOf(
            "HOME" to user.home,
            "USER" to user.name,
            "LOGNAME" to user.name,
            "SHELL" to user.shell,
        ) + command.environment
        environment.forEach { (key, value) ->
            require(ENV_NAME.matches(key)) { "invalid guest environment name: ${key.take(64)}" }
            require('\u0000' !in value) { "NUL in guest environment value of $key" }
        }
        return environment
    }

    fun build(config: ProotConfig, rootfs: File, command: GuestCommand): LaunchSpec {
        require(rootfs.isAbsolute) { "rootfs must be absolute" }
        // env(1) würde ein erstes Argument mit '=' als Variablenzuweisung statt als Programm deuten.
        require('=' !in command.argv.first()) { "guest program must not contain '='" }
        val user = command.user
        val args = buildList {
            add("--rootfs=${rootfs.path}")
            if (user.isRoot) add("--root-id") else add("--change-id=${user.uid}:${user.gid}")
            if (config.linkToSymlink) add("--link2symlink")
            if (config.emulateSysVIpc) add("--sysvipc")
            if (config.emulateMemfdViaAshmem) add("--ashmem-memfd")
            if (config.fixSymlinkSize) add("-L")
            if (config.remapPrivilegedPorts) add("-p")
            if (config.loopbackBind) add("--loopback-bind")
            if (config.killOnExit) add("--kill-on-exit")
            config.qemuExecutable?.let { add("--qemu=${it.path}") }
            config.bindings.forEach { add("--bind=${it.toArgument()}") }
            add("--cwd=${command.workingDirectory}")
            // Gast-Umgebung explizit über env(1) setzen, damit nichts von Android durchsickert.
            add("/usr/bin/env")
            add("-i")
            guestEnvironment(command).forEach { (k, v) -> add("$k=$v") }
            addAll(command.argv)
        }
        return LaunchSpec(
            executable = config.prootExecutable,
            arguments = args,
            environment = mapOf(
                "PROOT_LOADER" to config.loaderExecutable.path,
                "PROOT_TMP_DIR" to config.tmpDirectory.path,
            ),
            inheritEnvironment = false,
        )
    }
}
