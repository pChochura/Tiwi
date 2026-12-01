package com.pointlessapps.filman

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.UpdateAvailability
import com.google.android.play.core.ktx.requestAppUpdateInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class AppUpdateHelper(
    private val context: Context,
    private val appUpdateManagerProvider: () -> AppUpdateManager = {
        AppUpdateManagerFactory.create(context)
    },
) {
    private val appUpdateManager by lazy { appUpdateManagerProvider() }

    private var latestUpdateInfo: AppUpdateInfo? = null
    private var hasDismissedForSession = false

    private val _isUpdateAvailable = MutableStateFlow(false)
    val isUpdateAvailable: StateFlow<Boolean> = _isUpdateAvailable.asStateFlow()

    private val _shouldShowPopup = MutableStateFlow(false)
    val shouldShowPopup: StateFlow<Boolean> = _shouldShowPopup.asStateFlow()

    suspend fun checkForUpdate(
        activity: ComponentActivity? = null,
        launcher: ActivityResultLauncher<IntentSenderRequest>? = null,
    ) {
        val info = runCatching { appUpdateManager.requestAppUpdateInfo() }.getOrNull() ?: return
        latestUpdateInfo = info

        val availability = info.updateAvailability()
        if (availability == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS &&
            activity != null &&
            launcher != null
        ) {
            startImmediateFlowOrFallback(activity, launcher, info)
            return
        }

        val available = availability == UpdateAvailability.UPDATE_AVAILABLE
        _isUpdateAvailable.value = available
        _shouldShowPopup.value = available && !hasDismissedForSession
    }

    fun dismissPopupForSession() {
        hasDismissedForSession = true
        _shouldShowPopup.value = false
    }

    fun triggerUpdate(
        activity: ComponentActivity,
        launcher: ActivityResultLauncher<IntentSenderRequest>,
    ) {
        _shouldShowPopup.value = false
        val info = latestUpdateInfo
        if (info != null && info.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE)) {
            startImmediateFlowOrFallback(activity, launcher, info)
        } else {
            openPlayStore(activity)
        }
    }

    fun openPlayStore(context: Context = this.context) {
        val packageName = context.packageName
        val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName")).apply {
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

    private fun startImmediateFlowOrFallback(
        activity: ComponentActivity,
        launcher: ActivityResultLauncher<IntentSenderRequest>,
        info: AppUpdateInfo,
    ) {
        val started = runCatching {
            appUpdateManager.startUpdateFlowForResult(
                info,
                launcher,
                AppUpdateOptions.defaultOptions(AppUpdateType.IMMEDIATE),
            )
        }.getOrDefault(false)

        if (!started) {
            openPlayStore(activity)
        }
    }
}
