# Änderungen gegenüber Upstream

Basis: termux-app `master` @ `29e2f153cbc2434c7a448b16125cd800889ccf15` (siehe `UPSTREAM_COMMIT`).
Übernommen wurden nur `terminal-emulator/src/{main,test}` und `terminal-view/src/main`;
Gradle-Dateien stammen von Aether (`engine/terminal-emulator`, `engine/terminal-view`).

## 1. PTY-Master über `ParcelFileDescriptor` statt Reflection

`TerminalSession.wrapFileDescriptor()` setzte per Reflection das private Feld
`FileDescriptor.descriptor` (nicht-öffentliche API, Lint `DiscouragedPrivateApi`,
Android-Hidden-API-Liste). Ersetzt durch `ParcelFileDescriptor.adoptFd(fd)`
(öffentlich seit API 1): Der PFD besitzt den PTY-Master und schließt ihn in
`cleanupResources()` genau einmal (vorher `JNI.close` auf eine Nummer, die die
Streams ggf. schon geschlossen hatten). `updateSize()` ruft `TIOCSWINSZ` nur
noch, solange der Prozess läuft – danach kann die FD-Nummer neu vergeben sein.

Keine weiteren Änderungen; die 147 Upstream-Unit-Tests laufen unverändert.
