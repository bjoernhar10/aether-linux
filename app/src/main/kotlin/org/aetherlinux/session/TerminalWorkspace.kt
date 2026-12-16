package org.aetherlinux.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Anordnung des Terminal-Bereichs. */
enum class SplitMode { NONE, SIDE_BY_SIDE, STACKED }

/**
 * Layout der Terminal-Ansicht: aktiver Tab, optionale Teilung in zwei
 * Bereiche und welcher Bereich die Tastatur hat. Liegt wie die Sitzungen im
 * Anwendungsscope, damit ein Wechsel zu anderen App-Bereichen nichts verliert.
 *
 * Reine Zustandslogik (testbar ohne Android): Sitzungen werden über ihre Id
 * referenziert; [reconcile] räumt nach dem Schließen auf.
 */
data class WorkspaceLayout(
    /** Sitzung im ersten (bzw. einzigen) Bereich. */
    val primary: Int? = null,
    /** Sitzung im zweiten Bereich (nur bei Teilung). */
    val secondary: Int? = null,
    val split: SplitMode = SplitMode.NONE,
    /** 0 = erster Bereich, 1 = zweiter Bereich. */
    val focusedPane: Int = 0,
) {
    val focusedSession: Int? get() = if (split != SplitMode.NONE && focusedPane == 1) secondary else primary

    /** Zeigt [id] im fokussierten Bereich (Tab-Auswahl). */
    fun select(id: Int): WorkspaceLayout = when {
        split == SplitMode.NONE -> copy(primary = id, focusedPane = 0)
        id == primary -> copy(focusedPane = 0)
        id == secondary -> copy(focusedPane = 1)
        focusedPane == 1 -> copy(secondary = id)
        else -> copy(primary = id)
    }

    /**
     * Teilt die Ansicht. [newSession] ist eine frisch geöffnete Sitzung für
     * den zweiten Bereich, falls keine andere offene Sitzung übrig ist.
     */
    fun split(mode: SplitMode, open: List<Int>, newSession: () -> Int?): WorkspaceLayout {
        if (mode == SplitMode.NONE) return copy(split = SplitMode.NONE, secondary = null, focusedPane = 0)
        val first = primary ?: open.lastOrNull() ?: return this
        val second = secondary?.takeIf { it in open && it != first }
            ?: open.lastOrNull { it != first }
            ?: newSession()
            ?: return this
        return copy(primary = first, secondary = second, split = mode, focusedPane = 1)
    }

    fun focusOther(): WorkspaceLayout =
        if (split == SplitMode.NONE) this else copy(focusedPane = 1 - focusedPane)

    /** Passt das Layout an die offenen Sitzungen an (nach Schließen/Öffnen). */
    fun reconcile(open: List<Int>): WorkspaceLayout {
        if (open.isEmpty()) return WorkspaceLayout()
        var p = primary?.takeIf { it in open }
        var s = secondary?.takeIf { it in open }
        if (p == null) {
            // Erster Bereich geschlossen: zweiter rückt auf, Teilung endet.
            p = s ?: open.last()
            s = null
        }
        if (s == p) s = null
        val mode = if (split != SplitMode.NONE && s != null) split else SplitMode.NONE
        val focus = if (mode == SplitMode.NONE) 0 else focusedPane
        return WorkspaceLayout(p, if (mode == SplitMode.NONE) null else s, mode, focus)
    }

    /** Nachbar-Tab für Strg+Tab / Strg+Umschalt+Tab. */
    fun cycle(open: List<Int>, forward: Boolean): WorkspaceLayout {
        val current = focusedSession ?: return this
        val index = open.indexOf(current)
        if (index < 0 || open.size < 2) return this
        val next = open[(index + if (forward) 1 else open.size - 1) % open.size]
        return select(next)
    }
}

class TerminalWorkspace {
    private val _layout = MutableStateFlow(WorkspaceLayout())
    val layout: StateFlow<WorkspaceLayout> = _layout.asStateFlow()

    fun update(transform: (WorkspaceLayout) -> WorkspaceLayout) = _layout.update(transform)
}
