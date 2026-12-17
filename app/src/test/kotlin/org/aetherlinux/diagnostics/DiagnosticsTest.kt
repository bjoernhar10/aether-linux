package org.aetherlinux.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DiagnosticsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun redactsValuesAfterSecretKeywords() {
        val text = "PASSWORD=hunter2 token: abc.def\nApiKey = 123 kein geheimnis\nPasswort wird nie protokolliert"
        val redacted = DiagnosticsReport.redact(text)
        assertFalse(redacted.contains("hunter2"))
        assertFalse(redacted.contains("abc.def"))
        assertFalse(redacted.contains("123"))
        assertTrue(redacted.contains("PASSWORD=<entfernt>"))
        // Fließtext ohne = oder : bleibt unverändert.
        assertTrue(redacted.contains("Passwort wird nie protokolliert"))
    }

    @Test fun renderAppliesRedactionAndMarksEmptySections() {
        val out = DiagnosticsReport.render(listOf("Kopf"), listOf(DiagnosticsReport.Section("A", listOf("secret=x")), DiagnosticsReport.Section("B", emptyList())))
        assertEquals("Kopf\n\n== A ==\nsecret=<entfernt>\n\n== B ==\n(leer)\n", out)
    }

    @Test fun tailKeepsLastLinesAndReportsMissingFiles() {
        val f = tmp.newFile("log.txt").apply { writeText((1..10).joinToString("\n")) }
        assertEquals(listOf("… 7 ältere Zeilen ausgelassen", "8", "9", "10"), DiagnosticsReport.tail(f, 3))
        assertEquals(listOf("(nicht vorhanden: fehlt.log)"), DiagnosticsReport.tail(File(tmp.root, "fehlt.log"), 3))
    }

    @Test fun crashLogKeepsNewestReportsOnly() {
        val log = CrashLog(File(tmp.root, "d"), maxReports = 2)
        (1L..4L).forEach { log.recordCrash("main", IllegalStateException("fehler $it"), nowMillis = it * 1000) }
        val names = log.reports().map { it.name }
        assertEquals(listOf("crash-4000.txt", "crash-3000.txt"), names)
        assertTrue(log.reports().first().readText().contains("fehler 4"))
    }

    @Test fun errorLogIsBoundedAndStartsAtEntry() {
        val log = CrashLog(File(tmp.root, "e"), maxErrorBytes = 20_000)
        repeat(40) { log.recordError("Aufgabe $it", RuntimeException("x".repeat(50)), nowMillis = it.toLong()) }
        val text = log.errors()
        assertTrue(text.length <= 20_000)
        assertFalse(text.contains("Aufgabe 0\n"))
        assertTrue(text.startsWith("--- "))
        assertTrue(text.contains("Aufgabe 39"))
        log.clear()
        assertEquals("", log.errors())
        assertTrue(log.reports().isEmpty())
    }

    @Test fun defaultHandlerRecordsAndChains() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        var chained: Throwable? = null
        try {
            Thread.setDefaultUncaughtExceptionHandler { _, e -> chained = e }
            val log = CrashLog(File(tmp.root, "h"))
            log.installAsDefaultHandler()
            val boom = IllegalArgumentException("boom")
            Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), boom)
            assertEquals(boom, chained)
            assertEquals(1, log.reports().size)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
    }
}
