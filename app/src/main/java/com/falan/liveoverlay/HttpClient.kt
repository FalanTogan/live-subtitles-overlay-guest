package com.falan.liveoverlay

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * One shared OkHttp client for the whole app: a single connection pool and
 * dispatcher instead of one per component.
 */
object HttpClient {
    val base: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    /** Long-lived SSE connection must not time out while idle. */
    val sse: OkHttpClient by lazy {
        base.newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }
}
