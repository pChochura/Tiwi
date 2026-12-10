package com.pointlessapps.filman.debug

import android.util.Log
import okhttp3.Call
import okhttp3.EventListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Debug-only counter of outgoing HTTP calls per host, used for performance baselines.
 *
 * Read it with `adb logcat -s TiwiNet`. A summary is logged on every [logEvery]th call, and on
 * demand through [logSummary]. Wired in AppModules only when `BuildConfig.DEBUG` is true.
 */
class RequestCounter(
    private val logEvery: Int = 10,
    private val log: (String) -> Unit = { Log.i(TAG, it) },
) {
    private val perHost = ConcurrentHashMap<String, AtomicInteger>()
    private val total = AtomicLong()

    fun record(host: String) {
        perHost.getOrPut(host) { AtomicInteger() }.incrementAndGet()
        val n = total.incrementAndGet()
        if (logEvery > 0 && n % logEvery == 0L) logSummary()
    }

    fun total(): Long = total.get()

    fun snapshot(): Map<String, Int> = perHost.mapValues { it.value.get() }

    fun summary(): String {
        val hosts = snapshot().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .joinToString(", ") { "${it.key}=${it.value}" }
        return "requests total=${total()} $hosts".trim()
    }

    fun logSummary() = log(summary())

    fun reset() {
        perHost.clear()
        total.set(0)
    }

    fun eventListenerFactory(): EventListener.Factory = EventListener.Factory {
        object : EventListener() {
            override fun callStart(call: Call) = record(call.request().url.host)
        }
    }

    companion object {
        const val TAG = "TiwiNet"

        val instance = RequestCounter()
    }
}
