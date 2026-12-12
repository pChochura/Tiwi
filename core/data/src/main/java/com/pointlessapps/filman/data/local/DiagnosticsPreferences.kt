package com.pointlessapps.filman.data.local

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Per-device diagnostics settings. Deliberately kept out of [SettingsManager] so they are never synced
 * between devices, and in SharedPreferences so they can be read synchronously before the first frame.
 */
class DiagnosticsPreferences private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, true))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun setEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        _enabled.value = value
    }

    /** Random id generated on this install. Not derived from the account or the hardware. */
    val installId: String by lazy {
        prefs.getString(KEY_INSTALL_ID, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_INSTALL_ID, it).apply()
        }
    }

    companion object {
        @Volatile
        private var instance: DiagnosticsPreferences? = null

        fun get(context: Context): DiagnosticsPreferences =
            instance ?: synchronized(this) {
                instance ?: DiagnosticsPreferences(context).also { instance = it }
            }

        private const val FILE = "diagnostics"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_INSTALL_ID = "install_id"
    }
}
