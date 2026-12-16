package org.aetherlinux.compat

import org.aetherlinux.runtime.nativeprobe.ProbeExecutor

fun interface DeviceFactsProvider {
    suspend fun collect(): DeviceFacts
}

/** Führt Faktensammlung und nativen Prototyp-Lauf zusammen und bewertet sie. */
class CompatibilityChecker(
    private val facts: DeviceFactsProvider,
    private val probe: ProbeExecutor,
) {
    suspend fun check(): CompatibilityReport =
        CompatibilityEvaluator.evaluate(facts.collect(), probe.run())
}
