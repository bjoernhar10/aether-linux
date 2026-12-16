package org.aetherlinux.ui.terminal

import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import org.aetherlinux.engine.terminal.HardwareKeyboard
import org.aetherlinux.engine.terminal.TerminalAction
import org.aetherlinux.engine.terminal.TerminalShortcuts

/** Was die Terminal-Ansicht von ihrer Umgebung (Bildschirm, Sitzungsverwaltung) braucht. */
interface TerminalController {
    fun onAction(action: TerminalAction)
    /** Schrittweise Schriftgröße (Pinch-Zoom). */
    fun onZoom(larger: Boolean)
    /** Diese Ansicht wurde angetippt/geklickt und soll den Tastaturfokus bekommen. */
    fun onPaneFocused()
    /** Enter in einer beendeten Sitzung: Tab schließen. */
    fun onCloseFinished()
}

/** Einrast-Modifikatoren der Zusatztasten-Leiste (gelten für den nächsten Tastendruck). */
class ModifierLatches {
    var ctrl = false
    var alt = false
    var shift = false
    var fn = false
    var onChanged: (() -> Unit)? = null

    val any get() = ctrl || alt || shift || fn

    fun clear() {
        if (!any) return
        ctrl = false; alt = false; shift = false; fn = false
        onChanged?.invoke()
    }
}

/**
 * Anbindung der Termux-[TerminalView] an Aether (ADR-028):
 * - Tastenkürzel der App werden über das Zeichen der aktiven Belegung erkannt
 *   (deutsches QWERTZ), alles andere geht unverändert an das Programm.
 * - Mit angeschlossener Hardware-Tastatur wird die Bildschirmtastatur nie
 *   eingeblendet, sonst beim Antippen.
 * - Zurück-Taste bleibt Android-Navigation; Esc ist eine eigene Taste.
 */
class AetherTerminalViewClient(
    private val view: TerminalView,
    var controller: TerminalController,
    val latches: ModifierLatches,
) : TerminalViewClient {

    private val context get() = view.context

    override fun onScale(scale: Float): Float {
        if (scale < 0.9f || scale > 1.1f) {
            controller.onZoom(scale > 1f)
            return 1f
        }
        return scale
    }

    override fun onSingleTapUp(e: MotionEvent) {
        controller.onPaneFocused()
        view.requestFocus()
        if (!HardwareKeyboard.isConnected(context.resources.configuration)) {
            context.getSystemService(InputMethodManager::class.java)?.showSoftInput(view, 0)
        }
    }

    override fun shouldBackButtonBeMappedToEscape() = false

    override fun shouldEnforceCharBasedInput() = true

    override fun shouldUseCtrlSpaceWorkaround() = false

    override fun isTerminalViewSelected() = true

    override fun copyModeChanged(copyMode: Boolean) = Unit

    override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession): Boolean {
        if (!session.isRunning) {
            if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                controller.onCloseFinished()
                return true
            }
            // Beendete Sitzung: nur noch App-Kürzel.
        }
        val action = TerminalShortcuts.resolve(e) ?: return !session.isRunning && !e.isSystem
        if (e.repeatCount == 0) controller.onAction(action)
        return true
    }

    override fun onKeyUp(keyCode: Int, e: KeyEvent): Boolean {
        if (!KeyEvent.isModifierKey(keyCode)) latches.clear()
        return false
    }

    override fun onLongPress(event: MotionEvent): Boolean = false

    override fun readControlKey() = latches.ctrl
    override fun readAltKey() = latches.alt
    override fun readShiftKey() = latches.shift
    override fun readFnKey() = latches.fn

    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession): Boolean {
        // Einrastende Modifikatoren gelten für genau ein Zeichen (Bildschirmtastatur).
        latches.clear()
        return false
    }

    override fun onEmulatorSet() = Unit

    override fun logError(tag: String?, message: String?) { Log.e(tag ?: TAG, message.orEmpty()) }
    override fun logWarn(tag: String?, message: String?) { Log.w(tag ?: TAG, message.orEmpty()) }
    override fun logInfo(tag: String?, message: String?) = Unit
    override fun logDebug(tag: String?, message: String?) = Unit
    override fun logVerbose(tag: String?, message: String?) = Unit
    override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) { Log.e(tag ?: TAG, message, e) }
    override fun logStackTrace(tag: String?, e: Exception?) { Log.e(tag ?: TAG, "error", e) }

    private companion object {
        const val TAG = "AetherTerminalView"
    }
}
