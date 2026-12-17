#!/bin/bash
# Von Aether Linux erzeugt – wird bei jedem Start überschrieben (ADR-030..032).
#
# aether-desktop: grafische Sitzung im Gast.
#   aether-desktop session   Sitzung starten und bis zum Ende laufen lassen
#   aether-desktop check     Voraussetzungen prüfen (Ausgabe KEY=VALUE)
#
# Aufbau: TigerVNC (Xvnc) als X-Server, nur über einen Unix-Socket im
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
set -u

D="${AETHER_DISPLAY_DIR:-/run/aether-display}"
CONF_DIR="${XDG_CONFIG_HOME:-$HOME/.config}/aether-desktop"

log() { printf '[aether-desktop] %s\n' "$*" >&2; }

# ---- Konfiguration (kein "source": nur geprüfte Schlüssel und Werte) ----------
WIDTH=1280 HEIGHT=800 DPI=96 AUDIO=0 KEYMAP=de DISPLAY_NUMBER=1 RENDER=software FPS=30 ANIMATIONS=0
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
            RENDER) [[ "$value" =~ ^(software)$ ]] && RENDER="$value" ;;
            FPS) [[ "$value" =~ ^[0-9]{1,2}$ ]] && FPS="$value" ;;
            ANIMATIONS) [[ "$value" =~ ^[01]$ ]] && ANIMATIONS="$value" ;;
        esac
    done < "$file"
    [ "$WIDTH" -ge 320 ] && [ "$WIDTH" -le 8192 ] || WIDTH=1280
    [ "$HEIGHT" -ge 240 ] && [ "$HEIGHT" -le 8192 ] || HEIGHT=800
    [ "$DPI" -ge 48 ] && [ "$DPI" -le 480 ] || DPI=96
    [ "$FPS" -ge 5 ] && [ "$FPS" -le 60 ] || FPS=30
}

REQUIRED=(Xvnc xauth mcookie setxkbmap xrdb xsetroot dbus-run-session openbox tint2 kded6 dolphin konsole kate systemsettings)
AUDIO_TOOLS=(pulseaudio pactl)

check() {
    local missing=() tool
    for tool in "${REQUIRED[@]}"; do command -v "$tool" >/dev/null 2>&1 || missing+=("$tool"); done
    echo "MISSING=${missing[*]}"
    missing=()
    for tool in "${AUDIO_TOOLS[@]}"; do command -v "$tool" >/dev/null 2>&1 || missing+=("$tool"); done
    echo "AUDIO_MISSING=${missing[*]}"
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
    [ -f "$HOME/.config/kdeglobals" ] || printf '[General]\nColorScheme=BreezeLight\n\n[Icons]\nTheme=breeze\n\n[KDE]\nwidgetStyle=Breeze\n' > "$HOME/.config/kdeglobals"
    [ -f "$HOME/.config/baloofilerc" ] || printf '[Basic Settings]\nIndexing-Enabled=false\n' > "$HOME/.config/baloofilerc"
    # Animationen folgen dem Leistungsprofil der App: llvmpipe rendert jedes
    # Zwischenbild auf der CPU. Nur dieser eine Schlüssel wird gesetzt.
    if command -v kwriteconfig6 >/dev/null 2>&1; then
        kwriteconfig6 --file kdeglobals --group KDE --key AnimationDurationFactor "$([ "$ANIMATIONS" = 1 ] && echo 1 || echo 0)" ||
            log "AnimationDurationFactor nicht gesetzt"
    fi
}

# ---- innerer Teil (läuft unter dbus-run-session) ---------------------------------
inner() {
    read_config
    if [ "$AUDIO" = 1 ]; then start_audio; fi
    kded6 >> "$D/session.log" 2>&1 &
    tint2 -c "$CONF_DIR/tint2rc" >> "$D/session.log" 2>&1 &
    exec openbox --config-file "$CONF_DIR/openbox-rc.xml"
}

# Audio-Brücke (optional): PulseAudio ohne Sitzungsmanager und ohne Netzwerk-
# Module; einziger Ausgang ist eine FIFO im privaten Display-Verzeichnis, die die
# App liest (s16le, 48 kHz, Stereo). PipeWire+WirePlumber wurde verworfen:
# WirePlumber lief ohne systemd/logind dauerhaft mit 100 % CPU (ADR-030).
start_audio() {
    local i conf="$D/pulse.pa"
    rm -f "$D/audio.fifo"
    {
        echo "load-module module-native-protocol-unix auth-cookie-enabled=1"
        echo "load-module module-pipe-sink file=$D/audio.fifo sink_name=aether format=s16le rate=48000 channels=2 use_system_clock_for_timing=yes sink_properties=device.description=Aether-Audio"
        echo "set-default-sink aether"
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
    [ -n "$SESSION_PID" ] && kill -TERM "$SESSION_PID" 2>/dev/null
    # Anwendungen bekommen beim Ende des X-Servers ihr Verbindungsende.
    [ -n "$XVNC_PID" ] && kill -TERM "$XVNC_PID" 2>/dev/null
    local i
    for i in $(seq 1 50); do
        { [ -z "$XVNC_PID" ] || ! kill -0 "$XVNC_PID" 2>/dev/null; } &&
        { [ -z "$SESSION_PID" ] || ! kill -0 "$SESSION_PID" 2>/dev/null; } && break
        sleep 0.2
    done
    [ -n "$SESSION_PID" ] && kill -KILL "$SESSION_PID" 2>/dev/null
    [ -n "$XVNC_PID" ] && kill -KILL "$XVNC_PID" 2>/dev/null
    rm -f "$D/ready" "$D/vnc.sock" "$D/stop" "$D/audio.fifo" "$D/pulse.pa" "/tmp/.X${DISPLAY_NUMBER}-lock" "/tmp/.X11-unix/X${DISPLAY_NUMBER}"
}

session() {
    umask 077
    [ -d "$D" ] || { log "Display-Verzeichnis $D fehlt"; exit 2; }
    [ -f "$D/vnc.passwd" ] || { log "VNC-Passwortdatei fehlt"; exit 2; }
    read_config
    local missing
    missing=$(check | sed -n 's/^MISSING=//p')
    [ -z "$missing" ] || { log "Fehlende Programme: $missing"; exit 3; }
    rm -f "$D/ready" "$D/stop" "$D/vnc.sock" "/tmp/.X${DISPLAY_NUMBER}-lock" "/tmp/.X11-unix/X${DISPLAY_NUMBER}"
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
        QT_QPA_PLATFORM=xcb QT_FORCE_STDERR_LOGGING=1 XCURSOR_THEME=breeze_cursors \
        LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe
    export AETHER_DISPLAY_DIR="$D"
    dbus-run-session -- "$0" inner >> "$D/session.log" 2>&1 &
    SESSION_PID=$!
    touch "$D/ready"
    log "Sitzung bereit (${WIDTH}x${HEIGHT}, ${DPI} dpi, ${FPS} fps, Animationen=$ANIMATIONS, Audio=$AUDIO)"

    while :; do
        [ -f "$D/stop" ] && break
        kill -0 "$XVNC_PID" 2>/dev/null || { log "Xvnc wurde beendet"; break; }
        kill -0 "$SESSION_PID" 2>/dev/null || { log "Sitzung wurde beendet"; break; }
        sleep 0.5
    done
    shutdown_session
}

case "${1:-}" in
    session) session ;;
    inner) inner ;;
    check) check ;;
    *) echo "Aufruf: aether-desktop session|check" >&2; exit 64 ;;
esac
