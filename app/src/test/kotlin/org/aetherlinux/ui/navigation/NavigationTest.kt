package org.aetherlinux.ui.navigation

import android.view.KeyEvent
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationTest {
    @Test
    fun layoutFollowsWindowSize() {
        // Tablet quer / hoch (Alexa Tablet 12 Pro: ca. 1280×800 dp)
        assertEquals(NavLayout.SIDEBAR, navLayoutFor(1280.dp, 800.dp))
        assertEquals(NavLayout.RAIL, navLayoutFor(800.dp, 1280.dp))
        // Split-Screen: Hälfte eines Tablets quer
        assertEquals(NavLayout.RAIL, navLayoutFor(640.dp, 800.dp))
        // Telefon hoch, schmales Split-Fenster
        assertEquals(NavLayout.BOTTOM_BAR, navLayoutFor(400.dp, 800.dp))
        assertEquals(NavLayout.BOTTOM_BAR, navLayoutFor(320.dp, 500.dp))
        // Telefon quer / niedriges Fenster: keine untere Leiste
        assertEquals(NavLayout.RAIL, navLayoutFor(560.dp, 360.dp))
        // Breit, aber sehr niedrig: Seitenleiste wäre zu gedrängt
        assertEquals(NavLayout.RAIL, navLayoutFor(1280.dp, 400.dp))
    }

    @Test
    fun shortcutsNeedCtrlAndLeftAlt() {
        val ctrlAlt = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON or KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        assertEquals(Destination.DASHBOARD, NavigationShortcuts.destinationFor(KeyEvent.KEYCODE_1, ctrlAlt))
        assertEquals(Destination.FILES, NavigationShortcuts.destinationFor(KeyEvent.KEYCODE_5, ctrlAlt))
        assertEquals(Destination.SETTINGS, NavigationShortcuts.destinationFor(KeyEvent.KEYCODE_6, ctrlAlt))
        assertNull(NavigationShortcuts.destinationFor(KeyEvent.KEYCODE_7, ctrlAlt))
        // Ohne Strg, nur Alt, oder mit AltGr: kein Kürzel
        assertNull(NavigationShortcuts.destinationFor(KeyEvent.KEYCODE_1, KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON))
        assertNull(NavigationShortcuts.destinationFor(KeyEvent.KEYCODE_1, KeyEvent.META_CTRL_ON))
        val altGr = KeyEvent.META_CTRL_ON or KeyEvent.META_ALT_ON or KeyEvent.META_ALT_RIGHT_ON
        assertNull(NavigationShortcuts.destinationFor(KeyEvent.KEYCODE_2, altGr))
        assertNull(NavigationShortcuts.destinationFor(KeyEvent.KEYCODE_2, ctrlAlt or KeyEvent.META_META_ON))
        assertEquals("Strg+Alt+5", NavigationShortcuts.label(Destination.FILES))
    }
}
