package com.teatime.music

import android.app.Application
import com.teatime.music.data.download.AudioDownloadManager
import com.teatime.music.data.local.AppDatabase
import com.teatime.music.data.local.AppPreferences
import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.data.repository.LibraryRepository
import com.teatime.music.data.repository.LyricRepository
import com.teatime.music.player.PlayerController
import com.teatime.music.source.PluginManager
import com.teatime.music.source.SourceRegistry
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

class AppContainer(application: Application) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile var cacheLimitMb = 300
        private set
    val database: AppDatabase = AppDatabase.build(application)
    val appPreferences: AppPreferences = AppPreferences(application)
    val libraryRepository: LibraryRepository = LibraryRepository(database)
    val localDeviceSource: LocalDeviceSource = LocalDeviceSource(application)
    val lyricProvider: LrclibLyricProvider = LrclibLyricProvider(HttpClientProvider.client)
    val ruleRepositoryClient: RuleRepositoryClient = RuleRepositoryClient(HttpClientProvider.client)
    val sourceRegistry: SourceRegistry = SourceRegistry()

    val plugins = PluginManager(sourceRegistry, appPreferences, libraryRepository)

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
        lyricRepository = LyricRepository(database.lyricDao(), sourceRegistry, lyricProvider,
            online = { appPreferences.preferences.first().enableOnlineLyrics }),
    )

    init {
        // 严格遵循“中立工具原则”：主程序仅内置本机扫描与完全开放的公共音乐/电台源
        sourceRegistry.register(AudiusPublicSource(HttpClientProvider.client), enabled = true, isCustomRule = false)
        sourceRegistry.register(RadioBrowserSource(HttpClientProvider.client), enabled = true, isCustomRule = false)
        sourceRegistry.register(localDeviceSource, enabled = true, isCustomRule = false)
        sourceRegistry.register(SamplePublicSource(), enabled = true, isCustomRule = false)

        appScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { plugins.restore() }
        appScope.launch { cacheLimitMb = appPreferences.preferences.first().streamCacheLimitMb }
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
