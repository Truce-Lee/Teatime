package com.teatime.music.player

import com.teatime.music.attempt
import com.teatime.music.data.local.LyricTiming
import com.teatime.music.data.repository.LyricRepository
import com.teatime.music.data.repository.LyricResult
import com.teatime.music.domain.model.LyricFile
import com.teatime.music.domain.model.Track
import com.teatime.music.source.lyrics.LyricMatch
import com.teatime.music.source.lyrics.LyricQuery
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LyricState(
    val timing: LyricTiming = LyricTiming(""),
    val result: LyricResult = LyricResult(),
    val loading: Boolean = false,
    val error: String? = null,
)

/** Main-thread playback session. A newer load or manual choice always supersedes the old one. */
class LyricController(private val scope: CoroutineScope, private val repository: LyricRepository) {
    private val mutable = MutableStateFlow(LyricState())
    val state = mutable.asStateFlow()
    private var track: Track? = null
    private var job: Job? = null
    private var automatic = true

    fun start(current: Track?) {
        job?.cancel()
        track = current
        mutable.value = LyricState(LyricTiming(current?.uid.orEmpty()))
        if (current != null) load(current.uid) { repository.load(current) }
    }

    fun onlineChanged() {
        val current = track ?: return
        if (automatic || !mutable.value.loading) start(current)
    }

    private fun load(uid: String, auto: Boolean = true, request: suspend () -> LyricResult) {
        if (track?.uid != uid) return
        job?.cancel()
        automatic = auto
        mutable.update { it.copy(loading = true, error = null) }
        job = scope.launch {
            attempt {
                val timing = repository.timing(uid)
                val result = request()
                LyricState(timing, result)
            }.onSuccess { mutable.value = it }.onFailure { failure ->
                mutable.update { it.copy(loading = false, error = failure.message?.take(100) ?: "加载歌词失败") }
            }
        }
    }

    fun reload(uid: String, unbind: Boolean = false) {
        val current = track ?: return
        load(uid) {
            if (unbind) {
                repository.unbind(uid)
                mutable.update { it.copy(result = LyricResult()) }
            }
            repository.load(current, refresh = true)
        }
    }

    fun select(uid: String, match: LyricMatch) = load(uid, auto = false) { repository.select(uid, match) }

    fun importFile(uid: String, open: () -> InputStream?) = load(uid, auto = false) {
        val text = withContext(Dispatchers.IO) {
            requireNotNull(open()) { "无法读取歌词文件" }.use(LyricFile::read)
        }
        repository.import(uid, text)
    }

    suspend fun search(query: LyricQuery) = repository.search(query)
    suspend fun clearCache() = repository.clearCache()

    fun adjust(timing: LyricTiming) {
        if (track?.uid != timing.uid || mutable.value.loading) return
        mutable.update { it.copy(timing = timing) }
        scope.launch {
            attempt { repository.saveTiming(timing) }.onFailure {
                if (mutable.value.timing == timing) mutable.update { it.copy(error = "未能保存歌词偏移") }
            }
        }
    }
}
