package org.aetherlinux.ui.instance

import org.junit.Assert.assertEquals
import org.junit.Test

class ConfigParsingTest {
    @Test
    fun parsesEnvironmentLines() {
        val (map, errors) = parseEnvironment("EDITOR=vim\n\n# Kommentar\n QT_SCALE_FACTOR=1.5 \nURL=a=b\n")
        assertEquals(mapOf("EDITOR" to "vim", "QT_SCALE_FACTOR" to "1.5", "URL" to "a=b"), map)
        assertEquals(emptyList<String>(), errors)
    }

    @Test
    fun reportsLinesWithoutEquals() {
        val (_, errors) = parseEnvironment("OHNE_WERT\n=x")
        assertEquals(2, errors.size)
    }
}
