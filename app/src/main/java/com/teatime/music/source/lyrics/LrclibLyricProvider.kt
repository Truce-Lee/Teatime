package com.teatime.music.source.lyrics

import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.source.engine.limitedText
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

@Serializable
private data class LrcLibResponse(
    val id: Long,
    val trackName: String,
    val artistName: String? = null,
    val albumName: String? = null,
    val duration: Double? = null,
    val instrumental: Boolean = false,
    val syncedLyrics: String? = null,
    val plainLyrics: String? = null,
)

class LrclibLyricProvider(okHttpClient: OkHttpClient = HttpClientProvider.client) : LyricSource {
    override val displayName = "LRCLIB"
    private val client = okHttpClient.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()

    override suspend fun searchLyrics(query: LyricQuery): List<LyricCandidate> = withContext(Dispatchers.IO) {
        val results = search(query, false)
        if (results.isEmpty() && query.artist.isNotBlank()) search(query, true) else results
    }

    private suspend fun search(query: LyricQuery, loose: Boolean): List<LyricCandidate> {
        val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder().apply {
            if (loose) addQueryParameter("q", "${query.title} ${query.artist}")
            else {
                addQueryParameter("track_name", query.title)
                if (query.artist.isNotBlank()) addQueryParameter("artist_name", query.artist)
            }
        }.build()
        val request = Request.Builder().url(url).header("User-Agent", "TeatimeMusic (Android)").build()
        val body = suspendCancellableCoroutine<String> { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = cont.resumeWith(Result.failure(e))
                override fun onResponse(call: Call, response: Response) {
                    cont.resumeWith(runCatching {
                        response.use {
                            check(it.isSuccessful) { "LRCLIB HTTP ${it.code}" }
                            it.body!!.limitedText()
                        }
                    })
                }
            })
        }
        return HttpClientProvider.json.decodeFromString<List<LrcLibResponse>>(body).mapNotNull {
            val candidate = LyricCandidate(it.id.toString(), it.trackName, it.artistName.orEmpty(), it.albumName.orEmpty(),
                ((it.duration ?: 0.0) * 1000).toLong(), it.instrumental, it.syncedLyrics, it.plainLyrics)
            candidate.takeIf { c -> c.instrumental || c.content != null }
        }
    }
}
