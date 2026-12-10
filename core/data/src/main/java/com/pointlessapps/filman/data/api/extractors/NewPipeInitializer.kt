package com.pointlessapps.filman.data.api.extractors

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.Localization

/**
 * Initializes NewPipe off the main thread. It is only needed for YouTube searches, so callers
 * `await()` before the first use. When [start] was never called (e.g. in unit tests that
 * initialize NewPipe themselves) `await()` returns immediately.
 */
object NewPipeInitializer {
    @Volatile
    private var ready: CompletableDeferred<Unit>? = null

    fun start(scope: CoroutineScope, client: () -> OkHttpClient) {
        val gate = CompletableDeferred<Unit>()
        synchronized(this) {
            if (ready != null) return
            ready = gate
        }
        scope.launch(Dispatchers.Default) {
            try {
                NewPipe.init(OkHttpDownloader(client()), Localization.DEFAULT)
                gate.complete(Unit)
            } catch (t: Throwable) {
                gate.completeExceptionally(t)
            }
        }
    }

    suspend fun await() {
        ready?.await()
    }
}
