package org.aetherlinux.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkspaceLayoutTest {

    @Test
    fun `Auswahl ohne Teilung setzt den einzigen Bereich`() {
        val l = WorkspaceLayout().select(3)
        assertEquals(3, l.focusedSession)
        assertEquals(SplitMode.NONE, l.split)
    }

    @Test
    fun `Teilen nutzt eine vorhandene zweite Sitzung und fokussiert sie`() {
        val l = WorkspaceLayout(primary = 1).split(SplitMode.SIDE_BY_SIDE, listOf(1, 2)) { error("keine neue Sitzung nötig") }
        assertEquals(WorkspaceLayout(1, 2, SplitMode.SIDE_BY_SIDE, 1), l)
        assertEquals(2, l.focusedSession)
        assertEquals(1, l.focusOther().focusedSession)
    }

    @Test
    fun `Teilen ohne zweite Sitzung öffnet eine neue`() {
        val l = WorkspaceLayout(primary = 1).split(SplitMode.STACKED, listOf(1)) { 9 }
        assertEquals(9, l.secondary)
        assertEquals(SplitMode.STACKED, l.split)
    }

    @Test
    fun `Tab-Auswahl bei Teilung ersetzt den fokussierten Bereich`() {
        val l = WorkspaceLayout(1, 2, SplitMode.SIDE_BY_SIDE, 0).select(5)
        assertEquals(WorkspaceLayout(5, 2, SplitMode.SIDE_BY_SIDE, 0), l)
        // Bereits sichtbare Sitzung: nur Fokus wechseln
        assertEquals(1, l.select(2).focusedPane)
    }

    @Test
    fun `Schließen räumt das Layout auf`() {
        val split = WorkspaceLayout(1, 2, SplitMode.SIDE_BY_SIDE, 1)
        // Zweiter Bereich geschlossen → Teilung endet
        assertEquals(WorkspaceLayout(1, null, SplitMode.NONE, 0), split.reconcile(listOf(1, 3)))
        // Erster Bereich geschlossen → zweiter rückt auf
        assertEquals(WorkspaceLayout(2, null, SplitMode.NONE, 0), split.reconcile(listOf(2, 3)))
        // Alles geschlossen
        assertEquals(WorkspaceLayout(), split.reconcile(emptyList()))
        // Neue Sitzung ohne Auswahl → letzte offene
        assertEquals(4, WorkspaceLayout().reconcile(listOf(2, 4)).focusedSession)
        assertNull(WorkspaceLayout().reconcile(emptyList()).focusedSession)
    }

    @Test
    fun `Strg+Tab wechselt zyklisch`() {
        val l = WorkspaceLayout(primary = 3)
        assertEquals(1, l.cycle(listOf(1, 2, 3), forward = true).focusedSession)
        assertEquals(2, l.cycle(listOf(1, 2, 3), forward = false).focusedSession)
    }
}
