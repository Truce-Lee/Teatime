package com.teatime.music.source.impl

import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.domain.model.AudioStream
import com.teatime.music.domain.model.Playlist
import com.teatime.music.domain.model.Track
import com.teatime.music.source.MusicSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Audius 官方开放音乐平台音源（无需 API Key、完整歌曲 MP3 直链、无防盗链风控）：
 * 拥有海量独立音乐、电子、Lo-Fi、Hip-Hop、Remix 与动漫二创音频。
 */
class AudiusPublicSource(
    private val okHttpClient: OkHttpClient = HttpClientProvider.client,
) : MusicSource {

    companion object {
        const val SOURCE_ID = "audius_public"
        private const val BASE_URL = "https://api.audius.co/v1"
        private const val APP_NAME = "TeatimeMusic"
    }

    override val id: String = SOURCE_ID
    override val displayName: String = "Audius 开放音乐"
    override val description: String = "官方免费开放音乐 API（独立/电子/Lo-Fi/Remix，完整流无风控）"

    override suspend fun searchTracks(query: String, page: Int): List<Track> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        val url = if (trimmed.isEmpty()) {
            "$BASE_URL/tracks/trending".toHttpUrl().newBuilder()
                .addQueryParameter("app_name", APP_NAME)
                .build()
        } else {
            val offset = ((page - 1).coerceAtLeast(0)) * 20
            "$BASE_URL/tracks/search".toHttpUrl().newBuilder()
                .addQueryParameter("query", trimmed)
                .addQueryParameter("limit", "20")
                .addQueryParameter("offset", offset.toString())
                .addQueryParameter("app_name", APP_NAME)
                .build()
        }

        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "TeatimeMusic/0.1 (Android)")
            .build()

        val dataArray = okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Audius HTTP ${resp.code}")
            val text = resp.body?.string().orEmpty()
            val root = HttpClientProvider.json.parseToJsonElement(text).jsonObject
            root["data"] as? JsonArray ?: return@withContext emptyList()
        }

        dataArray.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val trackId = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (trackId.isBlank() || title.isBlank()) return@mapNotNull null

            val user = obj["user"] as? JsonObject
            val artist = user?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                .ifBlank { user?.get("handle")?.jsonPrimitive?.contentOrNull.orEmpty() }
                .ifBlank { "Audius Artist" }
            val artwork = obj["artwork"] as? JsonObject
            val coverUrl = artwork?.get("480x480")?.jsonPrimitive?.contentOrNull
                ?: artwork?.get("150x150")?.jsonPrimitive?.contentOrNull
            val durationSec = obj["duration"]?.jsonPrimitive?.longOrNull ?: 0L
            val genre = obj["genre"]?.jsonPrimitive?.contentOrNull.orEmpty()

            Track(
                sourceId = SOURCE_ID,
                trackId = trackId,
                title = title,
                artist = artist,
                album = genre.ifBlank { "Audius" },
                coverUrl = coverUrl,
                durationMs = durationSec * 1000L,
            )
        }
    }

    override suspend fun searchPlaylists(query: String, page: Int): List<Playlist> = withContext(Dispatchers.IO) {
        val trimmed = query.trim().ifBlank { "lofi" }
        val url = "$BASE_URL/playlists/search".toHttpUrl().newBuilder()
            .addQueryParameter("query", trimmed)
            .addQueryParameter("limit", "15")
            .addQueryParameter("app_name", APP_NAME)
            .build()

        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .build()

        val dataArray = okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Audius HTTP ${resp.code}")
            val text = resp.body?.string().orEmpty()
            val root = HttpClientProvider.json.parseToJsonElement(text).jsonObject
            root["data"] as? JsonArray ?: return@withContext emptyList()
        }

        dataArray.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val pid = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val name = obj["playlist_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (pid.isBlank() || name.isBlank()) return@mapNotNull null
            val artwork = obj["artwork"] as? JsonObject
            val cover = artwork?.get("480x480")?.jsonPrimitive?.contentOrNull
                ?: artwork?.get("150x150")?.jsonPrimitive?.contentOrNull
            val count = obj["track_count"]?.jsonPrimitive?.intOrNull ?: 0
            val desc = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
            Playlist(
                id = pid,
                name = name,
                description = desc.ifBlank { "Audius 歌单 · $count 首" },
                coverUrl = cover,
                sourceId = SOURCE_ID,
                trackCount = count,
                isLocal = false,
            )
        }
    }

    override suspend fun getPlaylistTracks(playlistId: String): List<Track> = withContext(Dispatchers.IO) {
        val url = "$BASE_URL/playlists/$playlistId/tracks".toHttpUrl().newBuilder()
            .addQueryParameter("app_name", APP_NAME)
            .build()
        val req = Request.Builder().url(url).header("Accept", "application/json").build()
        val dataArray = okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Audius HTTP ${resp.code}")
            val text = resp.body?.string().orEmpty()
            val root = HttpClientProvider.json.parseToJsonElement(text).jsonObject
            root["data"] as? JsonArray ?: return@withContext emptyList()
        }
        dataArray.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val trackId = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (trackId.isBlank() || title.isBlank()) return@mapNotNull null
            val user = obj["user"] as? JsonObject
            val artist = user?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Audius Artist" }
            val artwork = obj["artwork"] as? JsonObject
            val cover = artwork?.get("480x480")?.jsonPrimitive?.contentOrNull
                ?: artwork?.get("150x150")?.jsonPrimitive?.contentOrNull
            Track(
                sourceId = SOURCE_ID,
                trackId = trackId,
                title = title,
                artist = artist,
                album = "Audius",
                coverUrl = cover,
                durationMs = (obj["duration"]?.jsonPrimitive?.longOrNull ?: 0L) * 1000L,
            )
        }
    }

    override suspend fun resolveStream(track: Track): AudioStream = AudioStream(
        url = "$BASE_URL/tracks/${track.trackId}/stream?app_name=$APP_NAME",
        mimeType = "audio/mpeg",
        bitrateKbps = 320,
    )
}
