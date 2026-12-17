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
}

class SharedUiPreferences(context: Context) : UiPreferences {
    private val prefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
    private val _active = MutableStateFlow(prefs.getString(KEY_ACTIVE, null))
    override val activeInstanceId: StateFlow<String?> = _active.asStateFlow()

    override fun setActiveInstance(id: String?) {
        _active.value = id
        prefs.edit { putString(KEY_ACTIVE, id) }
    }

    private companion object {
        const val KEY_ACTIVE = "active_instance"
    }
}

/** Für Tests und Vorschauen. */
class InMemoryUiPreferences(initial: String? = null) : UiPreferences {
    private val _active = MutableStateFlow(initial)
    override val activeInstanceId: StateFlow<String?> = _active.asStateFlow()
    override fun setActiveInstance(id: String?) { _active.value = id }
}
