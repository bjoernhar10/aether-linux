package org.aetherlinux.rootfs

/**
 * Gast-Hilfsprogramm der Desktop-Sitzung: KDE Plasma 6 (ADR-043) oder die
 * Openbox-Sitzung (ADR-030..032) mit TigerVNC (Xvnc, nur Unix-Socket), D-Bus ohne systemd, Openbox,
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

    val GUEST_SCRIPT: String by lazy { resource("aether-desktop.sh") }

    /**
     * Quelltexte der Hilfsprogramme (Plasma ADR-043, Grafik-Selbsttest ADR-044), im Gast gebaut von
     * `aether-desktop`: Gastpfad → Inhalt.
     */
    val PLASMA_SOURCES: Map<String, String> by lazy {
        listOf("aether-udmabuf.c", "aether-plasma-bridge.c", "aether-gltest.c").associate { "usr/local/share/aether/${'$'}it" to resource(it) }
    }

    private fun resource(name: String): String {
        val stream = DesktopSupport::class.java.getResourceAsStream(name) ?: error("${'$'}name fehlt in den Ressourcen")
        return stream.use { it.readBytes().toString(Charsets.UTF_8) }
    }
}
