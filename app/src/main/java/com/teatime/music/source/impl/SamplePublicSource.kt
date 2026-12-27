package com.teatime.music.source.impl

import com.teatime.music.domain.model.AudioStream
import com.teatime.music.domain.model.Playlist
import com.teatime.music.domain.model.Track
import com.teatime.music.source.MusicSource

/**
 * 内置示范音源：
 * 提供公开无版权测试音频流与示例歌词，用于冷启动后立即验证
 * 「搜索 → 歌单 → 悬浮条 → 全屏播放页 / 封面取色 / 滚动歌词 / 裁剪 / 后台通知栏」全链路。
 */
class SamplePublicSource : MusicSource {
    override val lyricsOffline = true
    override val id: String = "sample_public"
    override val displayName: String = "内置公开示例源"
    override val description: String = "用于验证播放器核心链路、滚动歌词与后台通知栏的公开测试音源"

    private val catalog = listOf(
        Track(
            sourceId = id,
            trackId = "soundhelix_1",
            title = "Midnight Tea (Demo)",
            artist = "SoundHelix Studio",
            album = "Teatime Sessions Vol.1",
            coverUrl = "https://picsum.photos/seed/teatime1/600/600",
            durationMs = 372_000L,
            extras = mapOf("streamUrl" to "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-1.mp3"),
        ),
        Track(
            sourceId = id,
            trackId = "soundhelix_2",
            title = "Rainy Window Acoustic",
            artist = "SoundHelix Studio",
            album = "Teatime Sessions Vol.1",
            coverUrl = "https://picsum.photos/seed/teatime2/600/600",
            durationMs = 425_000L,
            extras = mapOf("streamUrl" to "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-2.mp3"),
        ),
        Track(
            sourceId = id,
            trackId = "soundhelix_3",
            title = "City Lights Lo-Fi",
            artist = "Ambient Lab",
            album = "Late Night Radio",
            coverUrl = "https://picsum.photos/seed/teatime3/600/600",
            durationMs = 344_000L,
            extras = mapOf("streamUrl" to "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-3.mp3"),
        ),
        Track(
            sourceId = id,
            trackId = "soundhelix_4",
            title = "Warm Vinyl Groove",
            artist = "Ambient Lab",
            album = "Late Night Radio",
            coverUrl = "https://picsum.photos/seed/teatime4/600/600",
            durationMs = 302_000L,
            extras = mapOf("streamUrl" to "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-4.mp3"),
        ),
    )

    private val demoPlaylist = Playlist(
        id = "teatime_demo_featured",
        name = "Teatime 示例试听合集",
        description = "内置公开音频，用于快速体验播放、切歌、歌词与裁剪功能",
        coverUrl = "https://picsum.photos/seed/teatime_cover/600/600",
        sourceId = id,
        trackCount = catalog.size,
        isLocal = false,
    )

    override suspend fun searchTracks(query: String, page: Int): List<Track> {
        if (page > 1) return emptyList()
        if (query.isBlank()) return catalog
        val q = query.trim().lowercase()
        return catalog.filter {
            it.title.lowercase().contains(q) ||
                it.artist.lowercase().contains(q) ||
                it.album.lowercase().contains(q)
        }
    }

    override suspend fun searchPlaylists(query: String, page: Int): List<Playlist> =
        listOf(demoPlaylist)

    override suspend fun getPlaylistTracks(playlistId: String): List<Track> = catalog

    override suspend fun resolveStream(track: Track): AudioStream {
        val url = track.extras["streamUrl"]
            ?: catalog.firstOrNull { it.trackId == track.trackId }?.extras?.get("streamUrl")
            ?: error("未找到音频流地址")
        return AudioStream(
            url = url,
            mimeType = "audio/mpeg",
            bitrateKbps = 192,
        )
    }

    override suspend fun getLyric(track: Track): String =
        """
        [00:00.00]${track.title} - ${track.artist}
        [00:04.00]欢迎使用 Teatime 极简音乐播放器
        [00:10.00]无开屏广告 · 无社交冗余 · 专注听歌体验
        [00:18.00]支持自定义多音源协议与规则扩展
        [00:26.00]支持跳过 MV 片头与片尾时间裁剪
        [00:34.00]点击任意歌词行可直接跳转至对应进度
        [00:44.00]后台播放由 AndroidX Media3 原生接管
        [00:56.00]尽情享受纯粹的音乐时光
        """.trimIndent()
}
