package com.pointlessapps.filman.data.api

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.util.concurrent.TimeUnit

fun createOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(30, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS)
    .followRedirects(true)
    .followSslRedirects(true)
    .retryOnConnectionFailure(true)
    .build()

fun applyPlaybackHeadersToRequest(
    request: Request,
    headers: Map<String, String>,
): Request {
    if (headers.isEmpty()) return request
    val builder = request.newBuilder()
    var changed = false
    for ((name, value) in headers) {
        if (name.isBlank() || value.isBlank()) continue
        builder.header(name, value)
        changed = true
    }
    return if (changed) builder.build() else request
}

fun createPlaybackOkHttpClient(
    headerProvider: () -> Map<String, String>,
): OkHttpClient = createOkHttpClient().newBuilder()
    .protocols(listOf(Protocol.HTTP_1_1))
    .addNetworkInterceptor { chain ->
        chain.proceed(applyPlaybackHeadersToRequest(chain.request(), headerProvider()))
    }
    .build()
