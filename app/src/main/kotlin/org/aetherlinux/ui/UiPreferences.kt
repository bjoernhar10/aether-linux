package org.aetherlinux.ui

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Bedienzustand, der App-Neustarts überdauert: die vom Nutzer gewählte
 * „aktive“ Instanz für Übersicht, Dateien und Schnellaktionen.
 */
interface UiPreferences {
    val activeInstanceId: StateFlow<String?>
    fun setActiveInstance(id: String?)

    /** Wurde der Einrichtungsassistent beim ersten Start schon einmal gezeigt? */
    val setupWizardShown: Boolean
    fun markSetupWizardShown()
}

class SharedUiPreferences(context: Context) : UiPreferences {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val _active = MutableStateFlow(prefs.getString(KEY_ACTIVE, null))
    override val activeInstanceId: StateFlow<String?> = _active.asStateFlow()

    override fun setActiveInstance(id: String?) {
        _active.value = id
        prefs.edit { putString(KEY_ACTIVE, id) }
    }

    override val setupWizardShown: Boolean get() = prefs.getBoolean(KEY_WIZARD, false)

    override fun markSetupWizardShown() = prefs.edit { putBoolean(KEY_WIZARD, true) }

    companion object {
        const val FILE = "ui"
        private const val KEY_ACTIVE = "active_instance"
        const val KEY_WIZARD = "setup_wizard_shown"
    }
}

/** Für Tests und Vorschauen. */
class InMemoryUiPreferences(initial: String? = null, override var setupWizardShown: Boolean = true) : UiPreferences {
    private val _active = MutableStateFlow(initial)
    override val activeInstanceId: StateFlow<String?> = _active.asStateFlow()
    override fun setActiveInstance(id: String?) { _active.value = id }
    override fun markSetupWizardShown() { setupWizardShown = true }
}
