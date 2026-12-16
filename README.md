# Aether Linux

**Arch Linux ARM mit KDE Plasma als normale Android-App – ohne Root, ohne ADB, ohne Termux.**

Aether Linux ist eine eigenständige Open-Source-Android-App (GPLv3) und soll eine
Alternative zu UserLAnd und Termux werden. Ziel ist ein vollwertiger
Arch-Linux-ARM-Desktop (KDE Plasma) auf Tablets mit physischer Tastatur und Maus.

> **Projektstatus: Phase 0 – Machbarkeit.**
> Es gibt noch **keine** lauffähige App und **keine** Linux-Umgebung.
> Vorhanden sind die Machbarkeitsanalyse, die Architektur, die Roadmap und ein
> natives Prüfprogramm (`tools/probe`), das die Android-Grenzen direkt auf dem
> Zielgerät misst.

## Ziele

| Ziel | Festlegung |
|---|---|
| Zielgerät (Referenz) | Amazon Alexa Tablet 12 Pro (2026), MediaTek Dimensity 8400, Mali-G720, Android 16 (API 36) |
| Architektur | ARM64 / AArch64 ausschließlich (der Dimensity 8400 hat keine AArch32-Unterstützung) |
| Rechte | Kein Root, kein entsperrter Bootloader, kein ADB für den Betrieb |
| Abhängigkeiten | Keine Abhängigkeit von Termux oder dessen Paketen |
| Distribution | Offizielles Arch-Linux-ARM-RootFS (`aarch64`) |
| Desktop | KDE Plasma (ab 6.8 nur noch Wayland – siehe [ARCHITECTURE.md](ARCHITECTURE.md)) |
| Eingabe | Physische Tastatur und Maus/Touchpad als Primäreingabe |
| Ethik | Keine Werbung, keine Abonnements, keine Telemetrie, keine Netzwerkzugriffe ohne Nutzeraktion |

## Kernidee in einem Absatz

Android verbietet Apps (targetSdk ≥ 29), Programme aus ihrem beschreibbaren
Datenverzeichnis per `execve()` zu starten (W^X). Erlaubt bleiben aber
(a) das Starten von Programmen aus dem schreibgeschützten Bibliotheksverzeichnis
der APK und (b) das Einblenden (`mmap PROT_EXEC`) von Dateien aus dem
Datenverzeichnis sowie (c) `ptrace` auf eigene Kindprozesse. Aether Linux liefert
deshalb PRoot und dessen ELF-Loader als `lib*.so` in der APK aus. PRoot fängt jeden
`execve()` der Linux-Programme ab und lässt sie über den Loader starten – so laufen
die unveränderten Arch-Binaries, ohne dass Android einen direkten `execve()` auf
eine beschreibbare Datei sieht. Details und Belege: [docs/FEASIBILITY.md](docs/FEASIBILITY.md).

## Dokumentation

| Dokument | Inhalt |
|---|---|
| [ARCHITECTURE.md](ARCHITECTURE.md) | Komponenten, Prozessmodell, Grafik-/Eingabe-Pfad, Verzeichnislayout |
| [ROADMAP.md](ROADMAP.md) | Phasen mit Abnahmekriterien („Gates“) |
| [docs/FEASIBILITY.md](docs/FEASIBILITY.md) | Recherche: Sandbox, SELinux, W^X, ptrace, Prozesse, Android 16, ARM64, RootFS – mit Quellen |
| [docs/RISKS.md](docs/RISKS.md) | Technische Risiken, Gegenmaßnahmen und Alternativen |
| [docs/DECISIONS.md](docs/DECISIONS.md) | Architekturentscheidungen (ADR-Log) |
| [docs/OPEN-ISSUES.md](docs/OPEN-ISSUES.md) | Offene Probleme und Fragen |
| [docs/TESTLOG.md](docs/TESTLOG.md) | Tatsächlich durchgeführte Tests mit Ergebnissen |
| [tools/probe/README.md](tools/probe/README.md) | Machbarkeits-Sonde für das Zielgerät |

## Repository-Struktur

```
.
├── README.md, ARCHITECTURE.md, ROADMAP.md
├── docs/                 Machbarkeit, Risiken, Entscheidungen, Tests
└── tools/probe/          aether-probe: misst Android-Grenzen auf dem Gerät
```

Das Android-Projekt (Gradle/Kotlin) wird in Phase 1 angelegt – siehe
[docs/DECISIONS.md](docs/DECISIONS.md#adr-008).

## Lizenz

GNU General Public License v3.0 oder später – siehe [LICENSE](LICENSE).
Geplante Fremdkomponenten (PRoot: GPL-2.0-or-later, talloc: LGPL-3.0,
Termux-X11-Server-Code: GPL-3.0, Termux terminal-view: Apache-2.0) sind damit
kompatibel; siehe ADR-001.
