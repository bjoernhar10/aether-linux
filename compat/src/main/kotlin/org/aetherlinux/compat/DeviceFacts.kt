package org.aetherlinux.compat

/**
 * Alle Eingangsdaten der Kompatibilitätsprüfung. Reine Daten – die
 * Bewertung ([CompatibilityEvaluator]) ist dadurch auf dem Host testbar.
 * `null` bedeutet „nicht ermittelbar“.
 */
data class DeviceFacts(
    val sdkInt: Int,
    val release: String,
    val manufacturer: String,
    val model: String,
    val supportedAbis: List<String>,
    val pageSizeBytes: Long?,
    val totalRamBytes: Long?,
    val availableStorageBytes: Long?,
    val developerOptionsEnabled: Boolean?,
    val ignoringBatteryOptimizations: Boolean?,
)
