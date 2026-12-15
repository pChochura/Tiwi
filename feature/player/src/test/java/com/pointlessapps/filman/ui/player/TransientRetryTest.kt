package com.pointlessapps.filman.ui.player

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransientRetryTest {
    @Test
    fun `only dropped connections are retried in place`() {
        assertTrue(isTransientNetworkError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertTrue(isTransientNetworkError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        assertFalse(isTransientNetworkError(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
        assertFalse(isTransientNetworkError(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
        assertFalse(isTransientNetworkError(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))
    }

    @Test
    fun `retry delay backs off and stays bounded`() {
        assertEquals(1_000L, transientRetryDelayMs(0))
        assertEquals(2_000L, transientRetryDelayMs(1))
        assertEquals(4_000L, transientRetryDelayMs(2))
        assertEquals(16_000L, transientRetryDelayMs(99))
    }
}
