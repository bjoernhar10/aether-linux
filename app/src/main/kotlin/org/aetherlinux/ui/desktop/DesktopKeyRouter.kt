package org.aetherlinux.ui.desktop

import android.view.KeyEvent
import java.lang.ref.WeakReference

/**
 * Leitet Tasten der Activity an den sichtbaren Desktop-Viewer, bevor das
 * Compose-Fokussystem Tab, Pfeile oder Esc selbst verwendet (wie
 * TerminalKeyRouter, ADR-028/031).
 */
object DesktopKeyRouter {
    private var target: WeakReference<DesktopView>? = null

    fun attach(view: DesktopView) {
        target = WeakReference(view)
    }

    fun detach(view: DesktopView) {
        if (target?.get() === view) target = null
    }

    fun dispatch(event: KeyEvent): Boolean {
        val view = target?.get() ?: return false
        if (!view.isAttachedToWindow || !view.isShown) return false
        // Zurück, Home, Lautstärke … behält Android.
        if (event.isSystem && event.keyCode != KeyEvent.KEYCODE_ESCAPE) return false
        if (!view.hasFocus()) view.requestFocus()
        return view.handleKey(event)
    }
}
