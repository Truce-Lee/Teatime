package com.teatime.music.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.teatime.music.AppContainer
import com.teatime.music.attempt
import com.teatime.music.data.local.UserPreferences
import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.domain.model.Playlist
import com.teatime.music.domain.model.Track
import com.teatime.music.player.MediaCacheHolder
import com.teatime.music.source.engine.QuickJsMusicSource
import com.teatime.music.source.engine.SourceRule
import com.teatime.music.source.impl.LocalDeviceSource
import com.teatime.music.ui.components.MiniPlayerBar
import com.teatime.music.ui.components.QueueBottomSheet
import com.teatime.music.ui.components.TeatimeIcons
import com.teatime.music.ui.components.TrackActionSheet
import com.teatime.music.ui.screens.library.LibraryScreen
import com.teatime.music.ui.screens.player.FullPlayerScreen
import com.teatime.music.ui.screens.playlist.AddTracksToPlaylistSheet
import com.teatime.music.ui.screens.playlist.PlaylistDetailScreen
import com.teatime.music.ui.screens.search.SearchScreen
import com.teatime.music.ui.screens.sources.RuleRepoScreen
import com.teatime.music.ui.screens.sources.SourcesSettingsScreen
import com.teatime.music.ui.theme.TeatimeTheme
import kotlinx.coroutines.launch

private enum class RootTab(val label: String, val iconProvider: () -> ImageVector) {
    LIBRARY("曲库", { TeatimeIcons.LibraryMusic }),
    SEARCH("搜索", { Icons.Rounded.Search }),
    SOURCES("音源", { TeatimeIcons.Hub }),
}

private sealed interface DetailRoute {
    data object Favorites : DetailRoute
    data object Recent : DetailRoute
    data object Downloaded : DetailRoute
    data object LocalAudio : DetailRoute
    data object RuleRepository : DetailRoute
    data class LocalPlaylist(val playlist: Playlist) : DetailRoute
    data class RemotePlaylist(val playlist: Playlist) : DetailRoute
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TeatimeAppRoot(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val userPrefs by container.appPreferences.preferences.collectAsStateWithLifecycle(initialValue = UserPreferences())
    val playbackState by container.playerController.state.collectAsStateWithLifecycle()
    val favorites by container.libraryRepository.favorites.collectAsStateWithLifecycle(initialValue = emptyList())
    val recentPlayed by container.libraryRepository.recentPlayed.collectAsStateWithLifecycle(initialValue = emptyList())
    val downloadedTracks by container.libraryRepository.downloadedTracks.collectAsStateWithLifecycle(initialValue = emptyList())
    val downloadTasks by container.downloadManager.tasks.collectAsStateWithLifecycle()
    val playlists by container.libraryRepository.playlists.collectAsStateWithLifecycle(initialValue = emptyList())
    val registeredSources by container.sourceRegistry.sources.collectAsStateWithLifecycle()

    var currentTab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(RootTab.LIBRARY) }
    var activeDetail by remember { mutableStateOf<DetailRoute?>(null) }
    var remoteTracks by remember { mutableStateOf<List<Track>>(emptyList()) }
    var localTracks by remember { mutableStateOf<List<Track>>(emptyList()) }
    var hasLocalPermission by remember { mutableStateOf(LocalDeviceSource.hasAudioPermission(context)) }
    var downloadedBytes by remember { mutableStateOf(0L) }
    var streamCacheBytes by remember { mutableStateOf(0L) }

    var showFullPlayer by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var actionTrack by remember { mutableStateOf<Track?>(null) }
    var alternativeTracks by remember { mutableStateOf<List<Track>?>(null) }
    var addingToPlaylist by remember { mutableStateOf<Playlist?>(null) }

    val favoriteUids = remember(favorites) { favorites.map { it.uid }.toSet() }
    val downloadedUids = remember(downloadedTracks) { downloadedTracks.map { it.uid }.toSet() }

    LaunchedEffect(downloadedTracks.size, currentTab, playbackState.currentTrack?.uid) {
        downloadedBytes = container.downloadManager.getTotalDownloadedBytes()
        streamCacheBytes = MediaCacheHolder.getCacheSizeBytes(context)
    }

    // 按需请求本地音频权限（用户点击「本地音乐」时触发，不打扰冷启动）
    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasLocalPermission = granted
        if (granted) {
            scope.launch {
                localTracks = container.localDeviceSource.scanAllLocalTracks()
                activeDetail = DetailRoute.LocalAudio
            }
        } else {
            scope.launch {
                snackbarHostState.showSnackbar("未授予本地音频权限，可在系统设置中开启")
            }
        }
    }

    // Android 13+ 媒体通知权限（用于锁屏和通知栏播控）
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { /* 用户拒绝也不影响前台播放 */ }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(hasLocalPermission) {
        if (hasLocalPermission) {
            localTracks = container.localDeviceSource.scanAllLocalTracks()
        }
    }

    // 系统返回键分层拦截：全屏播放页 -> 详情页 -> 回到曲库默认 Tab -> 退出
    BackHandler(enabled = showFullPlayer || activeDetail != null || currentTab != RootTab.LIBRARY) {
        when {
            showFullPlayer -> showFullPlayer = false
            activeDetail != null -> activeDetail = null
            currentTab != RootTab.LIBRARY -> currentTab = RootTab.LIBRARY
        }
    }

    LaunchedEffect(playbackState.errorMessage) {
        val msg = playbackState.errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        container.playerController.clearError()
    }

    LaunchedEffect(activeDetail) {
        when (val route = activeDetail) {
            is DetailRoute.RemotePlaylist -> {
                remoteTracks = emptyList()
                remoteTracks = attempt {
                    container.sourceRegistry.getSource(route.playlist.sourceId)
                        ?.getPlaylistTracks(route.playlist.id)
                        .orEmpty()
                }.getOrDefault(emptyList())
            }
            DetailRoute.LocalAudio -> {
                if (hasLocalPermission) {
                    localTracks = container.localDeviceSource.scanAllLocalTracks()
                }
            }
            else -> Unit
        }
    }

    TeatimeTheme(themeMode = userPrefs.themeMode) {
        Box(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    Column {
                        MiniPlayerBar(
                            position = container.playerController.position,
                            playbackState = playbackState,
                            onExpand = { if (playbackState.currentTrack != null) showFullPlayer = true },
                            onTogglePlay = { container.playerController.togglePlayPause() },
                            onSkipNext = { container.playerController.skipNext() },
                            onSkipPrevious = { container.playerController.skipPrevious() },
                            onOpenQueue = { showQueueSheet = true },
                        )
                        if (activeDetail == null) {
                            NavigationBar(tonalElevation = 0.dp) {
                                RootTab.entries.forEach { tab ->
                                    NavigationBarItem(
                                        selected = currentTab == tab,
                                        onClick = { currentTab = tab },
                                        icon = { Icon(tab.iconProvider(), contentDescription = tab.label) },
                                        label = { Text(tab.label) },
                                    )
                                }
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    val detail = activeDetail
                    if (detail == DetailRoute.RuleRepository) {
                        val installedCustomIds = remember(registeredSources) {
                            registeredSources.filter { it.isCustomRule }.map { it.source.id }.toSet()
                        }
                        RuleRepoScreen(
                            repoUrls = userPrefs.ruleRepoUrls,
                            installedRuleIds = installedCustomIds,
                            repoClient = container.ruleRepositoryClient,
                            onBack = { activeDetail = null },
                            onAddRepoUrl = { url ->
                                scope.launch { container.appPreferences.addRuleRepoUrl(url) }
                            },
                            onRemoveRepoUrl = { url ->
                                scope.launch { container.appPreferences.removeRuleRepoUrl(url) }
                            },
                            onInstallRule = { rule ->
                                container.plugins.install(listOf(rule))
                                scope.launch { snackbarHostState.showSnackbar("已安装：${rule.name}，更新后请重新授权 Cookie") }
                            },
                        )
                    } else if (detail != null) {
                        val (title, subtitle, cover, tracks) = when (detail) {
                            DetailRoute.Favorites -> Quad("我喜欢的音乐", "本地收藏", null, favorites)
                            DetailRoute.Recent -> Quad("最近播放", "播放记录", null, recentPlayed)
                            DetailRoute.Downloaded -> Quad("已下载", "离线零流量播放", null, downloadedTracks)
                            DetailRoute.LocalAudio -> Quad("本地音乐", "设备音频扫描", null, localTracks)
                            DetailRoute.RuleRepository -> Quad("", "", null, emptyList())
                            is DetailRoute.LocalPlaylist -> {
                                val list by remember(detail.playlist.id) {
                                    container.libraryRepository.observeTracksInPlaylist(detail.playlist.id)
                                }.collectAsStateWithLifecycle(initialValue = emptyList())
                                val latestName = playlists.firstOrNull { it.id == detail.playlist.id }?.name
                                    ?: detail.playlist.name
                                Quad(latestName, "自建歌单", detail.playlist.coverUrl, list)
                            }
                            is DetailRoute.RemotePlaylist -> {
                                val srcName = container.sourceRegistry.getSource(detail.playlist.sourceId)?.displayName
                                    ?: detail.playlist.sourceId
                                Quad(detail.playlist.name, srcName, detail.playlist.coverUrl, remoteTracks)
                            }
                        }

                        val localPlaylistDetail = detail as? DetailRoute.LocalPlaylist
                        val latestLocalPlaylist = localPlaylistDetail?.let { route ->
                            playlists.firstOrNull { it.id == route.playlist.id } ?: route.playlist
                        }

                        PlaylistDetailScreen(
                            title = title,
                            subtitle = subtitle,
                            coverUrl = cover,
                            tracks = tracks,
                            currentTrackUid = playbackState.currentTrack?.uid,
                            downloadedUids = downloadedUids,
                            canAddTracks = latestLocalPlaylist != null,
                            sourceNameLookup = { container.sourceRegistry.getSource(it)?.displayName },
                            onBack = { activeDetail = null },
                            onPlayAll = { list -> container.playerController.playTrack(list.first(), list) },
                            onPlayTrack = { track, list -> container.playerController.playTrack(track, list) },
                            onMoreTrack = { actionTrack = it },
                            onOpenAddTracks = latestLocalPlaylist?.let { targetPl ->
                                { addingToPlaylist = targetPl }
                            },
                        )
                    } else {
                        when (currentTab) {
                            RootTab.LIBRARY -> LibraryScreen(
                                favoriteCount = favorites.size,
                                recentCount = recentPlayed.size,
                                downloadedCount = downloadedTracks.size,
                                downloadedBytes = downloadedBytes,
                                localTrackCount = localTracks.size,
                                hasLocalPermission = hasLocalPermission,
                                playlists = playlists,
                                onOpenSearch = { currentTab = RootTab.SEARCH },
                                onOpenFavorites = { activeDetail = DetailRoute.Favorites },
                                onOpenRecent = { activeDetail = DetailRoute.Recent },
                                onOpenDownloaded = { activeDetail = DetailRoute.Downloaded },
                                onOpenLocalMusic = {
                                    if (hasLocalPermission) {
                                        activeDetail = DetailRoute.LocalAudio
                                    } else {
                                        audioPermissionLauncher.launch(LocalDeviceSource.requiredAudioPermission())
                                    }
                                },
                                onOpenDemoPlaylist = {
                                    activeDetail = DetailRoute.RemotePlaylist(
                                        Playlist(
                                            id = "teatime_demo_featured",
                                            name = "Teatime 示例试听合集",
                                            sourceId = "sample_public",
                                            isLocal = false,
                                        )
                                    )
                                },
                                onOpenPlaylist = { activeDetail = DetailRoute.LocalPlaylist(it) },
                                onCreatePlaylist = { name ->
                                    scope.launch { container.libraryRepository.createPlaylist(name) }
                                },
                                onRenamePlaylist = { id, newName ->
                                    scope.launch {
                                        container.libraryRepository.renamePlaylist(id, newName)
                                        snackbarHostState.showSnackbar("已重命名为「$newName」")
                                    }
                                },
                                onDeletePlaylist = { id ->
                                    scope.launch {
                                        container.libraryRepository.deletePlaylist(id)
                                        snackbarHostState.showSnackbar("已删除歌单")
                                    }
                                },
                            )

                            RootTab.SEARCH -> SearchScreen(
                                sourceRegistry = container.sourceRegistry,
                                registeredSources = registeredSources,
                                searchHistory = userPrefs.searchHistory,
                                currentTrackUid = playbackState.currentTrack?.uid,
                                onRecordHistory = { keyword ->
                                    scope.launch { container.appPreferences.recordSearchKeyword(keyword) }
                                },
                                onClearHistory = {
                                    scope.launch { container.appPreferences.clearSearchHistory() }
                                },
                                onPlayTrack = { track, list -> container.playerController.playTrack(track, list) },
                                onMoreTrack = { actionTrack = it },
                                onOpenRemotePlaylist = { activeDetail = DetailRoute.RemotePlaylist(it) },
                            )

                            RootTab.SOURCES -> SourcesSettingsScreen(
                                registeredSources = registeredSources,
                                repoCount = userPrefs.ruleRepoUrls.size,
                                downloadedCount = downloadedTracks.size,
                                downloadedBytes = downloadedBytes,
                                streamCacheBytes = streamCacheBytes,
                                streamCacheLimitMb = userPrefs.streamCacheLimitMb,
                                configuredCookieSourceIds = userPrefs.sourceCustomCookies.keys,
                                themeMode = userPrefs.themeMode,
                                dynamicPlayerColor = userPrefs.dynamicPlayerColor,
                                enableOnlineLyrics = userPrefs.enableOnlineLyrics,
                                onOpenRuleRepo = { activeDetail = DetailRoute.RuleRepository },
                                onSaveSourceCookie = { source, grant ->
                                    scope.launch {
                                        attempt { container.plugins.setGrant(source, grant) }
                                            .onSuccess { snackbarHostState.showSnackbar(if (grant == null) "已清除 Cookie" else "已授权 ${grant.host}") }
                                            .onFailure { snackbarHostState.showSnackbar(it.message ?: "保存失败") }
                                    }
                                },
                                onToggleSource = { id, enabled ->
                                    container.sourceRegistry.setEnabled(id, enabled)
                                    scope.launch { container.appPreferences.setSourceEnabled(id, enabled) }
                                },
                                onDeleteCustomRule = { id ->
                                    scope.launch {
                                        attempt { container.plugins.delete(id) }
                                            .onSuccess { snackbarHostState.showSnackbar("已移除外部插件") }
                                            .onFailure { snackbarHostState.showSnackbar(it.message ?: "删除失败") }
                                    }
                                },
                                onTestSource = { id -> container.sourceRegistry.testSource(id) },
                                onImportRuleJson = { raw ->
                                    attempt {
                                        val rule = HttpClientProvider.json.decodeFromString<SourceRule>(raw)
                                        container.plugins.install(listOf(rule))
                                    }.exceptionOrNull()?.let { it.message ?: "规则导入失败" }
                                },
                                onImportJsPlugin = { script ->
                                    attempt {
                                        val rule = QuickJsMusicSource.inspectScriptToRule(script)
                                        container.plugins.install(listOf(rule))
                                        rule.name
                                    }
                                },
                                onImportRulesFromUrl = { url ->
                                    attempt {
                                        val rules = container.ruleRepositoryClient.importRulesFromUrl(url).getOrThrow()
                                        container.plugins.install(rules)
                                        rules.size
                                    }
                                },
                                onChangeThemeMode = { mode ->
                                    scope.launch { container.appPreferences.setThemeMode(mode) }
                                },
                                onToggleDynamicColor = { enabled ->
                                    scope.launch { container.appPreferences.setDynamicPlayerColor(enabled) }
                                },
                                onToggleOnlineLyrics = { enabled ->
                                    scope.launch {
                                        container.appPreferences.setEnableOnlineLyrics(enabled)
                                        container.playerController.lyrics.onlineChanged()
                                    }
                                },
                                onChangeCacheLimitMb = { mb ->
                                    scope.launch {
                                        container.appPreferences.setStreamCacheLimitMb(mb)
                                        snackbarHostState.showSnackbar("缓存上限已设为 ${if (mb >= 1024) "1GB" else "${mb}MB"}")
                                    }
                                },
                                onClearStreamCache = {
                                    MediaCacheHolder.clearAllStreamCache(context)
                                    streamCacheBytes = MediaCacheHolder.getCacheSizeBytes(context)
                                    snackbarHostState.showSnackbar("已清理在线边播边缓存")
                                },
                                onClearAllDownloads = {
                                    attempt { container.downloadManager.clearAllDownloads() }.onFailure {
                                        snackbarHostState.showSnackbar(it.message ?: "清理失败")
                                        return@SourcesSettingsScreen
                                    }
                                    downloadedBytes = container.downloadManager.getTotalDownloadedBytes()
                                    snackbarHostState.showSnackbar("已清空全部离线下载文件")
                                },
                                onExportBackup = { container.libraryRepository.exportBackupJson() },
                                onImportBackup = { rawJson ->
                                    container.libraryRepository.importBackupJson(rawJson).also { res ->
                                        res.getOrNull()?.let { msg ->
                                            scope.launch { snackbarHostState.showSnackbar(msg) }
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }

            // 沉浸式全屏播放页覆盖层
            AnimatedVisibility(
                visible = showFullPlayer && playbackState.currentTrack != null,
                enter = slideInVertically(initialOffsetY = { it }),
                exit = slideOutVertically(targetOffsetY = { it }),
            ) {
                val cur = playbackState.currentTrack
                if (cur != null) {
                    FullPlayerScreen(
                        position = container.playerController.position,
                        playbackState = playbackState,
                        isFavorite = cur.uid in favoriteUids,
                        isDownloaded = cur.uid in downloadedUids,
                        downloadTask = downloadTasks[cur.uid],
                        sourceName = container.sourceRegistry.getSource(cur.sourceId)?.displayName ?: cur.sourceId,
                        enableDynamicColor = userPrefs.dynamicPlayerColor,
                        onCollapse = { showFullPlayer = false },
                        onToggleFavorite = {
                            scope.launch { container.libraryRepository.toggleFavorite(cur) }
                        },
                        onDownloadTrack = { target ->
                            if (downloadTasks[target.uid]?.isDownloading == true) {
                                container.downloadManager.cancelDownload(target.uid)
                            } else container.downloadManager.startDownload(target) { res ->
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        res.getOrElse { it.localizedMessage ?: "下载失败" }
                                    )
                                }
                            }
                        },
                        onTogglePlay = { container.playerController.togglePlayPause() },
                        onSkipNext = { container.playerController.skipNext() },
                        onSkipPrevious = { container.playerController.skipPrevious() },
                        onSeekTo = { container.playerController.seekTo(it) },
                        onCycleRepeatMode = { container.playerController.cycleRepeatMode() },
                        onOpenQueue = { showQueueSheet = true },
                        onSelectChapter = { chapter ->
                            container.playerController.playChapter(chapter)
                        },
                        onSetChaptersAsQueue = { chapter, chapters ->
                            container.playerController.playTrack(chapter, chapters)
                            scope.launch { snackbarHostState.showSnackbar("已将全部 ${chapters.size} 个分 P 设为播放队列") }
                        },
                        onPreviousChapter = { container.playerController.skipPreviousChapter() },
                        onNextChapter = { container.playerController.skipNextChapter() },
                        onToggleAutoPlayNextChapter = { enabled ->
                            container.playerController.setAutoPlayNextChapter(enabled)
                        },
                        onAddCurrentToPlaylist = { target -> actionTrack = target },
                        onFindAlternatives = { target ->
                            scope.launch {
                                alternativeTracks = container.sourceRegistry.findAlternatives(target)
                            }
                        },
                        onSetSpeed = { container.playerController.setPlaybackSpeed(it) },
                        onSetSleepTimer = { container.playerController.setSleepTimer(it) },
                        lyricController = container.playerController.lyrics,
                        onlineLyrics = userPrefs.enableOnlineLyrics,
                        onUpdateTrim = { s, e -> container.playerController.updateCurrentTrackTrim(s, e) },
                    )
                }
            }

            if (showQueueSheet) {
                QueueBottomSheet(
                    playbackState = playbackState,
                    onDismiss = { showQueueSheet = false },
                    onSelectTrack = { container.playerController.playTrack(it, playbackState.queue) },
                    onRemoveTrack = { container.playerController.removeFromQueue(it) },
                    onClearQueue = {
                        container.playerController.clearQueue()
                        showQueueSheet = false
                        showFullPlayer = false
                    },
                    onCycleRepeatMode = { container.playerController.cycleRepeatMode() },
                )
            }

            actionTrack?.let { target ->
                val currentLocalPlaylist = activeDetail as? DetailRoute.LocalPlaylist
                TrackActionSheet(
                    track = target,
                    isFavorite = target.uid in favoriteUids,
                    isDownloaded = target.uid in downloadedUids,
                    downloadTask = downloadTasks[target.uid],
                    playlists = playlists,
                    onDismiss = { actionTrack = null },
                    onPlayNext = {
                        container.playerController.playNextInQueue(target)
                        scope.launch { snackbarHostState.showSnackbar("已添加到下一首播放") }
                    },
                    onToggleFavorite = {
                        scope.launch {
                            val fav = container.libraryRepository.toggleFavorite(target)
                            snackbarHostState.showSnackbar(if (fav) "已加入我喜欢的音乐" else "已取消喜欢")
                        }
                    },
                    onCancelDownload = { container.downloadManager.cancelDownload(target.uid) },
                    onDownload = {
                        container.downloadManager.startDownload(target) { res ->
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    res.getOrElse { it.localizedMessage ?: "下载失败" }
                                )
                            }
                        }
                    },
                    onDeleteDownload = {
                        scope.launch {
                            attempt { container.downloadManager.deleteDownload(target) }.onFailure {
                                snackbarHostState.showSnackbar(it.message ?: "删除失败")
                                return@launch
                            }
                            downloadedBytes = container.downloadManager.getTotalDownloadedBytes()
                            snackbarHostState.showSnackbar("已删除离线文件")
                        }
                    },
                    onAddToPlaylist = { playlist ->
                        scope.launch {
                            container.libraryRepository.addTrackToPlaylist(playlist.id, target)
                            snackbarHostState.showSnackbar("已加入歌单「${playlist.name}」")
                        }
                    },
                    onFindAlternatives = {
                        scope.launch {
                            alternativeTracks = container.sourceRegistry.findAlternatives(target)
                        }
                    },
                    onOpenChapters = if (container.sourceRegistry.getSource(target.sourceId)?.supportsChapters == true) {
                        {
                            val chapterKey = target.extras["chapterKey"] ?: target.trackId.substringBefore('#')
                            showFullPlayer = false
                            activeDetail = DetailRoute.RemotePlaylist(
                                Playlist(
                                    id = chapterKey,
                                    name = "${target.album.ifBlank { target.title }}（分集/合集）",
                                    description = target.artist,
                                    coverUrl = target.coverUrl,
                                    sourceId = target.sourceId,
                                    isLocal = false,
                                )
                            )
                        }
                    } else {
                        null
                    },
                    onRemoveFromCurrentPlaylist = currentLocalPlaylist?.let { plRoute ->
                        {
                            scope.launch {
                                container.libraryRepository.removeTrackFromPlaylist(plRoute.playlist.id, target.uid)
                                snackbarHostState.showSnackbar("已从歌单移除")
                            }
                        }
                    },
                )
            }

            // 歌单内快速选歌弹窗（支持在线搜索 / 我喜欢 / 最近播放 / 本地音乐连续添加）
            addingToPlaylist?.let { targetPlaylist ->
                val currentPlTracks by remember(targetPlaylist.id) {
                    container.libraryRepository.observeTracksInPlaylist(targetPlaylist.id)
                }.collectAsStateWithLifecycle(initialValue = emptyList())
                val existingUids = remember(currentPlTracks) { currentPlTracks.map { it.uid }.toSet() }
                AddTracksToPlaylistSheet(
                    playlistName = targetPlaylist.name,
                    existingTrackUids = existingUids,
                    sourceRegistry = container.sourceRegistry,
                    favorites = favorites,
                    recentPlayed = recentPlayed,
                    localTracks = localTracks,
                    onAddTrack = { track ->
                        scope.launch {
                            container.libraryRepository.addTrackToPlaylist(targetPlaylist.id, track)
                            snackbarHostState.showSnackbar("已加入「${targetPlaylist.name}」")
                        }
                    },
                    onDismiss = { addingToPlaylist = null },
                )
            }

            // 一键换源候选弹窗
            alternativeTracks?.let { candidates ->
                ModalBottomSheet(onDismissRequest = { alternativeTracks = null }) {
                    Column(modifier = Modifier.padding(bottom = 24.dp)) {
                        Text(
                            text = "切换音源 (${candidates.size})",
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        )
                        if (candidates.isEmpty()) {
                            Text(
                                text = "暂未在其他音源中找到匹配曲目",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(20.dp),
                            )
                        } else {
                            candidates.forEach { candidate ->
                                val srcName = container.sourceRegistry.getSource(candidate.sourceId)?.displayName
                                    ?: candidate.sourceId
                                ListItem(
                                    headlineContent = { Text(candidate.title) },
                                    supportingContent = { Text("${candidate.artist} · 来源：$srcName") },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            container.playerController.playTrack(candidate)
                                            alternativeTracks = null
                                        },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)
