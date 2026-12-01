package com.pointlessapps.filman

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.google.android.gms.tasks.Tasks
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.UpdateAvailability
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateHelperTest {

    @Test
    fun `checkForUpdate sets available and popup when update available and not dismissed`() = runTest {
        val context = mockk<Context>(relaxed = true)
        val info = mockk<AppUpdateInfo>(relaxed = true) {
            every { updateAvailability() } returns UpdateAvailability.UPDATE_AVAILABLE
        }
        val manager = mockk<AppUpdateManager>(relaxed = true) {
            every { appUpdateInfo } returns Tasks.forResult(info)
        }

        val helper = AppUpdateHelper(context) { manager }
        helper.checkForUpdate()

        assertTrue(helper.isUpdateAvailable.value)
        assertTrue(helper.shouldShowPopup.value)

        helper.dismissPopupForSession()
        assertTrue(helper.isUpdateAvailable.value)
        assertFalse(helper.shouldShowPopup.value)

        helper.checkForUpdate()
        assertFalse(helper.shouldShowPopup.value)
    }

    @Test
    fun `triggerUpdate starts immediate flow when allowed`() = runTest {
        val context = mockk<Context>(relaxed = true)
        val activity = mockk<ComponentActivity>(relaxed = true)
        val launcher = mockk<ActivityResultLauncher<IntentSenderRequest>>(relaxed = true)
        val info = mockk<AppUpdateInfo>(relaxed = true) {
            every { updateAvailability() } returns UpdateAvailability.UPDATE_AVAILABLE
            every { isUpdateTypeAllowed(AppUpdateType.IMMEDIATE) } returns true
        }
        val manager = mockk<AppUpdateManager>(relaxed = true) {
            every { appUpdateInfo } returns Tasks.forResult(info)
            every { startUpdateFlowForResult(info, launcher, any<AppUpdateOptions>()) } returns true
        }

        val helper = AppUpdateHelper(context) { manager }
        helper.checkForUpdate()
        helper.triggerUpdate(activity, launcher)

        assertFalse(helper.shouldShowPopup.value)
        verify { manager.startUpdateFlowForResult(info, launcher, any<AppUpdateOptions>()) }
        verify(exactly = 0) { activity.startActivity(any()) }
    }

    @Test
    fun `triggerUpdate falls back to Play Store when immediate flow returns false`() = runTest {
        val context = mockk<Context>(relaxed = true)
        val activity = mockk<ComponentActivity>(relaxed = true) {
            every { packageName } returns "com.pointlessapps.filman"
        }
        val launcher = mockk<ActivityResultLauncher<IntentSenderRequest>>(relaxed = true)
        val info = mockk<AppUpdateInfo>(relaxed = true) {
            every { updateAvailability() } returns UpdateAvailability.UPDATE_AVAILABLE
            every { isUpdateTypeAllowed(AppUpdateType.IMMEDIATE) } returns true
        }
        val manager = mockk<AppUpdateManager>(relaxed = true) {
            every { appUpdateInfo } returns Tasks.forResult(info)
            every { startUpdateFlowForResult(info, launcher, any<AppUpdateOptions>()) } returns false
        }

        val helper = AppUpdateHelper(context) { manager }
        helper.checkForUpdate()
        helper.triggerUpdate(activity, launcher)

        verify { activity.startActivity(any()) }
    }
}
