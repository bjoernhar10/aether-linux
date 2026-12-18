#!/bin/bash
# Von Aether Linux erzeugt – wird bei jedem Start überschrieben (ADR-030..032).
#
# aether-desktop: grafische Sitzung im Gast.
#   aether-desktop session   Sitzung starten und bis zum Ende laufen lassen
#                            (SESSION=plasma: KDE Plasma 6, SESSION=openbox: Openbox-Sitzung)
#   aether-desktop check     Voraussetzungen prüfen (Ausgabe KEY=VALUE)
#   aether-desktop diagnose  Desktop-Diagnose (Umgebung, Prozesse, Sockets, Bibliotheken,
#                            Starttest grafischer Programme gegen die laufende Sitzung)
#   aether-desktop gltest    Grafik-Selbsttest: Prüfbild mit VirGL (falls vtest.sock da) und llvmpipe
#
# Grafik der Anwendungen (ADR-044): RENDER=virgl lässt Mesa (GALLIUM_DRIVER=virpipe) über den
# VirGL-Server der App ($D/vtest.sock) auf der Android-GPU rendern; ohne Socket oder mit
# RENDER=software rendert llvmpipe. KWin, Xwayland und Xvnc rendern immer in Software.
#
# Aufbau KDE Plasma (ADR-043): kwin_wayland mit virtuellem Ausgang und Software-Rendering
# (llvmpipe; /dev/udmabuf wird von libaether-udmabuf.so nachgebildet, Android gibt Apps
# weder DRM-Render-Node noch udmabuf), Xwayland für X11-Programme, startplasma-wayland
# ohne systemd. aether-plasma-bridge holt die Bilder über KWins ScreenShot2-Schnittstelle,
# gibt Eingaben über KWins EIS-Schnittstelle (libei) weiter und stellt sie als RFB-Server
# auf demselben Unix-Socket bereit (0600, VNC-Passwort).
#
# Aufbau Openbox (ADR-030..032): TigerVNC (Xvnc) als X-Server, nur über einen Unix-Socket im
# Display-Verzeichnis erreichbar (Modus 0600, VNC-Passwort, kein TCP, kein
# abstrakter Socket), D-Bus-Sitzungsbus ohne systemd, Openbox als
# Fenstermanager, tint2 als Taskleiste, KDE-Anwendungen als X11-Clients.
#
# Die App steuert die Sitzung über Dateien im Display-Verzeichnis:
#   session.conf  Einstellungen (von der App geschrieben, wird nur gelesen)
#   vnc.passwd    VNC-Passwortdatei (von der App erzeugt, 0600)
#   stop          Anforderung zum geordneten Beenden
#   ready         von diesem Skript geschrieben, sobald der VNC-Socket bereit ist
#   audio.fifo    PCM-Daten der Audio-Brücke (nur mit AUDIO=1)
#   mic.fifo      Mikrofon der App (nur mit AUDIO=1 und MIC=1)
#   launch/*.req  Startanforderungen der App: je Datei eine .desktop-ID (ADR-047)
set -u

D="${AETHER_DISPLAY_DIR:-/run/aether-display}"
CONF_DIR="${XDG_CONFIG_HOME:-$HOME/.config}/aether-desktop"
# Umgebung der laufenden Sitzung für Shells außerhalb der Sitzung (Terminal-Tabs der App
# sind eigene PRoot-Prozessbäume ohne DISPLAY und ohne Zugriff auf $D). Gelesen von
# /etc/profile.d/aether-desktop.sh; enthält das X-Cookie, daher 0600 im Home des Benutzers.
STATE_DIR="$HOME/.local/state/aether-desktop"

log() { printf '[aether-desktop] %s\n' "$*" >&2; }

# ---- Konfiguration (kein "source": nur geprüfte Schlüssel und Werte) ----------
WIDTH=1280 HEIGHT=800 DPI=96 AUDIO=0 KEYMAP=de DISPLAY_NUMBER=1 RENDER=software FPS=30 ANIMATIONS=0 SESSION=openbox
EFFECTS=reduced INDEXING=0 SERVICES=minimal MIC=0
read_config() {
    local file="$D/session.conf" key value
    [ -f "$file" ] || return 0
    while IFS='=' read -r key value; do
        case "$key" in
            WIDTH|HEIGHT) [[ "$value" =~ ^[0-9]{3,4}$ ]] && printf -v "$key" '%s' "$value" ;;
            DPI) [[ "$value" =~ ^[0-9]{2,3}$ ]] && DPI="$value" ;;
            AUDIO) [[ "$value" =~ ^[01]$ ]] && AUDIO="$value" ;;
            KEYMAP) [[ "$value" =~ ^[a-z]{2,3}(\([a-z0-9_]+\))?$ ]] && KEYMAP="$value" ;;
            DISPLAY_NUMBER) [[ "$value" =~ ^[1-9]$ ]] && DISPLAY_NUMBER="$value" ;;
            RENDER) [[ "$value" =~ ^(software|virgl)$ ]] && RENDER="$value" ;;
            FPS) [[ "$value" =~ ^[0-9]{1,2}$ ]] && FPS="$value" ;;
            ANIMATIONS) [[ "$value" =~ ^[01]$ ]] && ANIMATIONS="$value" ;;
            SESSION) [[ "$value" =~ ^(plasma|openbox)$ ]] && SESSION="$value" ;;
            EFFECTS) [[ "$value" =~ ^(off|reduced|full)$ ]] && EFFECTS="$value" ;;
            INDEXING) [[ "$value" =~ ^[01]$ ]] && INDEXING="$value" ;;
            SERVICES) [[ "$value" =~ ^(minimal|full)$ ]] && SERVICES="$value" ;;
            MIC) [[ "$value" =~ ^[01]$ ]] && MIC="$value" ;;
        esac
    done < "$file"
    [ "$WIDTH" -ge 320 ] && [ "$WIDTH" -le 8192 ] || WIDTH=1280
    [ "$HEIGHT" -ge 240 ] && [ "$HEIGHT" -le 8192 ] || HEIGHT=800
    [ "$DPI" -ge 48 ] && [ "$DPI" -le 480 ] || DPI=96
    [ "$FPS" -ge 5 ] && [ "$FPS" -le 60 ] || FPS=30
}

REQUIRED=(Xvnc xauth mcookie setxkbmap xrdb xsetroot dbus-run-session openbox tint2 kded6 dolphin konsole kate systemsettings)
AUDIO_TOOLS=(pulseaudio pactl)
PLASMA_REQUIRED=(dbus-run-session dbus-send kwin_wayland_wrapper startplasma-wayland plasmashell Xwayland
    kwriteconfig6 plasma-apply-lookandfeel kded6 dolphin konsole kate systemsettings cc pkg-config)
PLASMA_LIBS=(libei-1.0 libsystemd libcrypto zlib)
SHARE_DIR=/usr/local/share/aether
CACHE_DIR="${XDG_CACHE_HOME:-$HOME/.cache}/aether-desktop"

check() {
    local missing=() tool
    for tool in "${REQUIRED[@]}"; do command -v "$tool" >/dev/null 2>&1 || missing+=("$tool"); done
    echo "MISSING=${missing[*]}"
    missing=()
    for tool in "${AUDIO_TOOLS[@]}"; do command -v "$tool" >/dev/null 2>&1 || missing+=("$tool"); done
    echo "AUDIO_MISSING=${missing[*]}"
    missing=()
    for tool in "${PLASMA_REQUIRED[@]}"; do command -v "$tool" >/dev/null 2>&1 || missing+=("$tool"); done
    if command -v pkg-config >/dev/null 2>&1; then
        for tool in "${PLASMA_LIBS[@]}"; do pkg-config --exists "$tool" || missing+=("$tool"); done
    fi
    echo "PLASMA_MISSING=${missing[*]}"
    # Hardwarebeschleunigung käme nur mit einem nutzbaren DRM-Render-Node in Frage.
    local node usable=""
    for node in /dev/dri/renderD*; do [ -r "$node" ] && [ -w "$node" ] && usable="$node"; done
    echo "RENDER_NODE=$usable"
    echo "TIGERVNC=$(Xvnc -version 2>&1 | grep -o 'TigerVNC [0-9.]*' | head -1)"
}

# ---- Standardkonfiguration (nur anlegen, Benutzeränderungen bleiben erhalten) ---
write_defaults() {
    mkdir -p "$CONF_DIR" "$HOME/.config"
    [ -f "$CONF_DIR/openbox-rc.xml" ] || cat > "$CONF_DIR/openbox-rc.xml" <<'EOF'
<?xml version="1.0" encoding="UTF-8"?>
<!-- Aether Linux: Openbox-Konfiguration der Desktop-Sitzung (darf angepasst werden). -->
<openbox_config xmlns="http://openbox.org/3.4/rc">
  <focus><focusNew>yes</focusNew><followMouse>no</followMouse></focus>
  <placement><policy>Smart</policy><center>yes</center></placement>
  <theme><name>Clearlooks</name><titleLayout>NLIMC</titleLayout>
    <font place="ActiveWindow"><name>DejaVu Sans</name><size>10</size><weight>bold</weight></font>
    <font place="InactiveWindow"><name>DejaVu Sans</name><size>10</size></font>
  </theme>
  <desktops><number>1</number></desktops>
  <margins><top>0</top><bottom>0</bottom><left>0</left><right>0</right></margins>
  <keyboard>
    <keybind key="A-F4"><action name="Close"/></keybind>
    <keybind key="A-Tab"><action name="NextWindow"/></keybind>
    <keybind key="A-S-Tab"><action name="PreviousWindow"/></keybind>
    <keybind key="W-Up"><action name="ToggleMaximize"/></keybind>
    <keybind key="C-A-t"><action name="Execute"><command>konsole</command></action></keybind>
    <keybind key="W-e"><action name="Execute"><command>dolphin</command></action></keybind>
  </keyboard>
  <mouse>
    <context name="Root">
      <mousebind button="Right" action="Press"><action name="ShowMenu"><menu>root-menu</menu></action></mousebind>
      <mousebind button="Left" action="Press"><action name="ShowMenu"><menu>root-menu</menu></action></mousebind>
    </context>
    <context name="Titlebar">
      <mousebind button="Left" action="Drag"><action name="Move"/></mousebind>
      <mousebind button="Left" action="DoubleClick"><action name="ToggleMaximize"/></mousebind>
      <mousebind button="Left" action="Press"><action name="Focus"/><action name="Raise"/></mousebind>
    </context>
    <context name="Frame">
      <mousebind button="Left" action="Press"><action name="Focus"/><action name="Raise"/></mousebind>
      <mousebind button="A-Left" action="Drag"><action name="Move"/></mousebind>
      <mousebind button="A-Right" action="Drag"><action name="Resize"/></mousebind>
    </context>
    <context name="Client"><mousebind button="Left" action="Press"><action name="Focus"/><action name="Raise"/></mousebind></context>
    <context name="Close"><mousebind button="Left" action="Click"><action name="Close"/></mousebind></context>
    <context name="Maximize"><mousebind button="Left" action="Click"><action name="ToggleMaximize"/></mousebind></context>
    <context name="Iconify"><mousebind button="Left" action="Click"><action name="Iconify"/></mousebind></context>
    <context name="Top"><mousebind button="Left" action="Drag"><action name="Resize"><edge>top</edge></action></mousebind></context>
    <context name="Bottom"><mousebind button="Left" action="Drag"><action name="Resize"><edge>bottom</edge></action></mousebind></context>
    <context name="Left"><mousebind button="Left" action="Drag"><action name="Resize"><edge>left</edge></action></mousebind></context>
    <context name="Right"><mousebind button="Left" action="Drag"><action name="Resize"><edge>right</edge></action></mousebind></context>
    <context name="BLCorner"><mousebind button="Left" action="Drag"><action name="Resize"/></mousebind></context>
    <context name="BRCorner"><mousebind button="Left" action="Drag"><action name="Resize"/></mousebind></context>
    <context name="TLCorner"><mousebind button="Left" action="Drag"><action name="Resize"/></mousebind></context>
    <context name="TRCorner"><mousebind button="Left" action="Drag"><action name="Resize"/></mousebind></context>
  </mouse>
  <menu><file>menu.xml</file></menu>
  <applications>
    <application class="*"><decor>yes</decor></application>
  </applications>
</openbox_config>
EOF
    [ -f "$CONF_DIR/menu.xml" ] || cat > "$CONF_DIR/menu.xml" <<'EOF'
<?xml version="1.0" encoding="UTF-8"?>
<openbox_menu xmlns="http://openbox.org/3.4/menu">
  <menu id="root-menu" label="Aether Linux">
    <item label="Dateien (Dolphin)"><action name="Execute"><command>dolphin</command></action></item>
    <item label="Terminal (Konsole)"><action name="Execute"><command>konsole</command></action></item>
    <item label="Editor (Kate)"><action name="Execute"><command>kate</command></action></item>
    <item label="Systemeinstellungen"><action name="Execute"><command>systemsettings</command></action></item>
    <separator />
    <item label="Openbox neu laden"><action name="Reconfigure" /></item>
  </menu>
</openbox_menu>
EOF
    [ -f "$CONF_DIR/tint2rc" ] || cat > "$CONF_DIR/tint2rc" <<'EOF'
# Aether Linux: Taskleiste der Desktop-Sitzung (darf angepasst werden).
rounded = 0
border_width = 0
background_color = #232629 100
border_color = #232629 0
rounded = 2
border_width = 0
background_color = #3daee9 60
border_color = #3daee9 0
panel_items = LTSC
panel_size = 100% 40
panel_margin = 0 0
panel_padding = 4 2 4
panel_background_id = 1
panel_position = bottom center horizontal
panel_layer = top
strut_policy = follow_size
launcher_padding = 4 4 4
launcher_icon_size = 28
launcher_icon_theme = breeze-dark
launcher_item_app = /usr/share/applications/org.kde.dolphin.desktop
launcher_item_app = /usr/share/applications/org.kde.konsole.desktop
launcher_item_app = /usr/share/applications/org.kde.kate.desktop
launcher_item_app = /usr/share/applications/systemsettings.desktop
taskbar_mode = single_desktop
taskbar_padding = 4 2 4
taskbar_name = 0
task_text = 1
task_icon = 1
task_centered = 0
task_maximum_size = 220 36
task_padding = 6 2 6
task_font = DejaVu Sans 10
task_font_color = #eff0f1 100
task_active_background_id = 2
systray_padding = 4 2 4
systray_icon_size = 22
time1_format = %H:%M
time2_format = %d.%m.%Y
time1_font = DejaVu Sans Bold 10
time2_font = DejaVu Sans 8
clock_font_color = #eff0f1 100
clock_padding = 6 0
EOF
    # KDE-Anwendungen: Breeze, deutsches Layout, keine Dateiindizierung (Leistung).
    [ -f "$HOME/.config/kdeglobals" ] || printf '[General]\nColorScheme=BreezeDark\n\n[Icons]\nTheme=breeze-dark\n\n[KDE]\nwidgetStyle=Breeze\n' > "$HOME/.config/kdeglobals"
    # Animationen folgen dem Leistungsprofil der App: llvmpipe rendert jedes
    # Zwischenbild auf der CPU. Nur dieser eine Schlüssel wird gesetzt.
    if command -v kwriteconfig6 >/dev/null 2>&1; then
        kwriteconfig6 --file kdeglobals --group KDE --key AnimationDurationFactor "$([ "$ANIMATIONS" = 1 ] && echo 1 || echo 0)" ||
            log "AnimationDurationFactor nicht gesetzt"
        # Dateiindizierung (Baloo) folgt der App-Einstellung, Standard aus.
        kwriteconfig6 --file baloofilerc --group "Basic Settings" --key Indexing-Enabled "$([ "$INDEXING" = 1 ] && echo true || echo false)" ||
            log "Indizierung nicht gesetzt"
    fi
}

# Breeze Dark einmalig als Standard (auch für Instanzen, in denen eine ältere Version
# BreezeLight angelegt hat); spätere Änderungen in den Systemeinstellungen bleiben erhalten.
apply_breeze_dark() {
    local marker="$CONF_DIR/breeze-dark-1"
    [ -f "$marker" ] && return 0
    command -v plasma-apply-lookandfeel >/dev/null 2>&1 || return 0
    # Ohne laufende Sitzung: offscreen genügt, geschrieben werden nur Konfigurationsdateien.
    QT_QPA_PLATFORM=offscreen plasma-apply-lookandfeel -a org.kde.breezedark.desktop >> "$D/session.log" 2>&1 &&
    QT_QPA_PLATFORM=offscreen plasma-apply-colorscheme BreezeDark >> "$D/session.log" 2>&1 &&
    kwriteconfig6 --file kdeglobals --group Icons --key Theme breeze-dark &&
    touch "$marker" || log "Breeze Dark konnte nicht gesetzt werden"
}

# ---- KDE Plasma (ADR-043) -----------------------------------------------------------
# Die beiden Hilfsprogramme werden im Gast aus den mitgelieferten Quelltexten gebaut
# (gegen die installierten Bibliotheksversionen); der Name enthält den Quelltext-Hash.
build_helper() {  # build_helper NAME AUSGABE-PRÄFIX COMPILER-ARGUMENTE...
    local name=$1 prefix=$2 hash out; shift 2
    hash=$(sha256sum "$SHARE_DIR/$name.c" | cut -c1-16) || return 1
    out="$CACHE_DIR/$prefix-$hash"
    if [ ! -x "$out" ]; then
        log "Baue $name"
        find "$CACHE_DIR" -maxdepth 1 -name "$prefix-*" -delete 2>/dev/null
        # shellcheck disable=SC2068
        cc -O2 -Wall -o "$out.tmp" "$SHARE_DIR/$name.c" $@ >> "$D/session.log" 2>&1 &&
            chmod 755 "$out.tmp" && mv -f "$out.tmp" "$out" || { rm -f "$out.tmp"; return 1; }
    fi
    printf '%s' "$out"
}

build_plasma_helpers() {
    mkdir -p "$CACHE_DIR" && chmod 700 "$CACHE_DIR" || return 1
    UDMABUF_SHIM=$(build_helper aether-udmabuf libaether-udmabuf.so -shared -fPIC -ldl) || return 1
    PLASMA_BRIDGE=$(build_helper aether-plasma-bridge aether-plasma-bridge \
        "$(pkg-config --cflags --libs libei-1.0 libsystemd libcrypto zlib)") || return 1
}

kw() { kwriteconfig6 --file "$1" --group "$2" --key "$3" "$4"; }

write_plasma_defaults() {
    local layout variant
    # Ohne systemd: plasma_session startet die Dienste selbst (sonst Abbruch beim Login).
    kw startkderc General systemdBoot false
    apply_breeze_dark
    if [ ! -f "$CONF_DIR/plasma-defaults-1" ]; then
        # Tablet mit Touchscreen: Einfachklick öffnet; keine Sperre, kein Ruhezustand
        # (Bildschirm und Energie verwaltet Android), kein Startbildschirm (spart Zeit).
        kw kdeglobals KDE SingleClick true
        kw kscreenlockerrc Daemon Autolock false
        kw kscreenlockerrc Daemon LockOnResume false
        kw ksplashrc KSplash Engine none
        kw ksplashrc KSplash Theme None
        kwriteconfig6 --file powerdevilrc --group AC --group Display --key DimDisplayWhenIdle false
        kwriteconfig6 --file powerdevilrc --group AC --group Display --key TurnOffDisplayWhenIdle false
        kwriteconfig6 --file powerdevilrc --group AC --group SuspendAndShutdown --key AutoSuspendAction 0
        touch "$CONF_DIR/plasma-defaults-1"
    fi
    # Tastaturlayout folgt der App-Einstellung, z. B. "de" oder "de(nodeadkeys)".
    layout=${KEYMAP%%(*} variant=""
    [ "$layout" != "$KEYMAP" ] && variant=${KEYMAP#*(} && variant=${variant%)}
    kw kxkbrc Layout Use true
    kw kxkbrc Layout LayoutList "$layout"
    kw kxkbrc Layout VariantList "$variant"
}

# ---- Plasma-Ressourcenprofil (ADR-046) ---------------------------------------------------
# Effekte von KWin: "heavy" kosten auf llvmpipe pro Bild viel (Weichzeichnen), "light" sind
# Übergänge. off = alle aus, reduced = heavy aus, full = KDE-Standard (Schlüssel gelöscht).
HEAVY_EFFECTS=(blur contrast backgroundcontrast)
LIGHT_EFFECTS=(slidingpopups fadingpopups fade scale squash slide dialogparent dimscreen maximize
    fullscreen frozenapp windowaperture login logout sessionquit fadedesktop startupfeedback kscreen)
# Hintergrunddienste, die in PRoot ohne Nutzen sind: Barrierefreiheit (AT-SPI, kaccess),
# Energieverwaltung (verwaltet Android), Tray-Proxys für alte X11-Programme, Polkit (kein polkitd).
SLIM_AUTOSTART=(at-spi-dbus-bus kaccess powerdevil xembedsniproxy gmenudbusmenuproxy polkit-kde-authentication-agent-1)
# kded-Module ohne Funktion im Container (Spendenhinweis, Zeitzone per Netz, Samba, Proxy-Suche …).
SLIM_KDED=(donationmessage geotimezoned oom_notifier smbwatcher remotenotifier wpad_detector devicenotifications)
SLIM_MARK="X-Aether-Managed=true"

write_plasma_profile() {
    local e name file a11y="$HOME/.local/share/dbus-1/services/org.a11y.Bus.service"
    for e in "${HEAVY_EFFECTS[@]}" "${LIGHT_EFFECTS[@]}"; do
        kwriteconfig6 --file kwinrc --group Plugins --key "${e}Enabled" --delete
    done
    case "$EFFECTS" in
        off) for e in "${HEAVY_EFFECTS[@]}" "${LIGHT_EFFECTS[@]}"; do kw kwinrc Plugins "${e}Enabled" false; done ;;
        reduced) for e in "${HEAVY_EFFECTS[@]}"; do kw kwinrc Plugins "${e}Enabled" false; done ;;
    esac
    mkdir -p "$HOME/.config/autostart" "${a11y%/*}"
    if [ "$SERVICES" = minimal ]; then
        for name in "${SLIM_AUTOSTART[@]}"; do
            file="$HOME/.config/autostart/$name.desktop"
            # Eigene Einträge der Nutzerin oder des Nutzers bleiben unangetastet.
            [ -f "$file" ] && ! grep -qx "$SLIM_MARK" "$file" && continue
            printf '[Desktop Entry]\nType=Application\nName=%s\nHidden=true\n%s\n' "$name" "$SLIM_MARK" > "$file"
        done
        for name in "${SLIM_KDED[@]}"; do kw kded5rc "Module-$name" autoload false; done
        touch "$CONF_DIR/slim-kded"
        # Qt-Programme starten den AT-SPI-Bus per D-Bus-Aktivierung; die Nutzerdatei überdeckt
        # die des Systems und lässt die Aktivierung sofort scheitern (Programme laufen ohne).
        [ -f "$a11y" ] && ! grep -qx "# $SLIM_MARK" "$a11y" ||
            printf '# %s\n[D-BUS Service]\nName=org.a11y.Bus\nExec=/bin/false\n' "$SLIM_MARK" > "$a11y"
    else
        grep -lx "$SLIM_MARK" "$HOME"/.config/autostart/*.desktop 2>/dev/null | xargs -r rm -f
        [ -f "$a11y" ] && grep -qx "# $SLIM_MARK" "$a11y" && rm -f "$a11y"
        if [ -f "$CONF_DIR/slim-kded" ]; then
            for name in "${SLIM_KDED[@]}"; do
                kwriteconfig6 --file kded5rc --group "Module-$name" --key autoload --delete
            done
            rm -f "$CONF_DIR/slim-kded"
        fi
    fi
}

# Skalierung aus der DPI der App: 96 dpi = 1, in Viertelschritten, höchstens 3.
plasma_scale() {
    local quarters=$(( (DPI * 4 + 48) / 96 ))
    [ "$quarters" -lt 4 ] && quarters=4
    [ "$quarters" -gt 12 ] && quarters=12
    printf '%d.%02d' $(( quarters / 4 )) $(( quarters % 4 * 25 ))
}

# Läuft unter dbus-run-session: KWin (Wayland-Compositor mit Xwayland) und die Bild-/Eingabebrücke.
plasma_inner() {
    read_config
    local scale kwin_pid bridge_pid i
    scale=$(plasma_scale)
    echo $$ > "$D/session.pid"
    if [ "$AUDIO" = 1 ]; then start_audio; fi
    # Logische Größe: KWin rechnet --width/--height mal --scale in Bildpunkte um.
    LD_PRELOAD="$UDMABUF_SHIM" kwin_wayland_wrapper --virtual \
        --width "$(awk -v w="$WIDTH" -v s="$scale" 'BEGIN { printf "%d", w / s }')" \
        --height "$(awk -v h="$HEIGHT" -v s="$scale" 'BEGIN { printf "%d", h / s }')" \
        --scale "$scale" --xwayland --no-lockscreen --exit-with-session="$0 plasma-session" &
    kwin_pid=$!
    "$PLASMA_BRIDGE" "$D/vnc.sock" "$D/vnc.passwd" Virtual-0 "$FPS" "$scale" >> "$D/bridge.log" 2>&1 &
    bridge_pid=$!
    stop_plasma() {
        log "Plasma wird abgemeldet"
        dbus-send --session --dest=org.kde.Shutdown /Shutdown org.kde.Shutdown.logout >/dev/null 2>&1
        for i in $(seq 1 20); do kill -0 "$kwin_pid" 2>/dev/null || break; sleep 0.5; done
        kill -TERM "$kwin_pid" "$bridge_pid" 2>/dev/null
    }
    trap 'stop_plasma' TERM INT HUP
    while kill -0 "$kwin_pid" 2>/dev/null && kill -0 "$bridge_pid" 2>/dev/null; do wait -n; done
    kill -TERM "$kwin_pid" "$bridge_pid" 2>/dev/null
    wait
}

# Von KWin gestartet (WAYLAND_DISPLAY, DISPLAY und XAUTHORITY gesetzt).
plasma_session() {
    local i
    # plasma_session startet keinen eigenen KWin, wenn der Wrapper schon am Bus ist.
    for i in $(seq 1 240); do
        dbus-send --session --print-reply --dest=org.freedesktop.DBus / org.freedesktop.DBus.NameHasOwner \
            string:org.kde.KWinWrapper 2>/dev/null | grep -q true && break
        sleep 0.5
    done
    # Aus dem Terminal gestartete Programme nutzen Xwayland (der Wayland-Socket liegt im
    # Display-Verzeichnis, das Terminal-Tabs nicht sehen).
    export XDG_CURRENT_DESKTOP=KDE KDE_FULL_SESSION=true KDE_SESSION_VERSION=6
    read_config
    app_gl_env  # erst hier: KWin selbst bleibt beim Software-Rendering
    QT_QPA_PLATFORM=xcb XDG_SESSION_TYPE=x11 publish_environment
    unset LD_PRELOAD  # nur KWin und Xwayland brauchen die Nachbildung
    exec startplasma-wayland
}

# ---- innerer Teil der Openbox-Sitzung (läuft unter dbus-run-session) ---------------
inner() {
    read_config
    publish_environment
    if [ "$AUDIO" = 1 ]; then start_audio; fi
    kded6 >> "$D/session.log" 2>&1 &
    tint2 -c "$CONF_DIR/tint2rc" >> "$D/session.log" 2>&1 &
    exec openbox --config-file "$CONF_DIR/openbox-rc.xml"
}

# OpenGL der Anwendungen (ADR-044); fehlt der VirGL-Socket, bleibt es bei llvmpipe.
app_gl_env() {
    export LIBGL_ALWAYS_SOFTWARE=1
    if [ "$RENDER" = virgl ] && [ -S "$D/vtest.sock" ]; then
        export GALLIUM_DRIVER=virpipe VTEST_SOCKET_NAME="$D/vtest.sock"
        log "Grafik: VirGL (Android-GPU über den VirGL-Server der App)"
    else
        [ "$RENDER" = virgl ] && log "VirGL-Server nicht erreichbar – Software-Rendering (llvmpipe)"
        export GALLIUM_DRIVER=llvmpipe
        unset VTEST_SOCKET_NAME
    fi
}

# Schreibt $STATE_DIR/env (nach dbus-run-session, erst dann ist die Bus-Adresse bekannt).
publish_environment() {
    local var
    mkdir -p "$STATE_DIR" && chmod 700 "$STATE_DIR" || { log "$STATE_DIR nicht anlegbar"; return 0; }
    cp "$XAUTHORITY" "$STATE_DIR/xauthority.new" && mv -f "$STATE_DIR/xauthority.new" "$STATE_DIR/xauthority"
    {
        echo "# Von aether-desktop geschrieben: Umgebung der laufenden Desktop-Sitzung."
        printf 'export XAUTHORITY=%q\n' "$STATE_DIR/xauthority"
        for var in DISPLAY DBUS_SESSION_BUS_ADDRESS XDG_SESSION_TYPE XDG_CURRENT_DESKTOP KDE_FULL_SESSION \
            KDE_SESSION_VERSION QT_QPA_PLATFORM XCURSOR_THEME LIBGL_ALWAYS_SOFTWARE GALLIUM_DRIVER; do
            printf 'export %s=%q\n' "$var" "${!var:-}"
        done
        # Terminal-Tabs sehen das Display-Verzeichnis und damit vtest.sock nicht.
        [ "${GALLIUM_DRIVER:-}" != virpipe ] || echo "export GALLIUM_DRIVER=llvmpipe"
    } > "$STATE_DIR/env.new" && mv -f "$STATE_DIR/env.new" "$STATE_DIR/env"
}

# Audio-Brücke (optional): PulseAudio ohne Sitzungsmanager und ohne Netzwerk-
# Module; einziger Ausgang ist eine FIFO im privaten Display-Verzeichnis, die die
# App liest (s16le, 48 kHz, Stereo). PipeWire+WirePlumber wurde verworfen:
# WirePlumber lief ohne systemd/logind dauerhaft mit 100 % CPU (ADR-030).
start_audio() {
    local i conf="$D/pulse.pa"
    rm -f "$D/audio.fifo" "$D/mic.fifo"
    # Pipe-Sink: feste Latenz 21 ms (PIPE_BUF); suspend-on-idle lässt die App ohne Ton pausieren.
    {
        echo "load-module module-native-protocol-unix auth-cookie-enabled=1"
        echo "load-module module-pipe-sink file=$D/audio.fifo sink_name=aether format=s16le rate=48000 channels=2 use_system_clock_for_timing=yes sink_properties=device.description=Aether-Audio"
        echo "set-default-sink aether"
        if [ "$MIC" = 1 ]; then
            echo "load-module module-pipe-source file=$D/mic.fifo source_name=aether_mic format=s16le rate=48000 channels=1 source_properties=device.description=Android-Mikrofon"
            echo "set-default-source aether_mic"
        fi
        echo "load-module module-suspend-on-idle timeout=1"
    } > "$conf"
    pulseaudio -n -F "$conf" --daemonize=no --exit-idle-time=-1 --use-pid-file=no \
        --realtime=no --high-priority=no --log-target=stderr >> "$D/audio.log" 2>&1 &
    for i in $(seq 1 60); do pactl info >/dev/null 2>&1 && break; sleep 1; done
    if pactl list short sinks 2>/dev/null | grep -q aether; then
        log "Audio-Brücke aktiv ($D/audio.fifo)"
    else
        log "Audio-Brücke konnte nicht eingerichtet werden (siehe audio.log)"
    fi
}

# ---- äußerer Teil -------------------------------------------------------------
XVNC_PID="" SESSION_PID=""

shutdown_session() {
    log "Sitzung wird beendet"
    local i pid
    # Plasma: erst geordnet abmelden (plasma_inner), damit Anwendungen speichern können.
    pid=$(cat "$D/session.pid" 2>/dev/null)
    if [[ "$pid" =~ ^[0-9]+$ ]] && kill -TERM "$pid" 2>/dev/null; then
        for i in $(seq 1 30); do kill -0 "$SESSION_PID" 2>/dev/null || break; sleep 0.5; done
    fi
    [ -n "$SESSION_PID" ] && kill -TERM "$SESSION_PID" 2>/dev/null
    # Anwendungen bekommen beim Ende des X-Servers ihr Verbindungsende.
    [ -n "$XVNC_PID" ] && kill -TERM "$XVNC_PID" 2>/dev/null
    for i in $(seq 1 50); do
        { [ -z "$XVNC_PID" ] || ! kill -0 "$XVNC_PID" 2>/dev/null; } &&
        { [ -z "$SESSION_PID" ] || ! kill -0 "$SESSION_PID" 2>/dev/null; } && break
        sleep 0.2
    done
    [ -n "$SESSION_PID" ] && kill -KILL "$SESSION_PID" 2>/dev/null
    [ -n "$XVNC_PID" ] && kill -KILL "$XVNC_PID" 2>/dev/null
    rm -rf "$D/ready" "$D/vnc.sock" "$D/stop" "$D/audio.fifo" "$D/mic.fifo" "$D/pulse.pa" "$D/session.pid" "$D/launch" \
        "$STATE_DIR/env" "$STATE_DIR/xauthority"
    [ -n "$XVNC_PID" ] && rm -f "/tmp/.X${DISPLAY_NUMBER}-lock" "/tmp/.X11-unix/X${DISPLAY_NUMBER}"
}

# Wartet auf das Ende der Sitzung oder die Stop-Anforderung der App.
# ---- Programme aus der App starten (ADR-047) -----------------------------------------
# Die App legt $D/launch/<zufall>.req mit einer .desktop-ID an. Gestartet wird hier, im
# Prozessbaum der Sitzung: gleiche Display-, D-Bus-, Audio- und Grafikumgebung wie im Menü.
# Nur IDs aus den Anwendungsverzeichnissen, kein Befehl aus der App; gio wertet Exec aus.
launch_pending() {
    local req id file dir
    for req in "$D"/launch/*.req; do
        [ -f "$req" ] || return 0
        [ -f "$STATE_DIR/env" ] || return 0  # Sitzung noch nicht fertig: später
        id=$(head -c 256 "$req"); rm -f "$req"
        if [[ ! "$id" =~ ^[A-Za-z0-9][A-Za-z0-9._+-]*\.desktop$ ]]; then
            log "Ungültige Startanforderung verworfen"; continue
        fi
        file=""
        for dir in "$HOME/.local/share/applications" /usr/local/share/applications /usr/share/applications; do
            [ -f "$dir/$id" ] && { file="$dir/$id"; break; }
        done
        mkdir -p "$D/apps"
        if [ -z "$file" ]; then
            echo "$id ist nicht installiert" > "$D/apps/$id.log"; log "Anwendung $id nicht gefunden"; continue
        fi
        log "Starte $id"
        (
            # shellcheck disable=SC1091
            . "$STATE_DIR/env"
            app_gl_env >/dev/null 2>&1
            export XDG_RUNTIME_DIR="$D/xdg"
            cd "$HOME" && exec setsid gio launch "$file"
        ) > "$D/apps/$id.log" 2>&1 < /dev/null &
    done
}

watch_session() {
    while :; do
        [ -f "$D/stop" ] && break
        launch_pending
        [ -z "$XVNC_PID" ] || kill -0 "$XVNC_PID" 2>/dev/null || { log "Xvnc wurde beendet"; break; }
        kill -0 "$SESSION_PID" 2>/dev/null || { log "Sitzung wurde beendet"; break; }
        sleep 0.5
    done
    shutdown_session
}

plasma() {
    local missing i
    missing=$(check | sed -n 's/^PLASMA_MISSING=//p')
    [ -z "$missing" ] || { log "Fehlende Programme für KDE Plasma: $missing"; exit 3; }
    rm -f "$D/ready" "$D/stop" "$D/vnc.sock" "$D/session.pid" "$STATE_DIR/env" "$STATE_DIR/xauthority"
    write_defaults
    write_plasma_defaults
    write_plasma_profile
    # Größenänderungen zur Laufzeit (eigene Modi, ADR-045) speichert KWin hier; sonst gälte beim
    # nächsten Start die alte Größe statt der aus session.conf.
    rm -f "${XDG_CONFIG_HOME:-$HOME/.config}/kwinoutputconfig.json"
    build_plasma_helpers || { log "Hilfsprogramme für Plasma nicht gebaut (siehe session.log)"; exit 4; }

    export XDG_RUNTIME_DIR="$D/xdg"
    mkdir -p "$XDG_RUNTIME_DIR" && chmod 700 "$XDG_RUNTIME_DIR"
    export QT_FORCE_STDERR_LOGGING=1 XCURSOR_THEME=breeze_cursors AETHER_DISPLAY_DIR="$D" UDMABUF_SHIM PLASMA_BRIDGE
    : > "$D/bridge.log"
    dbus-run-session -- "$0" plasma-inner >> "$D/session.log" 2>&1 &
    SESSION_PID=$!
    trap 'shutdown_session; exit 0' TERM INT HUP
    # Die Brücke öffnet den Socket nach dem ersten Bild von KWin.
    for i in $(seq 1 600); do
        [ -S "$D/vnc.sock" ] && break
        kill -0 "$SESSION_PID" 2>/dev/null || { log "Plasma-Sitzung ist beendet (siehe session.log, bridge.log)"; shutdown_session; exit 5; }
        sleep 0.5
    done
    [ -S "$D/vnc.sock" ] || { log "Plasma liefert kein Bild (siehe bridge.log)"; shutdown_session; exit 5; }
    touch "$D/ready"
    log "KDE Plasma bereit (${WIDTH}x${HEIGHT}, Skalierung $(plasma_scale), ${FPS} fps, Audio=$AUDIO, Effekte=$EFFECTS, Dienste=$SERVICES, Indizierung=$INDEXING)"
    watch_session
}

session() {
    umask 077
    [ -d "$D" ] || { log "Display-Verzeichnis $D fehlt"; exit 2; }
    [ -f "$D/vnc.passwd" ] || { log "VNC-Passwortdatei fehlt"; exit 2; }
    read_config
    if [ "$SESSION" = plasma ]; then plasma; return; fi
    local missing
    missing=$(check | sed -n 's/^MISSING=//p')
    [ -z "$missing" ] || { log "Fehlende Programme: $missing"; exit 3; }
    rm -f "$D/ready" "$D/stop" "$D/vnc.sock" "/tmp/.X${DISPLAY_NUMBER}-lock" "/tmp/.X11-unix/X${DISPLAY_NUMBER}" \
        "$STATE_DIR/env" "$STATE_DIR/xauthority"
    write_defaults

    export XDG_RUNTIME_DIR="$D/xdg"
    mkdir -p "$XDG_RUNTIME_DIR" && chmod 700 "$XDG_RUNTIME_DIR"
    export XAUTHORITY="$D/xauthority"
    : > "$XAUTHORITY"
    xauth -q -f "$XAUTHORITY" add ":$DISPLAY_NUMBER" . "$(mcookie)" || { log "xauth fehlgeschlagen"; exit 4; }

    # -rfbport -1: kein TCP-Port; -nolisten tcp/local: weder TCP noch abstrakter
    # Unix-Socket für X11 (abstrakte Sockets wären für andere Android-Apps sichtbar).
    Xvnc ":$DISPLAY_NUMBER" -geometry "${WIDTH}x${HEIGHT}" -depth 24 -dpi "$DPI" \
        -desktop "Aether Linux" -auth "$XAUTHORITY" \
        -rfbport -1 -rfbunixpath "$D/vnc.sock" -rfbunixmode 0600 \
        -SecurityTypes VncAuth -PasswordFile "$D/vnc.passwd" \
        -nolisten tcp -nolisten local -AcceptSetDesktopSize=1 \
        -AcceptCutText=1 -SendCutText=1 -SetPrimary=0 -SendPrimary=0 \
        -FrameRate="$FPS" \
        > "$D/xvnc.log" 2>&1 &
    XVNC_PID=$!
    trap 'shutdown_session; exit 0' TERM INT HUP

    local i
    for i in $(seq 1 300); do
        [ -S "$D/vnc.sock" ] && [ -S "/tmp/.X11-unix/X${DISPLAY_NUMBER}" ] && break
        kill -0 "$XVNC_PID" 2>/dev/null || { log "Xvnc ist beendet (siehe xvnc.log)"; exit 5; }
        sleep 0.2
    done
    [ -S "$D/vnc.sock" ] || { log "Xvnc-Socket nicht bereit"; shutdown_session; exit 5; }

    export DISPLAY=":$DISPLAY_NUMBER"
    setxkbmap "$KEYMAP" >> "$D/session.log" 2>&1 || log "Tastaturlayout $KEYMAP nicht gesetzt"
    xsetroot -solid '#1b1e20' -cursor_name left_ptr >> "$D/session.log" 2>&1
    printf 'Xft.dpi: %s\nXcursor.theme: breeze_cursors\nXcursor.size: %s\n' "$DPI" "$(( 24 * DPI / 96 ))" | xrdb -merge

    export XDG_SESSION_TYPE=x11 XDG_CURRENT_DESKTOP=KDE KDE_FULL_SESSION=true KDE_SESSION_VERSION=6 \
        QT_QPA_PLATFORM=xcb QT_FORCE_STDERR_LOGGING=1 XCURSOR_THEME=breeze_cursors
    app_gl_env
    export AETHER_DISPLAY_DIR="$D"
    dbus-run-session -- "$0" inner >> "$D/session.log" 2>&1 &
    SESSION_PID=$!
    touch "$D/ready"
    log "Openbox-Sitzung bereit (${WIDTH}x${HEIGHT}, ${DPI} dpi, ${FPS} fps, Animationen=$ANIMATIONS, Audio=$AUDIO)"
    watch_session
}

# ---- Diagnose -------------------------------------------------------------------
# Läuft in einem eigenen PRoot-Prozessbaum (wie ein Terminal-Tab) mit eingebundenem
# Display-Verzeichnis. Nur lesend, bis auf den Starttest: der startet jedes Programm
# mit der veröffentlichten Sitzungsumgebung, wartet auf ein Fenster und beendet es.
TEST_APPS=(xterm konsole dolphin kate qtdiag6)
APP_TIMEOUT="${AETHER_DIAG_APP_TIMEOUT:-45}"

# ---- Grafik-Selbsttest (ADR-044) --------------------------------------------------------
# Baut aether-gltest und rendert dasselbe Prüfbild mit VirGL und mit llvmpipe; die App wertet aus.
gltest() {
    local bin
    mkdir -p "$CACHE_DIR" && chmod 700 "$CACHE_DIR" || exit 1
    command -v cc >/dev/null || { echo "GLTEST_BUILD=fehlgeschlagen (cc fehlt: Desktop-Pakete installieren)"; exit 4; }
    bin=$(build_helper aether-gltest aether-gltest -lEGL -lGLESv2) ||
        { echo "GLTEST_BUILD=fehlgeschlagen (siehe session.log)"; exit 4; }
    echo "GLTEST_BUILD=ok"
    if [ -S "$D/vtest.sock" ]; then
        LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=virpipe VTEST_SOCKET_NAME="$D/vtest.sock" timeout 300 "$bin" 2>&1 | sed 's/^/VIRGL /'
    else
        echo "VIRGL GLTEST=fehlgeschlagen (kein VirGL-Server-Socket)"
    fi
    LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe timeout 300 "$bin" 2>&1 | sed 's/^/LLVMPIPE /'
    return 0
}

section() { printf '\n== %s\n' "$*"; }

window_ids() {  # Fenster-IDs mit WM_CLASS (eine pro Zeile)
    command -v xwininfo >/dev/null 2>&1 || return 1
    xwininfo -root -tree 2>/dev/null | sed -n 's/^ *\(0x[0-9a-f]*\) .*(\(".*"\)).*/\1 \2/p'
}

launch_test() {
    local app=$1 log pid i rc before after status
    command -v "$app" >/dev/null 2>&1 || { echo "$app: nicht installiert"; return; }
    log=$(mktemp) before=$(window_ids | cut -d' ' -f1 | sort)
    case "$app" in
        qtdiag6) setsid "$app" -platform xcb > "$log" 2>&1 < /dev/null & ;;
        *) setsid "$app" > "$log" 2>&1 < /dev/null & ;;
    esac
    pid=$! status=""
    for i in $(seq 1 "$APP_TIMEOUT"); do
        sleep 1
        after=$(window_ids | sort | join -v2 <(echo "$before") - 2>/dev/null | grep -i "\"$app\"" | head -1)
        [ -n "$after" ] && { status="Fenster nach ${i} s: $after"; break; }
        if ! kill -0 "$pid" 2>/dev/null; then
            wait "$pid"; rc=$?
            status="beendet nach ${i} s mit Code $rc"
            [ "$app" = qtdiag6 ] && [ "$rc" = 0 ] && status="$status (qtdiag6 beendet sich nach der Ausgabe – erwartet)"
            break
        fi
    done
    if [ -z "$status" ]; then
        if window_ids >/dev/null; then status="kein Fenster nach ${APP_TIMEOUT} s, Prozess läuft noch"
        else status="läuft nach ${APP_TIMEOUT} s (Fenster nicht prüfbar: xwininfo fehlt)"; fi
    fi
    { kill -TERM -- "-$pid"; sleep 1; kill -KILL -- "-$pid"; wait "$pid"; } 2>/dev/null
    echo "$app: $status"
    if [ "$app" = qtdiag6 ]; then grep -m8 -E 'Platform|platform|Qt |xcb|error|Error' "$log" | sed 's/^/    /'
    else tail -n 25 "$log" | sed 's/^/    /'; fi
    rm -f "$log"
}

diagnose() {
    local env_file="$STATE_DIR/env" app lib n
    section "Sitzungsumgebung ($env_file)"
    if [ -r "$env_file" ]; then
        grep -v '^#' "$env_file" | sed 's/^export //'
        # shellcheck disable=SC1090
        . "$env_file"
    else
        echo "fehlt – keine laufende Desktop-Sitzung (oder eine ältere App-Version hat sie gestartet)"
    fi
    echo "XDG_RUNTIME_DIR=${XDG_RUNTIME_DIR:-} (im Terminal ungesetzt; Qt nutzt dann /tmp/runtime-$(id -un))"
    section "Benutzer und Limits"
    id; ulimit -a 2>&1 | grep -E 'processes|open files|virtual memory|stack'
    section "Prozesse (alle der App sichtbaren; Android-Phantom-Grenze 32 gilt für alle zusammen)"
    n=$(ps -e --no-headers 2>/dev/null | wc -l)
    echo "Anzahl: $n"
    ps -eo pid,ppid,stat,etime,rss,args --sort=pid 2>&1 | cut -c1-160 | head -100
    section "X11-Sockets und Display-Verzeichnis"
    ls -la /tmp/.X11-unix 2>&1
    ls -la "$D" 2>&1 | grep -v -E 'vnc\.passwd'
    ls -la "$STATE_DIR" 2>&1
    section "X-Server"
    if [ -n "${DISPLAY:-}" ] && command -v xdpyinfo >/dev/null 2>&1; then
        xdpyinfo 2>&1 | grep -E -m12 'name of display|version number|vendor|dimensions|resolution|depths|number of extensions|MIT-SHM|unable|Authorization'
        xdpyinfo -queryExtensions 2>&1 | grep -E -m3 'MIT-SHM|GLX|DRI3'
    elif [ -n "${DISPLAY:-}" ]; then
        echo "xdpyinfo fehlt (pacman -S xorg-xdpyinfo)"
    else
        echo "kein DISPLAY"
    fi
    section "D-Bus"
    if [ -n "${DBUS_SESSION_BUS_ADDRESS:-}" ]; then
        dbus-send --session --print-reply --dest=org.freedesktop.DBus / org.freedesktop.DBus.ListNames 2>&1 |
            grep -o '"[^"]*"' | tr '\n' ' ' | cut -c1-600; echo
    else
        echo "keine Bus-Adresse"
    fi
    section "Qt-Plattform-Plugins"
    ls /usr/lib/qt6/plugins/platforms 2>&1
    lib=/usr/lib/qt6/plugins/platforms/libqxcb.so
    [ -e "$lib" ] && { ldd "$lib" 2>&1 | grep -E 'not found' || echo "libqxcb.so: alle Abhängigkeiten gefunden"; }
    section "Programme und fehlende Bibliotheken"
    check
    for app in "${TEST_APPS[@]}" Xvnc openbox tint2 kded6; do
        if command -v "$app" >/dev/null 2>&1; then
            lib=$(ldd "$(command -v "$app")" 2>&1 | grep -E 'not found' | tr '\n' ' ')
            echo "$app: $(command -v "$app")${lib:+ – FEHLEND: $lib}"
        else
            echo "$app: nicht installiert"
        fi
    done
    section "KDE Plasma (Sitzungsart laut session.conf: $(sed -n 's/^SESSION=//p' "$D/session.conf" 2>/dev/null))"
    pacman -Q plasma-workspace plasma-desktop kwin xorg-xwayland libei 2>&1
    ls -la "$CACHE_DIR" 2>&1
    command -v fastfetch >/dev/null 2>&1 && fastfetch --pipe -s GPU:OpenGL 2>/dev/null | head -3
    section "Protokolle der Sitzung (Ende)"
    # Wiederholte Meldungen nur einmal (z. B. PipeWire fehlt – erwartet, ADR-030).
    tail -n 400 "$D/session.log" 2>&1 | grep -v -i -E 'password|passwd|secret|token' | awk '!seen[$0]++' | tail -n 60
    section "Xvnc-Protokoll (Ende, nur Openbox-Sitzung)"
    tail -n 20 "$D/xvnc.log" 2>&1
    section "Plasma-Brücke (Ende, nur Plasma-Sitzung)"
    tail -n 20 "$D/bridge.log" 2>&1
    section "Starttest grafischer Programme (je höchstens ${APP_TIMEOUT} s)"
    if [ -z "${DISPLAY:-}" ]; then echo "übersprungen: keine laufende Sitzung"; return 0; fi
    for app in "${TEST_APPS[@]}"; do launch_test "$app"; done
}

case "${1:-}" in
    session) session ;;
    inner) inner ;;
    plasma-inner) plasma_inner ;;
    plasma-session) plasma_session ;;
    check) check ;;
    diagnose) diagnose ;;
    gltest) gltest ;;
    *) echo "Aufruf: aether-desktop session|check|diagnose" >&2; exit 64 ;;
esac
