package com.teatime.music.source.lyrics

import com.teatime.music.domain.model.Track
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

@Serializable
data class LyricQuery(
    val title: String,
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0,
    val clipDurationMs: Long = 0,
)

@Serializable
data class LyricCandidate(
    val id: String,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0,
    val instrumental: Boolean = false,
    val syncedLyrics: String? = null,
    val plainLyrics: String? = null,
) {
    val content get() = syncedLyrics?.takeIf { it.isNotBlank() } ?: plainLyrics?.takeIf { it.isNotBlank() }
    val kind get() = when {
        instrumental -> "纯音乐"
        !syncedLyrics.isNullOrBlank() -> "同步"
        !plainLyrics.isNullOrBlank() -> "文本"
        else -> "待加载"
    }
}

interface LyricSource {
    val displayName: String
    suspend fun searchLyrics(query: LyricQuery): List<LyricCandidate>
    suspend fun resolveLyrics(candidate: LyricCandidate): String? = candidate.content
}

/** Keep the actual provider, not a plugin-supplied source ID, with each result. */
data class LyricMatch(
    val source: LyricSource,
    val candidate: LyricCandidate,
    val score: Int,
    val clipRelative: Boolean,
)

object TrackMetadataParser {
    private val badge = Regex("""(?i)[【\[(]\s*(?:P\s*\d+|Official\s+(?:Music\s+)?(?:Video|MV|Audio)|(?:4K|8K|高清|超清|无损|官方|修复|MV|HD|音质|\s)+)\s*[】\])]""")
    private val noise = Regex("""(?i)\s*(?:官方MV|高清无损音质|高清完整版|超清|高清|无损音质|官方音乐视频|\bOfficial\s+(?:Music\s+)?(?:Video|MV|Audio)|\bMV|\b4K)\s*$""")
    private val quoted = Regex("""^(.+?)\s*[《「『](.+?)[》」』](.*)$""")
    private val partNumber = Regex("""(?i)[【\[]P\s*\d+[】\]]""")
    private val versionSuffix = Regex("""(?i)^(?:live|cover|remix|instrumental|acoustic|tv[ -]?size|full version|现场|翻唱|伴奏|完整版)(?:\s.*)?$""")
    private val separator = Regex("""\s+[-–—]\s+""")
    private val unknown = Regex("""(?i)^(?:未知.*|<unknown>|unknown(?: artist)?)$""")
    private val spaces = Regex("""\s+""")
    private val punctuation = Regex("""[^\p{L}\p{N}]+""")

    fun key(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase().replace(punctuation, "")

    fun clean(value: String): String {
        var title = Normalizer.normalize(value.take(512), Normalizer.Form.NFKC)
            .replace(badge, " ").replace(spaces, " ").trim()
        while (true) {
            val next = title.replace(noise, "").trim()
            if (next == title || next.isBlank()) return title
            title = next
        }
    }

    fun parse(track: Track): LyricQuery {
        var title = clean(track.title)
        var artist = track.artist.trim().take(256).takeUnless { unknown.matches(it) }.orEmpty()
        val quote = quoted.matchEntire(title)
        val parts = title.split(separator, limit = 2)
        if (quote != null) {
            artist = quote.groupValues[1].trimEnd(' ', '-', '–', '—')
            title = (quote.groupValues[2] + " " + quote.groupValues[3]).trim()
        } else if (parts.size == 2 && !versionSuffix.matches(parts[1])) {
            val reversed = key(parts[1]) == key(artist) ||
                (key(parts[0]) != key(artist) && partNumber.containsMatchIn(track.title))
            title = parts[if (reversed) 0 else 1]
            artist = parts[if (reversed) 1 else 0]
        }
        val end = track.trimEndMs.takeIf { it > track.trimStartMs } ?: track.durationMs
        val clip = if (track.trimStartMs > 0 || track.trimEndMs > 0) (end - track.trimStartMs).coerceAtLeast(0) else 0
        return LyricQuery(title, artist, track.album.take(256), track.durationMs, clip)
    }
}

object LyricRanking {
    private val versions = listOf(
        "\\blive\\b|现场", "\\bcover\\b|翻唱", "\\bremix\\b|混音", "instrumental|伴奏|纯音乐|off vocal",
        "tv[ -]?size|电视版", "full version|完整版", "acoustic|不插电", "加速|sped up", "降速|slowed",
    ).map { Regex(it, RegexOption.IGNORE_CASE) }
    private fun tags(title: String) = versions.filter { it.containsMatchIn(title) }

    fun score(query: LyricQuery, source: LyricSource, candidate: LyricCandidate): LyricMatch {
        val title = TrackMetadataParser.clean(candidate.title)
        val expected = TrackMetadataParser.clean(query.title)
        val song = TrackMetadataParser.key(expected)
        val other = TrackMetadataParser.key(title)
        val artist = TrackMetadataParser.key(query.artist)
        val artistMatch = artist.isNotEmpty() && artist == TrackMetadataParser.key(candidate.artist)
        val exact = song.isNotEmpty() && song == other
        val partial = minOf(song.length, other.length) >= 2 && (song.contains(other) || other.contains(song))
        val conflicting = tags(expected) != tags(title)
        val duration = candidate.durationMs.coerceAtLeast(0)
        val hasTime = duration > 0 && (query.durationMs > 0 || query.clipDurationMs > 0)
        fun difference(ms: Long) = if (ms > 0) abs(ms - duration) else Long.MAX_VALUE
        val delta = minOf(difference(query.durationMs), difference(query.clipDurationMs))
        val clip = hasTime && difference(query.clipDurationMs) < difference(query.durationMs)
        var points = if (exact) 45 else if (partial) 28 else 0
        var total = 50
        if (!conflicting) points += 5
        if (artist.isNotEmpty()) {
            total += 25
            if (artistMatch) points += 25
        }
        if (hasTime) {
            total += 20
            points += when {
                delta <= 2000 -> 20
                delta <= 5000 -> 16
                delta <= 10000 -> 9
                else -> 0
            }
        }
        if (query.album.isNotBlank() && candidate.album.isNotBlank()) {
            total += 5
            if (TrackMetadataParser.key(query.album) == TrackMetadataParser.key(candidate.album)) points += 5
        }
        val cap = when {
            !exact || conflicting || (hasTime && delta > 10000) -> 69
            artist.isNotEmpty() && !artistMatch -> 69
            !artistMatch && (!hasTime || delta > 2000) -> 69
            !artistMatch || !hasTime -> 85
            else -> 100
        }
        return LyricMatch(source, candidate, (100.0 * points / total).roundToInt().coerceAtMost(cap), clip)
    }

    fun automatic(matches: List<LyricMatch>): LyricMatch? {
        val first = matches.firstOrNull() ?: return null
        val lead = first.score - (matches.getOrNull(1)?.score ?: 0)
        return first.takeIf { it.score >= 90 || (it.score >= 75 && lead >= 10) }
    }
}
