package org.aetherlinux.core

/**
 * Minimale Logging-Schnittstelle. Es gibt bewusst keine Implementierung,
 * die Daten das Gerät verlassen lässt (keine Telemetrie, ADR-007).
 */
interface Logger {
    fun debug(tag: String, message: String)
    fun warn(tag: String, message: String, error: Throwable? = null)
}

/** Verwirft alle Meldungen; Standard für Tests. */
object NoOpLogger : Logger {
    override fun debug(tag: String, message: String) = Unit
    override fun warn(tag: String, message: String, error: Throwable?) = Unit
}
