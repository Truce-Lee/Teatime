package com.teatime.music

import android.app.Application
import com.teatime.music.data.download.AudioDownloadManager
import com.teatime.music.data.local.AppDatabase
import com.teatime.music.data.local.AppPreferences
import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.data.repository.LibraryRepository
import com.teatime.music.player.PlayerController
import com.teatime.music.source.SourceRegistry
import com.teatime.music.source.engine.SourceRule
import com.teatime.music.source.impl.AudiusPublicSource
import com.teatime.music.source.impl.LocalDeviceSource
import com.teatime.music.source.impl.RadioBrowserSource
import com.teatime.music.source.impl.SamplePublicSource
import com.teatime.music.source.lyrics.LrclibLyricProvider
import com.teatime.music.source.repo.RuleRepositoryClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class AppContainer(application: Application) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: AppDatabase = AppDatabase.build(application)
    val appPreferences: AppPreferences = AppPreferences(application)
    val libraryRepository: LibraryRepository = LibraryRepository(database.libraryDao())
    val localDeviceSource: LocalDeviceSource = LocalDeviceSource(application)
    val lyricProvider: LrclibLyricProvider = LrclibLyricProvider(HttpClientProvider.client)
    val ruleRepositoryClient: RuleRepositoryClient = RuleRepositoryClient(HttpClientProvider.client)
    val sourceRegistry: SourceRegistry = SourceRegistry()

    /** 按插件 ID 隔离存储的用户可选自定义 Cookie（仅驻留本机内存 + DataStore） */
    private val customCookiesCache = ConcurrentHashMap<String, String>()

    val downloadManager: AudioDownloadManager = AudioDownloadManager(
        context = application,
        sourceRegistry = sourceRegistry,
        libraryRepository = libraryRepository,
    )
    val playerController: PlayerController = PlayerController(
        context = application,
        sourceRegistry = sourceRegistry,
        libraryRepository = libraryRepository,
        appPreferences = appPreferences,
        lyricProvider = lyricProvider,
    )

    init {
        // 严格遵循“中立工具原则”：主程序仅内置本机扫描与完全开放的公共音乐/电台源
        sourceRegistry.register(AudiusPublicSource(HttpClientProvider.client), enabled = true, isCustomRule = false)
        sourceRegistry.register(RadioBrowserSource(HttpClientProvider.client), enabled = true, isCustomRule = false)
        sourceRegistry.register(localDeviceSource, enabled = true, isCustomRule = false)
        sourceRegistry.register(SamplePublicSource(), enabled = true, isCustomRule = false)

        // 恢复已保存的音源开关、单插件自定义 Cookie 以及用户自行导入的 JS / HTML / RSS 外部规则
        appScope.launch {
            val prefs = appPreferences.preferences.first()
            customCookiesCache.putAll(prefs.sourceCustomCookies)
            prefs.disabledSourceIds.forEach { disabledId ->
                sourceRegistry.setEnabled(disabledId, false)
            }

            val rules = libraryRepository.savedRules.first()
            rules.forEach { rule ->
                registerCustomRule(
                    rule = rule,
                    enabled = rule.id !in prefs.disabledSourceIds,
                )
            }
        }
    }

    fun registerCustomRule(rule: SourceRule, enabled: Boolean = true) {
        val source = rule.toMusicSource(
            okHttpClient = HttpClientProvider.client,
            customHeadersProvider = {
                val cookie = customCookiesCache[rule.id].orEmpty()
                if (cookie.isNotBlank()) mapOf("Cookie" to cookie) else emptyMap()
            },
        )
        sourceRegistry.register(
            source = source,
            enabled = enabled,
            isCustomRule = true,
            ruleType = rule.type.lowercase(),
        )
    }

    suspend fun updateSourceCustomCookie(sourceId: String, rawCookie: String) {
        val trimmed = rawCookie.trim()
        if (trimmed.isEmpty()) {
            customCookiesCache.remove(sourceId)
        } else {
            customCookiesCache[sourceId] = trimmed
        }
        appPreferences.setSourceCustomCookie(sourceId, trimmed)
    }
}

class TeatimeApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
