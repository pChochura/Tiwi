package com.pointlessapps.filman.data.api

import org.junit.Assert.assertSame
import org.junit.Test

class PlaybackClientSharingTest {
    @Test
    fun `playback clients share one connection pool and dispatcher`() {
        val a = createPlaybackOkHttpClient { mapOf("A" to "1") }
        val b = createPlaybackOkHttpClient { mapOf("B" to "2") }

        assertSame(a.connectionPool, b.connectionPool)
        assertSame(a.dispatcher, b.dispatcher)
    }

    @Test
    fun `derived clients share the pool of the app client`() {
        val derived = NetworkClient.derived { }
        assertSame(NetworkClient.okHttpClient.connectionPool, derived.connectionPool)
    }
}
