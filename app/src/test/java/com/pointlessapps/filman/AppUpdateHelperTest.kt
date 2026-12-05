package com.pointlessapps.filman

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateHelperTest {

    private fun clientReturning(code: Int, jsonBody: String): OkHttpClient {
        val request = Request.Builder().url("http://localhost:8787/api/app-version").build()
        val response = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("OK")
            .body(jsonBody.toResponseBody("application/json".toMediaType()))
            .build()
        val call = mockk<Call> {
            every { execute() } returns response
        }
        return mockk {
            every { newCall(any()) } returns call
        }
    }

    @Test
    fun `checkForUpdate sets available and popup when remote versionCode is newer`() = runTest {
        val context = mockk<Context>(relaxed = true)
        val helper = AppUpdateHelper(
            context = context,
            okHttpClient = clientReturning(
                200,
                """{"ok":true,"versionCode":130,"versionName":"2.61"}""",
            ),
            baseUrl = "http://localhost:8787",
            currentVersionCode = 129,
            currentVersionName = "2.60",
        )

        helper.checkForUpdate()

        assertTrue(helper.isUpdateAvailable.value)
        assertTrue(helper.shouldShowPopup.value)

        helper.dismissPopupForSession()
        assertTrue(helper.isUpdateAvailable.value)
        assertFalse(helper.shouldShowPopup.value)
    }

    @Test
    fun `checkForUpdate stays false when remote versionCode matches current`() = runTest {
        val context = mockk<Context>(relaxed = true)
        val helper = AppUpdateHelper(
            context = context,
            okHttpClient = clientReturning(
                200,
                """{"ok":true,"versionCode":130,"versionName":"2.61"}""",
            ),
            baseUrl = "http://localhost:8787",
            currentVersionCode = 130,
            currentVersionName = "2.61",
        )

        helper.checkForUpdate()

        assertFalse(helper.isUpdateAvailable.value)
        assertFalse(helper.shouldShowPopup.value)
    }

    @Test
    fun `triggerUpdate opens Play Store and hides popup`() = runTest {
        val context = mockk<Context>(relaxed = true) {
            every { packageName } returns "com.pointlessapps.filman"
        }
        val helper = AppUpdateHelper(
            context = context,
            okHttpClient = clientReturning(
                200,
                """{"ok":true,"versionCode":130,"versionName":"2.61"}""",
            ),
            baseUrl = "http://localhost:8787",
            currentVersionCode = 129,
            currentVersionName = "2.60",
        )

        helper.checkForUpdate()
        helper.triggerUpdate(context)

        assertFalse(helper.shouldShowPopup.value)
        verify { context.startActivity(any()) }
    }
}
