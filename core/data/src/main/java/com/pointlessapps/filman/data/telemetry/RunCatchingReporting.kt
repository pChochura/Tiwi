package com.pointlessapps.filman.data.telemetry

import kotlin.coroutines.cancellation.CancellationException

/**
 * Like [runCatching], but a cancelled coroutine stays cancelled and every other failure is reported
 * through [Diag.e] (IO failures are aggregated, the rest become issues) instead of disappearing.
 */
inline fun <T> runCatchingReporting(tag: String, message: String, block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Diag.e(tag, message, e)
        Result.failure(e)
    }
