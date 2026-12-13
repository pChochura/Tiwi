package com.pointlessapps.filman.data.api

import com.pointlessapps.filman.data.telemetry.IoFailures
import com.pointlessapps.filman.data.telemetry.Telemetry
import com.pointlessapps.filman.data.telemetry.TelemetryLevel
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * Reports failed and slow requests. Successful requests are not logged. Only the host, method, status and
 * duration are recorded, never paths, queries or headers. Failures on [monitoredHosts] (our own stream and
 * sync API) also become events; third-party hosts only leave breadcrumbs.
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
            if (monitored) {
                Telemetry.instance.event("network_failure", TelemetryLevel.WARNING, tags = data - "ms", extras = mapOf("ms" to ms))
            } else {
                IoFailures.record("http", e, host)
            }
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
                if (monitored) {
                    Telemetry.instance.event("http_server_error", TelemetryLevel.WARNING, tags = data - "ms", extras = mapOf("ms" to ms.toString()))
                }
            }

            monitored && response.code >= 400 -> Telemetry.instance.breadcrumb("network", "http_4xx", data)
            ms >= slowThresholdMs -> Telemetry.instance.breadcrumb("network", "slow_request", data)
        }
        return response
    }
}
