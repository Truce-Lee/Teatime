package com.teatime.music

import android.app.Application
import com.teatime.music.data.download.AudioDownloadManager
import com.teatime.music.data.local.AppDatabase
import com.teatime.music.data.local.AppPreferences
import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.data.repository.LibraryRepository
import com.teatime.music.player.PlayerController
import com.teatime.music.source.SourceRegistry
import com.teatime.music.source.engine.RuleBasedMusicSource
import com.teatime.music.source.impl.AudiusPublicSource
import com.teatime.music.source.impl.BiliPublicSource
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

class AppContainer(application: Application) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: AppDatabase = AppDatabase.build(application)
    val appPreferences: AppPreferences = AppPreferences(application)
    val libraryRepository: LibraryRepository = LibraryRepository(database.libraryDao())
    val localDeviceSource: LocalDeviceSource = LocalDeviceSource(application)
    val biliPublicSource: BiliPublicSource = BiliPublicSource()
    val lyricProvider: LrclibLyricProvider = LrclibLyricProvider(HttpClientProvider.client)
    val ruleRepositoryClient: RuleRepositoryClient = RuleRepositoryClient(HttpClientProvider.client)
    val sourceRegistry: SourceRegistry = SourceRegistry()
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
        // 注册内置实用音源：B站公开音频 + Audius 开放音乐 + 全球开源电台 + 本地音乐 + 示例源
        sourceRegistry.register(biliPublicSource, enabled = true, isCustomRule = false)
        sourceRegistry.register(AudiusPublicSource(HttpClientProvider.client), enabled = true, isCustomRule = false)
        sourceRegistry.register(RadioBrowserSource(HttpClientProvider.client), enabled = true, isCustomRule = false)
        sourceRegistry.register(localDeviceSource, enabled = true, isCustomRule = false)
        sourceRegistry.register(SamplePublicSource(), enabled = true, isCustomRule = false)

        // 恢复已保存的音源开关状态、B站可选本地 Cookie 及用户导入的自定义 JSON / RSS 规则
        appScope.launch {
            val prefs = appPreferences.preferences.first()
            if (prefs.biliCookie.isNotBlank()) {
                biliPublicSource.setCustomCookie(prefs.biliCookie)
            }
            prefs.disabledSourceIds.forEach { disabledId ->
                sourceRegistry.setEnabled(disabledId, false)
            }

            val rules = libraryRepository.savedRules.first()
            rules.forEach { rule ->
                sourceRegistry.register(
                    source = RuleBasedMusicSource(rule, HttpClientProvider.client),
                    enabled = rule.id !in prefs.disabledSourceIds,
                    isCustomRule = true,
                )
            }
        }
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
