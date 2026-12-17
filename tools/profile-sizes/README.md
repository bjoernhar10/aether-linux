# Speicherbedarf der Installationsprofile

`compute.py` berechnet den geschätzten Speicherbedarf der drei Profile des
Einrichtungsassistenten (ADR-038/ADR-039) aus offiziellen Daten von Arch Linux
ARM. Das Ergebnis liegt als Ressource in
`runtime/linux/src/main/resources/org/aetherlinux/runtime/linux/setup/profile-sizes.json`.

## Eingaben

1. Paketdatenbanken `core.db`, `extra.db`, `alarm.db` eines offiziellen Spiegels:
   `https://de3.mirror.archlinuxarm.org/aarch64/<repo>/<repo>.db`
2. Die lokale pacman-Datenbank des RootFS-Archivs
   (`ArchLinuxARM-aarch64-latest.tar.gz`, Pfad `var/lib/pacman/local`)
3. Die Größe des Archivs in Bytes
4. `profiles.json` – die Paketlisten aus `InstallProfile.kt` (ein Unit-Test
   prüft, dass beide übereinstimmen)

## Aufruf

```sh
python3 -I tools/profile-sizes/compute.py \
  --repo-dir <verzeichnis mit core.db extra.db alarm.db> \
  --rootfs-local <entpacktes var/lib/pacman/local> \
  --archive-bytes <bytes> \
  --profiles tools/profile-sizes/profiles.json \
  --out profile-sizes.json
```

Das Skript löst Abhängigkeiten (inkl. `provides`) in der Reihenfolge von
`pacman.conf` auf (core, extra, alarm). Bereits im RootFS enthaltene Pakete
zählen nicht mit. Kernel- und Firmware-Pakete, die der Assistent entfernt,
werden getrennt ausgewiesen.

## Schätzung in der App

- entpackt = `rootfsInstalledBytes × 1,15`. Der Faktor ist an einer echten
  Instanz gemessen: Die Belegung liegt etwa 15 % über „Installed Size“.
- danach = `(rootfsInstalledBytes − kernelPackagesBytes) × 1,15 + installedBytes × 1,15 + downloadBytes`
  (der pacman-Cache bleibt)
- Spitze = `archiveBytes + entpackt`
- benötigt frei = `max(Spitze, danach) + 512 MiB`

Die Werte veralten mit jedem Paket-Update. Deshalb misst der Assistent nach der
pacman-Einrichtung den tatsächlichen Bedarf im Gast (`pacman -Sp` /
`pacman -Si`). Reicht der Speicher nicht, bricht er vor der Paketinstallation
ab.
