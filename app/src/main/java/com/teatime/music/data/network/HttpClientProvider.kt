package com.teatime.music.data.network

import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

object HttpClientProvider {
    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        prettyPrint = true
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .addNetworkInterceptor { chain ->
            val initial = chain.call().request().url
            val request = chain.request()
            val target = request.url
            val sameOrigin = initial.host == target.host && initial.scheme == target.scheme && initial.port == target.port
            chain.proceed(if (sameOrigin) request else request.newBuilder()
                .removeHeader("Cookie").removeHeader("Authorization").build())
        }
        .build()
}
