package com.teatime.music.ui.screens.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.teatime.music.domain.model.Playlist
import com.teatime.music.domain.model.SearchCategory
import com.teatime.music.domain.model.Track
import com.teatime.music.source.RegisteredSource
import com.teatime.music.source.SourceRegistry
import com.teatime.music.ui.components.CoverArtwork
import com.teatime.music.ui.components.TrackRowItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val QUICK_SUGGESTIONS = listOf("Sony Music", "轻音少女", "lofi", "anime", "jazz")

@Composable
fun SearchScreen(
    sourceRegistry: SourceRegistry,
    registeredSources: List<RegisteredSource>,
    searchHistory: List<String>,
    currentTrackUid: String?,
    onRecordHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onMoreTrack: (Track) -> Unit,
    onOpenRemotePlaylist: (Playlist) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    var query by remember { mutableStateOf("") }
    var selectedSourceId by remember { mutableStateOf<String?>(null) }
    var selectedCategory by remember { mutableStateOf(SearchCategory.TRACKS) }
    var hasSearched by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var trackResults by remember { mutableStateOf<List<Track>>(emptyList()) }
    var playlistResults by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    var searchErrors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var searchJob by remember { mutableStateOf<Job?>(null) }

    fun executeSearch(keyword: String = query, record: Boolean = false) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) {
            hasSearched = false
            trackResults = emptyList()
            playlistResults = emptyList()
            searchErrors = emptyMap()
            return
        }
        searchJob?.cancel()
        if (record) keyboardController?.hide()
        searchJob = scope.launch {
            hasSearched = true
            isLoading = true
            searchErrors = emptyMap()
            if (record) {
                onRecordHistory(trimmed)
            }
            if (selectedCategory == SearchCategory.TRACKS) {
                val outcome = sourceRegistry.searchAllTracksWithErrors(trimmed, selectedSourceId)
                trackResults = outcome.tracks
                searchErrors = outcome.errors
            } else {
                val outcome = sourceRegistry.searchAllPlaylistsWithErrors(trimmed, selectedSourceId)
                playlistResults = outcome.playlists
                searchErrors = outcome.errors
            }
            isLoading = false
        }
    }

    // 仅在已经输入关键词后切换音源或分类时重搜，避免冷启动空搜浪费 B 站匿名风控配额
    LaunchedEffect(selectedSourceId, selectedCategory) {
        if (query.isNotBlank()) {
            executeSearch(query, record = false)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("搜歌名、歌手、BV号、b23.tv 或电台...") },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            query = ""
                            executeSearch("")
                        }) {
                            Icon(Icons.Rounded.Clear, contentDescription = "清除")
                        }
                        TextButton(onClick = { executeSearch(query, record = true) }) {
                            Text("搜索")
                        }
                    }
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { executeSearch(query, record = true) }),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        )

        // 音源筛选 Chip 栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = selectedSourceId == null,
                onClick = { selectedSourceId = null },
                label = { Text("全部音源") },
            )
            registeredSources.filter { it.enabled }.forEach { reg ->
                FilterChip(
                    selected = selectedSourceId == reg.source.id,
                    onClick = { selectedSourceId = reg.source.id },
                    label = { Text(reg.source.displayName) },
                )
            }
        }

        // 分类筛选（单曲 / 合集歌单）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(SearchCategory.TRACKS, SearchCategory.PLAYLISTS).forEach { category ->
                FilterChip(
                    selected = selectedCategory == category,
                    onClick = { selectedCategory = category },
                    label = { Text(category.label) },
                )
            }
        }

        // 错误透出提示条（不再静默吞掉 B 站 412 / -352 / 超时错误）
        if (searchErrors.isNotEmpty() && !isLoading) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val summary = searchErrors.entries.joinToString("；") { "${it.key}：${it.value}" }
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { executeSearch(query, record = false) }) {
                        Text("重试")
                    }
                }
            }
        }

        if (!hasSearched) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (searchHistory.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("搜索历史", style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = onClearHistory) { Text("清空") }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        searchHistory.forEach { tag ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    query = tag
                                    executeSearch(tag, record = true)
                                },
                                label = { Text(tag) },
                            )
                        }
                    }
                }

                Text("快捷试搜", style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    QUICK_SUGGESTIONS.forEach { tag ->
                        FilterChip(
                            selected = false,
                            onClick = {
                                query = tag
                                executeSearch(tag, record = true)
                            },
                            label = { Text(tag) },
                        )
                    }
                }

                Text(
                    text = "提示：直接输入 BV 号或 b23.tv 分享短链，可自动展开该视频全部分 P / 合集；若 B 站偶发受限，可在「音源」页配置可选本地 Cookie 或切换 Audius / 全球电台。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (selectedCategory == SearchCategory.TRACKS) {
            if (trackResults.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "未找到匹配曲目，可尝试换关键词或切换其他音源",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(trackResults, key = { it.uid }) { track ->
                        TrackRowItem(
                            track = track,
                            isCurrent = track.uid == currentTrackUid,
                            sourceBadge = sourceRegistry.getSource(track.sourceId)?.displayName,
                            onClick = { onPlayTrack(track, trackResults) },
                            onMoreClick = { onMoreTrack(track) },
                        )
                    }
                }
            }
        } else {
            if (playlistResults.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "未找到匹配合集或 UP 主",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(playlistResults, key = { "${it.sourceId}:${it.id}" }) { playlist ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenRemotePlaylist(playlist) }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CoverArtwork(url = playlist.coverUrl, size = 56.dp, cornerRadius = 10.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = playlist.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = playlist.description.ifBlank { "${playlist.trackCount} 首" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
