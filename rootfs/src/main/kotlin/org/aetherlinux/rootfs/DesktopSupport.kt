package org.aetherlinux.rootfs

/**
 * Gast-Hilfsprogramm der Desktop-Sitzung (ADR-030..032): startet TigerVNC
 * (Xvnc, nur Unix-Socket), den D-Bus-Sitzungsbus ohne systemd, Openbox,
 * tint2 und – optional – die Audio-Brücke. Der Quelltext liegt als Ressource
 * `aether-desktop.sh` neben dieser Klasse.
 */
object DesktopSupport {
    const val GUEST_PATH = "usr/local/bin/aether-desktop"

    /** Aufruf im Gast. */
    const val GUEST_COMMAND = "/usr/local/bin/aether-desktop"

    /** Gastpfad des Display-Verzeichnisses (Bind-Mount eines App-Verzeichnisses). */
    const val GUEST_DISPLAY_DIR = "/run/aether-display"

    /** Login-Shells übernehmen die Umgebung einer laufenden Sitzung (GUI-Programme aus dem Terminal). */
    const val PROFILE_PATH = "etc/profile.d/aether-desktop.sh"

    val PROFILE_SCRIPT = """
        |# Von Aether Linux erzeugt – wird bei jedem Start überschrieben.
        |# Läuft eine Desktop-Sitzung, übernimmt die Shell deren DISPLAY, XAUTHORITY und
        |# D-Bus-Adresse, damit grafische Programme auch aus dem Terminal starten.
        |if [ -z "${'$'}{DISPLAY:-}" ] && [ -r "${'$'}HOME/.local/state/aether-desktop/env" ]; then
        |    . "${'$'}HOME/.local/state/aether-desktop/env"
        |fi
        |""".trimMargin()

    val GUEST_SCRIPT: String by lazy {
        val stream = DesktopSupport::class.java.getResourceAsStream("aether-desktop.sh")
            ?: error("aether-desktop.sh fehlt in den Ressourcen")
        stream.use { it.readBytes().toString(Charsets.UTF_8) }
    }
}
