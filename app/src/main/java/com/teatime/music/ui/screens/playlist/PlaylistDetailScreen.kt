package com.teatime.music.ui.screens.playlist

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.teatime.music.attempt
import com.teatime.music.domain.model.Track
import com.teatime.music.source.SourceRegistry
import com.teatime.music.ui.components.CoverArtwork
import com.teatime.music.ui.components.TeatimeIcons
import com.teatime.music.ui.components.TrackRowItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistDetailScreen(
    title: String,
    subtitle: String,
    coverUrl: String?,
    tracks: List<Track>,
    currentTrackUid: String?,
    downloadedUids: Set<String> = emptySet(),
    canAddTracks: Boolean = false,
    sourceNameLookup: (String) -> String?,
    onBack: () -> Unit,
    onPlayAll: (List<Track>) -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onMoreTrack: (Track) -> Unit,
    onOpenAddTracks: (() -> Unit)? = null,
) {
    var filterQuery by remember { mutableStateOf("") }
    val filtered = remember(tracks, filterQuery) {
        if (filterQuery.isBlank()) {
            tracks
        } else {
            val q = filterQuery.trim().lowercase()
            tracks.filter {
                it.title.lowercase().contains(q) || it.artist.lowercase().contains(q)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                }
            },
            actions = {
                if (canAddTracks && onOpenAddTracks != null) {
                    TextButton(onClick = onOpenAddTracks) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("添加歌曲")
                    }
                }
            },
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverArtwork(
                        url = coverUrl ?: tracks.firstOrNull()?.coverUrl,
                        size = 88.dp,
                        cornerRadius = 14.dp,
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "$subtitle · ${tracks.size} 首",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { if (filtered.isNotEmpty()) onPlayAll(filtered) },
                                enabled = filtered.isNotEmpty(),
                                shape = RoundedCornerShape(20.dp),
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("播放全部")
                            }
                            if (canAddTracks && onOpenAddTracks != null) {
                                FilledTonalButton(
                                    onClick = onOpenAddTracks,
                                    shape = RoundedCornerShape(20.dp),
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(2.dp))
                                    Text("加歌")
                                }
                            }
                        }
                    }
                }
            }

            if (tracks.size > 4) {
                item {
                    OutlinedTextField(
                        value = filterQuery,
                        onValueChange = { filterQuery = it },
                        placeholder = { Text("在当前歌单内筛选...") },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }

            if (filtered.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp, horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = if (tracks.isEmpty()) "歌单还是空的" else "未找到匹配曲目",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (canAddTracks && onOpenAddTracks != null && tracks.isEmpty()) {
                            Spacer(modifier = Modifier.height(14.dp))
                            Button(
                                onClick = onOpenAddTracks,
                                shape = RoundedCornerShape(20.dp),
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("添加音乐到此歌单")
                            }
                        }
                    }
                }
            } else {
                items(filtered, key = { it.uid }) { track ->
                    TrackRowItem(
                        track = track,
                        isCurrent = track.uid == currentTrackUid,
                        sourceBadge = sourceNameLookup(track.sourceId),
                        isDownloaded = track.uid in downloadedUids,
                        onClick = { onPlayTrack(track, filtered) },
                        onMoreClick = { onMoreTrack(track) },
                    )
                }
            }
        }
    }
}

private enum class PickerTab(val label: String) {
    SEARCH("在线搜索"),
    FAVORITES("我喜欢"),
    RECENT("最近播放"),
    LOCAL("本地音乐"),
}

/**
 * 歌单内快速加歌选择器（支持在线搜索多音源 / 我喜欢 / 最近播放 / 本地音乐，支持连续批量点选）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddTracksToPlaylistSheet(
    playlistName: String,
    existingTrackUids: Set<String>,
    sourceRegistry: SourceRegistry,
    favorites: List<Track>,
    recentPlayed: List<Track>,
    localTracks: List<Track>,
    onAddTrack: (Track) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val registeredSources by sourceRegistry.sources.collectAsState()
    var activeTab by remember { mutableStateOf(PickerTab.SEARCH) }
    var selectedSourceId by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<Track>>(emptyList()) }
    var searchErrors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var isSearching by remember { mutableStateOf(false) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var expandedChapterTitle by remember { mutableStateOf<String?>(null) }
    var expandedChapters by remember { mutableStateOf<List<Track>?>(null) }

    fun doSearch(q: String = searchQuery, sourceId: String? = selectedSourceId) {
        val trimmed = q.trim()
        if (trimmed.isEmpty()) {
            searchResults = emptyList()
            searchErrors = emptyMap()
            return
        }
        searchJob?.cancel()
        keyboardController?.hide()
        expandedChapters = null
        expandedChapterTitle = null
        searchJob = scope.launch {
            isSearching = true
            searchErrors = emptyMap()
            val outcome = sourceRegistry.searchAllTracksWithErrors(
                query = trimmed,
                sourceIdFilter = sourceId,
            )
            searchResults = outcome.tracks
            searchErrors = outcome.errors
            isSearching = false
        }
    }

    fun expandChaptersFor(track: Track) {
        searchJob?.cancel()
        searchJob = scope.launch {
            isSearching = true
            val list = attempt {
                sourceRegistry.getSource(track.sourceId)?.getTrackChapters(track).orEmpty()
            }.getOrDefault(emptyList())
            if (list.isNotEmpty()) {
                expandedChapterTitle = track.title
                expandedChapters = list
            }
            isSearching = false
        }
    }

    LaunchedEffect(selectedSourceId) {
        if (activeTab == PickerTab.SEARCH && searchQuery.isNotBlank()) {
            doSearch(searchQuery, selectedSourceId)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.82f),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "添加音乐到「$playlistName」",
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismiss) { Text("完成") }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PickerTab.entries.forEach { tab ->
                    FilterChip(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        label = { Text(tab.label) },
                    )
                }
            }

            if (activeTab == PickerTab.SEARCH) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜歌名、歌手、电台或外部插件内容...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        TextButton(onClick = { doSearch() }) { Text("搜索") }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { doSearch() }),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                )

                // 音源筛选 Chip（与主搜索页完全一致，支持单独锁定 B 站等音源）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = selectedSourceId == null,
                        onClick = { selectedSourceId = null },
                        label = { Text("全部音源") },
                    )
                    registeredSources.filter { it.enabled && it.source.supportsAudio }.forEach { reg ->
                        FilterChip(
                            selected = selectedSourceId == reg.source.id,
                            onClick = { selectedSourceId = reg.source.id },
                            label = { Text(reg.source.displayName) },
                        )
                    }
                }
            }

            if (activeTab == PickerTab.SEARCH && expandedChapters != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "分 P / 合集：${expandedChapterTitle.orEmpty()} (${expandedChapters!!.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        expandedChapters = null
                        expandedChapterTitle = null
                    }) {
                        Text("返回搜索")
                    }
                }
            }

            if (activeTab == PickerTab.SEARCH && searchErrors.isNotEmpty() && !isSearching) {
                val summary = searchErrors.entries.joinToString("；") { "${it.key}：${it.value}" }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { doSearch() }) { Text("重试") }
                }
            }

            HorizontalDivider()

            val displayTracks = when (activeTab) {
                PickerTab.SEARCH -> expandedChapters ?: searchResults
                PickerTab.FAVORITES -> favorites
                PickerTab.RECENT -> recentPlayed
                PickerTab.LOCAL -> localTracks
            }

            if (activeTab == PickerTab.SEARCH && isSearching) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (displayTracks.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = when (activeTab) {
                            PickerTab.SEARCH -> "输入关键词搜索后点击右侧「+」加入歌单"
                            PickerTab.FAVORITES -> "暂无我喜欢的音乐"
                            PickerTab.RECENT -> "暂无最近播放记录"
                            PickerTab.LOCAL -> "暂无本机扫描音乐（请先在曲库授权本地音乐）"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    items(displayTracks, key = { it.uid }) { track ->
                        val added = track.uid in existingTrackUids
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !added) { onAddTrack(track) }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CoverArtwork(url = track.coverUrl, size = 46.dp, cornerRadius = 8.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${track.artist} · ${sourceRegistry.getSource(track.sourceId)?.displayName ?: track.sourceId}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            val trackSupportsChapters = sourceRegistry.getSource(track.sourceId)?.supportsChapters == true
                            if (activeTab == PickerTab.SEARCH && expandedChapters == null && trackSupportsChapters) {
                                IconButton(onClick = { expandChaptersFor(track) }) {
                                    Icon(
                                        imageVector = TeatimeIcons.FormatListBulleted,
                                        contentDescription = "展开章节 / 合集",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                            if (added) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "已添加",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 10.dp),
                                )
                            } else {
                                FilledTonalButton(
                                    onClick = { onAddTrack(track) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(2.dp))
                                    Text("添加")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
