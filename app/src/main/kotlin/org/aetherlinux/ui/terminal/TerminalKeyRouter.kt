package org.aetherlinux.ui.terminal

import android.view.KeyEvent
import com.termux.view.TerminalView
import java.lang.ref.WeakReference

/**
 * Leitet Tastenereignisse der Activity direkt an die aktive Terminal-Ansicht
 * (ADR-028). Ohne diesen Weg verarbeitet das Compose-Fokussystem Tab,
 * Pfeiltasten und Esc teilweise selbst (Fokuswechsel), bevor die eingebettete
 * View sie erhält. `Activity.dispatchKeyEvent` läuft nach der IME-Stufe,
 * Eingabemethoden mit Komposition (z. B. AltGr/Akzente) bleiben also intakt.
 */
object TerminalKeyRouter {
    private var target: WeakReference<TerminalView>? = null

    /** Setzt die Ansicht, die Tasten erhalten soll (fokussierter Bereich). */
    fun attach(view: TerminalView) {
        target = WeakReference(view)
    }

    fun detach(view: TerminalView) {
        if (target?.get() === view) target = null
    }

    /** @return true, wenn das Terminal das Ereignis verarbeitet hat. */
    fun dispatch(event: KeyEvent): Boolean {
        val view = target?.get() ?: return false
        if (!view.isAttachedToWindow || !view.isShown || view.currentSession == null) return false
        // Systemtasten (Zurück, Lautstärke, Home …) behält Android.
        if (event.isSystem && event.keyCode != KeyEvent.KEYCODE_ESCAPE) return false
        if (!view.hasFocus()) view.requestFocus()
        return view.dispatchKeyEvent(event)
    }
}
