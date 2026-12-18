package org.aetherlinux

import android.os.Bundle
import android.view.KeyEvent
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import org.aetherlinux.ui.AetherApp
import org.aetherlinux.ui.desktop.DesktopKeyRouter
import org.aetherlinux.ui.navigation.NavigationShortcuts
import org.aetherlinux.ui.terminal.TerminalKeyRouter
import org.aetherlinux.ui.theme.AetherTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Lautstärketasten regeln die Medienlautstärke (Linux-Audio läuft als USAGE_MEDIA).
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        // Hardware-Tastatur: Ist ein Terminal sichtbar, erhält es Tasten vor dem
        // Compose-Fokussystem (Tab, Pfeile, Esc …, ADR-028). Window.Callback ist
        // der öffentliche Einstiegspunkt (nach der IME-Stufe, vor der View-Hierarchie).
        // Davor: die globalen Bereichskürzel Strg+Alt+1…6 (ADR-036).
        val original = window.callback
        window.callback = object : Window.Callback by original {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean =
                NavigationShortcuts.dispatch(event) ||
                    DesktopKeyRouter.dispatch(event) ||
                    TerminalKeyRouter.dispatch(event) ||
                    original.dispatchKeyEvent(event)
        }
        val container = (application as AetherApplication).container
        setContent {
            AetherTheme {
                AetherApp(container)
            }
        }
    }
}
