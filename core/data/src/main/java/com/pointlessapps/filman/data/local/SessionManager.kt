package com.pointlessapps.filman.data.local

import android.content.Context
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val Context.sessionDataStore by preferencesDataStore(
    name = "filman_session",
    produceMigrations = { context ->
        listOf(SharedPreferencesMigration(context, "filman_session"))
    },
)

class SessionManager(
    private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val usernameKey = stringPreferencesKey("saved_username")
    private val authTokenKey = stringPreferencesKey("auth_token")
    private val userIdKey = stringPreferencesKey("user_id")
    private val lastSyncTimestampKey = longPreferencesKey("last_sync_timestamp")
    private val onboardingPendingKey = booleanPreferencesKey("onboarding_pending")
    private val onboardingUpdatedAtKey = longPreferencesKey("onboarding_updated_at")
    private val json = Json { ignoreUnknownKeys = true }
    private var onboardingUpdatedAt = 0L

    private val _usernameFlow = MutableStateFlow<String?>(null)
    val usernameFlow: StateFlow<String?> = _usernameFlow.asStateFlow()

    private val _authTokenFlow = MutableStateFlow<String?>(null)
    val authTokenFlow: StateFlow<String?> = _authTokenFlow.asStateFlow()

    private val _lastSyncTimestampFlow = MutableStateFlow(0L)
    val lastSyncTimestampFlow: StateFlow<Long> = _lastSyncTimestampFlow.asStateFlow()

    // Set right after a registration and cleared when the onboarding is finished or skipped (or on
    // logout), so an interrupted onboarding resumes on the next launch.
    private val _onboardingPendingFlow = MutableStateFlow(false)
    val onboardingPendingFlow: StateFlow<Boolean> = _onboardingPendingFlow.asStateFlow()

    init {
        scope.launch {
            val prefs = context.sessionDataStore.data.first()
            _usernameFlow.value = prefs[usernameKey]
            _authTokenFlow.value = prefs[authTokenKey]
            _lastSyncTimestampFlow.value = prefs[lastSyncTimestampKey] ?: 0L
            // Changes made before the stored state was loaded win over the stored ones
            if (onboardingUpdatedAt == 0L) {
                _onboardingPendingFlow.value = prefs[onboardingPendingKey] ?: false
                onboardingUpdatedAt = prefs[onboardingUpdatedAtKey] ?: 0L
            }
        }
    }

    fun setOnboardingPending(pending: Boolean) {
        val updatedAt = synchronized(this) {
            onboardingUpdatedAt = maxOf(System.currentTimeMillis(), onboardingUpdatedAt + 1)
            onboardingUpdatedAt
        }
        _onboardingPendingFlow.value = pending
        persistOnboarding(pending, updatedAt)
    }

    /** Value of the synced preference, or null when onboarding never started for this account. */
    fun onboardingSnapshotForSync(): String? = synchronized(this) {
        if (onboardingUpdatedAt <= 0L) {
            null
        } else {
            json.encodeToString(
                OnboardingSnapshot(_onboardingPendingFlow.value, onboardingUpdatedAt),
            )
        }
    }

    /** Applies the account's onboarding state from another device when it is newer than the local one. */
    fun applyOnboardingSnapshot(encoded: String) {
        val remote = runCatching { json.decodeFromString<OnboardingSnapshot>(encoded) }.getOrNull()
            ?: return
        val applied = synchronized(this) {
            if (remote.updatedAt > onboardingUpdatedAt) {
                onboardingUpdatedAt = remote.updatedAt
                true
            } else {
                false
            }
        }
        if (applied) {
            _onboardingPendingFlow.value = remote.pending
            persistOnboarding(remote.pending, remote.updatedAt)
        }
    }

    private fun persistOnboarding(pending: Boolean, updatedAt: Long) {
        scope.launch {
            context.sessionDataStore.edit {
                if (pending) it[onboardingPendingKey] = true else it.remove(onboardingPendingKey)
                it[onboardingUpdatedAtKey] = updatedAt
            }
        }
    }

    suspend fun clearSession() {
        _authTokenFlow.value = null
        _usernameFlow.value = null
        _lastSyncTimestampFlow.value = 0L
        _onboardingPendingFlow.value = false
        synchronized(this) { onboardingUpdatedAt = 0L }

        withContext(Dispatchers.IO) {
            try {
                context.sessionDataStore.edit {
                    it.remove(authTokenKey)
                    it.remove(userIdKey)
                    it.remove(usernameKey)
                    it.remove(lastSyncTimestampKey)
                    it.remove(onboardingPendingKey)
                    it.remove(onboardingUpdatedAtKey)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun saveAuthToken(
        token: String,
        userId: String? = null,
        username: String? = null,
    ) {
        _authTokenFlow.value = token
        if (username != null) {
            _usernameFlow.value = username
        }
        scope.launch {
            context.sessionDataStore.edit {
                it[authTokenKey] = token
                if (userId != null) it[userIdKey] = userId
                if (username != null) it[usernameKey] = username
            }
        }
    }

    fun updateLastSyncTimestamp(timestamp: Long) {
        _lastSyncTimestampFlow.value = timestamp
        scope.launch {
            context.sessionDataStore.edit {
                it[lastSyncTimestampKey] = timestamp
            }
        }
    }

    fun getAuthToken(): String? = _authTokenFlow.value

    fun getLastSyncTimestamp(): Long = _lastSyncTimestampFlow.value

    fun isLoggedIn(): Boolean = !_authTokenFlow.value.isNullOrBlank()
}

@Serializable
internal data class OnboardingSnapshot(
    val pending: Boolean = false,
    val updatedAt: Long = 0L,
)

/** Key of the onboarding state in the synced `preferences` map. */
const val ONBOARDING_SYNC_PREFERENCE_KEY = "onboarding"
