package com.pointlessapps.filman.data.api

import com.pointlessapps.filman.data.telemetry.IoFailures
import com.pointlessapps.filman.data.telemetry.Telemetry
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * Reports failed and slow requests. Successful requests are not logged. Only the host, method, status and
 * duration are recorded, never paths, queries or headers. Every failure leaves a breadcrumb. IO failures, and 5xx responses
 * from [monitoredHosts] (our own stream and sync API), are also counted in the aggregated
 * `io_failures` summary, never one event each.
 */
class TelemetryInterceptor(
    private val monitoredHosts: Set<String>,
    private val slowThresholdMs: Long = 5_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val host = request.url.host
        val monitored = host in monitoredHosts
        val start = clock()
        val response = try {
            chain.proceed(request)
        } catch (e: IOException) {
            val ms = (clock() - start).toString()
            val data = mapOf("host" to host, "method" to request.method, "type" to e::class.java.simpleName, "ms" to ms)
            Telemetry.instance.breadcrumb("network", "io_failure", data)
            IoFailures.record("http", e, host)
            throw e
        }

        val ms = clock() - start
        val data = mapOf(
            "host" to host,
            "method" to request.method,
            "status" to response.code.toString(),
            "ms" to ms.toString(),
        )
        when {
            response.code >= 500 -> {
                Telemetry.instance.breadcrumb("network", "http_5xx", data)
                if (monitored) IoFailures.record("http", "HTTP ${response.code}", host)
            }

            monitored && response.code >= 400 -> Telemetry.instance.breadcrumb("network", "http_4xx", data)
            ms >= slowThresholdMs -> Telemetry.instance.breadcrumb("network", "slow_request", data)
        }
        return response
    }
}
