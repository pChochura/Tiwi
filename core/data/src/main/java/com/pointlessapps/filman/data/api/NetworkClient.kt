package com.pointlessapps.filman.data.api

import com.pointlessapps.filman.config.PLAYER_USER_AGENT
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

object NetworkClient {
    @Volatile
    private var base: OkHttpClient? = null

    /** Shares the connection pool, dispatcher and cache of [base] with this client. Call before first use. */
    fun init(base: OkHttpClient) {
        this.base = base
    }

    val okHttpClient: OkHttpClient by lazy {
        (base?.newBuilder() ?: OkHttpClient.Builder())
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor { chain ->
                val request = chain.request()
                val hasUserAgent = request.header("User-Agent") != null
                val newRequest =
                    if (!hasUserAgent) {
                        request.newBuilder().header("User-Agent", PLAYER_USER_AGENT).build()
                    } else {
                        request
                    }
                chain.proceed(newRequest)
            }.build()
    }

    /**
     * A client with its own timeouts that still shares the connection pool, dispatcher and interceptors
     * (telemetry, user agent) of [okHttpClient], instead of a stand-alone `OkHttpClient()`.
     */
    fun derived(configure: OkHttpClient.Builder.() -> Unit): OkHttpClient =
        okHttpClient.newBuilder().apply(configure).build()
}
