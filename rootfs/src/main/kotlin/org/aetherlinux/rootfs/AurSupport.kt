package org.aetherlinux.rootfs

/**
 * Vorbereitete AUR-Unterstützung (ADR-021).
 *
 * `makepkg` verweigert den Betrieb als root, und `sudo` funktioniert unter
 * PRoot nicht (setuid-Bits werden nicht ausgewertet). Ein AUR-Build wird
 * deshalb in vier Schritte zerlegt, die abwechselnd als normaler Benutzer
 * (PRoot `--change-id`) und als root (PRoot `--root-id`) laufen.
 *
 * Grenzen: keine rekursiven AUR-Abhängigkeiten, keine Prüfung des PKGBUILD –
 * die Verantwortung für AUR-Inhalte liegt wie unter Arch beim Benutzer.
 */
object AurSupport {

    enum class RunAs { ROOT, USER }

    data class Step(val description: String, val runAs: RunAs, val argv: List<String>)

    private val PACKAGE_NAME = Regex("[a-z0-9@_+][a-z0-9@._+-]{0,99}")
    private val USER_NAME = Regex("[a-z_][a-z0-9_-]{0,31}")

    /** Voraussetzungen, die als root installiert sein müssen. */
    val REQUIRED_PACKAGES = listOf("base-devel", "git")

    fun isValidPackageName(name: String): Boolean = PACKAGE_NAME.matches(name)

    fun buildPlan(packageName: String, user: String): List<Step> {
        require(isValidPackageName(packageName)) { "invalid AUR package name: $packageName" }
        require(USER_NAME.matches(user) && user != "root") { "AUR builds need a non-root user" }
        val dir = "/home/$user/.cache/aether-aur/$packageName"
        return listOf(
            Step("PKGBUILD laden", RunAs.USER, listOf("/usr/local/bin/aether-aur-build", "fetch", packageName)),
            Step(
                "Abhängigkeiten aus den Paketquellen installieren", RunAs.ROOT,
                listOf("/usr/local/bin/aether-aur-build", "install-deps", dir),
            ),
            Step("Paket bauen (makepkg)", RunAs.USER, listOf("/usr/local/bin/aether-aur-build", "build", packageName)),
            Step("Paket installieren (pacman -U)", RunAs.ROOT, listOf("/usr/local/bin/aether-aur-build", "install", dir)),
        )
    }

    /** Hilfsskript im Gast (`/usr/local/bin/aether-aur-build`). */
    val GUEST_BUILD_SCRIPT = """
        |#!/bin/bash
        |# Von Aether Linux erzeugt: AUR-Build in Schritten (siehe docs/DECISIONS.md ADR-021).
        |set -euo pipefail
        |cmd="${'$'}{1:-}"; arg="${'$'}{2:-}"
        |valid_pkg='^[a-z0-9@_+][a-z0-9@._+-]{0,99}${'$'}'
        |case "${'$'}cmd" in
        |  fetch)
        |    [[ ${'$'}EUID -ne 0 ]] || { echo "fetch: als normaler Benutzer ausführen" >&2; exit 2; }
        |    [[ "${'$'}arg" =~ ${'$'}valid_pkg ]] || { echo "ungültiger Paketname" >&2; exit 2; }
        |    base="${'$'}HOME/.cache/aether-aur"; mkdir -p "${'$'}base"
        |    if [[ -d "${'$'}base/${'$'}arg/.git" ]]; then git -C "${'$'}base/${'$'}arg" pull --ff-only
        |    else git clone "https://aur.archlinux.org/${'$'}arg.git" "${'$'}base/${'$'}arg"; fi
        |    cd "${'$'}base/${'$'}arg"
        |    [[ -f PKGBUILD ]] || { echo "kein PKGBUILD – existiert das AUR-Paket?" >&2; exit 3; }
        |    # Die .SRCINFO des AUR-Repos lesen statt `makepkg --printsrcinfo`: das würde den
        |    # (noch ungeprüften) PKGBUILD bereits ausführen.
        |    [[ -f .SRCINFO && ! -L .SRCINFO ]] || { echo ".SRCINFO fehlt im AUR-Repository" >&2; exit 3; }
        |    cp -- .SRCINFO .SRCINFO.aether
        |    # grep endet mit 1, wenn es keine Abhängigkeiten gibt – das ist kein Fehler.
        |    { grep -E '^\s*(depends|makedepends|checkdepends)(_aarch64)? = ' .SRCINFO.aether || true; } \
        |      | sed -E 's/^[^=]*= //; s/[<>=].*${'$'}//' | sort -u > .aether-deps
        |    if ! grep -qE '^\s*arch = (any|aarch64)${'$'}' .SRCINFO.aether; then
        |      echo "WARNUNG: PKGBUILD nennt weder 'aarch64' noch 'any' in arch=()" >&2
        |    fi
        |    if grep -qE '^\s*validpgpkeys = ' .SRCINFO.aether; then
        |      echo "HINWEIS: Quellen sind PGP-signiert. Schlüssel vor dem Bauen prüfen und importieren:" >&2
        |      grep -E '^\s*validpgpkeys = ' .SRCINFO.aether | sed -E 's/^[^=]*= /  gpg --recv-keys /' >&2
        |    fi
        |    echo "PKGBUILD: ${'$'}PWD/PKGBUILD – bitte vor dem Bauen prüfen." ;;
        |  install-deps)
        |    [[ ${'$'}EUID -eq 0 ]] || { echo "install-deps: als root ausführen" >&2; exit 2; }
        |    [[ -f "${'$'}arg/.aether-deps" ]] || { echo "zuerst fetch ausführen" >&2; exit 2; }
        |    deps=()
        |    # Abhängigkeitsnamen stammen aus einem fremden Repository: nur gültige Paketnamen,
        |    # nie Optionen (z. B. "--config=…"), und "--" vor den Namen.
        |    while IFS= read -r dep; do
        |      [[ "${'$'}dep" =~ ${'$'}valid_pkg ]] && deps+=("${'$'}dep") || echo "Abhängigkeit ignoriert (ungültiger Name): ${'$'}dep" >&2
        |    done < "${'$'}arg/.aether-deps"
        |    if (( ${'$'}{#deps[@]} )); then pacman -S --needed --noconfirm --asdeps -- "${'$'}{deps[@]}"; fi ;;
        |  build)
        |    [[ ${'$'}EUID -ne 0 ]] || { echo "build: als normaler Benutzer ausführen" >&2; exit 2; }
        |    [[ "${'$'}arg" =~ ${'$'}valid_pkg ]] || { echo "ungültiger Paketname" >&2; exit 2; }
        |    cd "${'$'}HOME/.cache/aether-aur/${'$'}arg" && makepkg -f --noconfirm ;;
        |  install)
        |    [[ ${'$'}EUID -eq 0 ]] || { echo "install: als root ausführen" >&2; exit 2; }
        |    shopt -s nullglob; pkgs=()
        |    for f in "${'$'}arg"/*.pkg.tar.*; do [[ ${'$'}f == *.sig ]] || pkgs+=("${'$'}f"); done
        |    (( ${'$'}{#pkgs[@]} )) || { echo "kein gebautes Paket gefunden" >&2; exit 3; }
        |    pacman -U --noconfirm -- "${'$'}{pkgs[@]}" ;;
        |  *) echo "Verwendung: aether-aur-build fetch|install-deps|build|install <arg>" >&2; exit 2 ;;
        |esac
        |""".trimMargin()
}
