package com.pointlessapps.filman

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
internal data class AppVersionResponse(
    val ok: Boolean = false,
    val versionCode: Int? = null,
    val versionName: String? = null,
)

internal class AppUpdateHelper(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val baseUrl: String,
    private val apiKey: String = "",
    private val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    private val currentVersionName: String = BuildConfig.VERSION_NAME,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var hasDismissedForSession = false

    private val _isUpdateAvailable = MutableStateFlow(false)
    val isUpdateAvailable: StateFlow<Boolean> = _isUpdateAvailable.asStateFlow()

    private val _shouldShowPopup = MutableStateFlow(false)
    val shouldShowPopup: StateFlow<Boolean> = _shouldShowPopup.asStateFlow()

    suspend fun checkForUpdate() {
        val trimmedBase = baseUrl.trim().trimEnd('/')
        if (trimmedBase.isEmpty()) return

        val remote = withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder()
                    .url("$trimmedBase/api/app-version")
                    .apply {
                        if (apiKey.isNotBlank()) {
                            header("X-Api-Key", apiKey)
                        }
                    }
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val body = response.body?.string().orEmpty()
                    if (body.isBlank()) return@use null
                    json.decodeFromString<AppVersionResponse>(body)
                }
            }.getOrNull()
        } ?: return

        val available = when {
            remote.versionCode != null -> remote.versionCode > currentVersionCode
            remote.versionName != null -> remote.versionName != currentVersionName
            else -> false
        }
        _isUpdateAvailable.value = available
        _shouldShowPopup.value = available && !hasDismissedForSession
    }

    fun dismissPopupForSession() {
        hasDismissedForSession = true
        _shouldShowPopup.value = false
    }

    fun triggerUpdate(context: Context = this.context) {
        _shouldShowPopup.value = false
        openPlayStore(context)
    }

    fun openPlayStore(context: Context = this.context) {
        val packageName = context.packageName
        val marketIntent =
            Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        try {
            context.startActivity(marketIntent)
        } catch (_: ActivityNotFoundException) {
            val webIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=$packageName"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(webIntent) }
        }
    }
}
