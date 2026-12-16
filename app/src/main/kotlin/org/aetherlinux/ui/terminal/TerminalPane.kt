package org.aetherlinux.ui.terminal

import android.graphics.Typeface
import android.util.TypedValue
import android.view.ContextMenu
import android.view.View
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.view.TerminalView
import org.aetherlinux.engine.terminal.GuestTerminalSession
import org.aetherlinux.engine.terminal.TerminalAction

/**
 * Ein Terminal-Bereich: die Termux-[TerminalView] zeigt [session] an. Die
 * Sitzung lebt unabhängig davon weiter; beim Verlassen der Komposition wird
 * nur der Bildschirm-Listener abgemeldet.
 */
@Composable
fun TerminalPane(
    session: GuestTerminalSession,
    focused: Boolean,
    showFocusFrame: Boolean,
    fontSizeSp: Int,
    typeface: Typeface,
    controller: TerminalController,
    latches: ModifierLatches,
    onViewChanged: (TerminalView?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val holder = remember { PaneHolder() }
    val frame = if (showFocusFrame && focused) MaterialTheme.colorScheme.primary else Color.Transparent

    AndroidView(
        factory = { ctx ->
            holder.controller = controller
            TerminalView(ctx, null).apply {
                isFocusable = true
                isFocusableInTouchMode = true
                keepScreenOn = false
                setTerminalViewClient(AetherTerminalViewClient(this, controller, latches))
                setTextSize(spToPx(this, fontSizeSp))
                setTypeface(typeface)
                setOnCreateContextMenuListener { menu, v, _ -> buildContextMenu(menu, v as TerminalView, holder.controller) }
                // Klick in einen Bereich (auch bei aktivem Maus-Reporting, z. B. tmux) wählt ihn aus.
                setOnFocusChangeListener { _, hasFocus -> if (hasFocus) holder.controller.onPaneFocused() }
                holder.view = this
            }
        },
        update = { view ->
            holder.controller = controller
            (view.mClient as? AetherTerminalViewClient)?.controller = controller
            if (holder.attached !== session) {
                holder.attached?.screenListener = null
                holder.attached = session
                // Startet den Prozess, falls noch nicht geschehen, und passt die Größe an.
                view.attachSession(session.terminal)
            }
            session.screenListener = { view.onScreenUpdated() }
            view.onScreenUpdated()
        },
        onRelease = { view ->
            holder.attached?.screenListener = null
            holder.attached = null
            TerminalKeyRouter.detach(view)
            holder.view = null
        },
        modifier = modifier.border(1.dp, frame),
    )

    // Schriftgröße/-art: neue Renderer-Metriken → neue Zeilen/Spalten → SIGWINCH.
    LaunchedEffect(fontSizeSp) { holder.view?.let { it.setTextSize(spToPx(it, fontSizeSp)) } }
    LaunchedEffect(typeface) { holder.view?.setTypeface(typeface) }

    // Der fokussierte Bereich erhält alle Tasten (Hardware-Tastatur).
    LaunchedEffect(focused, session) {
        val view = holder.view ?: return@LaunchedEffect
        if (focused) {
            TerminalKeyRouter.attach(view)
            view.requestFocus()
            onViewChanged(view)
        }
    }
}

/** Zustand eines Bereichs über Rekompositionen hinweg (keine Compose-States: nur View-Bindung). */
private class PaneHolder {
    var view: TerminalView? = null
    var attached: GuestTerminalSession? = null
    lateinit var controller: TerminalController
}

private fun spToPx(view: View, sp: Int): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp.toFloat(), view.resources.displayMetrics).toInt()

/** Kontextmenü (Rechtsklick mit der Maus, ausgelöst von der TerminalView). */
private fun buildContextMenu(menu: ContextMenu, view: TerminalView, controller: TerminalController) {
    menu.setHeaderTitle("Terminal")
    if (view.isSelectingText) {
        menu.add("Kopieren").setOnMenuItemClickListener { controller.onAction(TerminalAction.COPY); true }
    }
    menu.add("Einfügen").setOnMenuItemClickListener { controller.onAction(TerminalAction.PASTE); true }
    menu.add("Neuer Tab").setOnMenuItemClickListener { controller.onAction(TerminalAction.NEW_TAB); true }
    menu.add("Nebeneinander teilen").setOnMenuItemClickListener { controller.onAction(TerminalAction.SPLIT_SIDE_BY_SIDE); true }
    menu.add("Untereinander teilen").setOnMenuItemClickListener { controller.onAction(TerminalAction.SPLIT_STACKED); true }
}
