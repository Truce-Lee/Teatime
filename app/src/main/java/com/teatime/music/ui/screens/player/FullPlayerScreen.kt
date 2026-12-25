package com.teatime.music.ui.screens.player

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.palette.graphics.Palette
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.teatime.music.data.download.DownloadTaskState
import com.teatime.music.domain.model.PlayRepeatMode
import com.teatime.music.domain.model.Track
import com.teatime.music.player.PlaybackUiState
import com.teatime.music.ui.components.CoverArtwork
import com.teatime.music.ui.components.TeatimeIcons
import com.teatime.music.ui.components.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullPlayerScreen(
    playbackState: PlaybackUiState,
    isFavorite: Boolean,
    isDownloaded: Boolean,
    downloadTask: DownloadTaskState?,
    sourceName: String,
    enableDynamicColor: Boolean,
    onCollapse: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDownloadTrack: (Track) -> Unit,
    onTogglePlay: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onCycleRepeatMode: () -> Unit,
    onOpenQueue: () -> Unit,
    onSelectChapter: (Track) -> Unit,
    onSetChaptersAsQueue: (Track, List<Track>) -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onToggleAutoPlayNextChapter: (Boolean) -> Unit,
    onAddCurrentToPlaylist: (Track) -> Unit,
    onFindAlternatives: (Track) -> Unit,
    onSetSpeed: (Float) -> Unit,
    onSetSleepTimer: (Int?) -> Unit,
    onAdjustLyricOffset: (Long) -> Unit,
    onRetryLyrics: () -> Unit,
    onUpdateTrim: (Long, Long) -> Unit,
) {
    val track = playbackState.currentTrack ?: return
    val context = LocalContext.current

    var showLyrics by remember { mutableStateOf(false) }
    var showMoreSheet by remember { mutableStateOf(false) }
    var showTrimDialog by remember { mutableStateOf(false) }
    var showChaptersSheet by remember { mutableStateOf(false) }

    // 从专辑封面动态提取柔和沉浸渐变主色
    var dominantColor by remember(track.coverUrl) { mutableStateOf(Color(0xFF1F1D2B)) }
    LaunchedEffect(track.coverUrl, enableDynamicColor) {
        if (!enableDynamicColor || track.coverUrl.isNullOrBlank()) {
            dominantColor = Color(0xFF1A1A20)
            return@LaunchedEffect
        }
        val extracted = withContext(Dispatchers.IO) {
            runCatching {
                val request = ImageRequest.Builder(context)
                    .data(track.coverUrl)
                    .allowHardware(false)
                    .build()
                val result = ImageLoader(context).execute(request) as? SuccessResult
                val bitmap: Bitmap = result?.image?.toBitmap() ?: return@runCatching null
                val palette = Palette.from(bitmap).generate()
                val swatch = palette.darkMutedSwatch ?: palette.mutedSwatch ?: palette.dominantSwatch
                swatch?.rgb?.let { Color(it) }
            }.getOrNull()
        }
        if (extracted != null) {
            dominantColor = extracted
        }
    }

    val backgroundBrush = Brush.verticalGradient(
        colors = listOf(
            dominantColor.copy(alpha = 0.92f),
            Color(0xFF121216),
            Color(0xFF0A0A0C),
        )
    )

    val onImmersive = Color(0xFFF4F4F5)
    val onImmersiveSubtle = Color(0xFFB4B4BC)

    var isSeeking by remember { mutableStateOf(false) }
    var sliderPos by remember { mutableFloatStateOf(0f) }
    val duration = playbackState.durationMs.coerceAtLeast(1L)
    val displayPos = if (isSeeking) sliderPos.toLong() else playbackState.positionMs

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundBrush)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 8.dp),
        ) {
            // 顶部极简导航栏
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = onCollapse) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "收起", tint = onImmersive)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Surface(
                        color = Color.White.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            text = sourceName,
                            style = MaterialTheme.typography.labelSmall,
                            color = onImmersive,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    playbackState.sleepTimerRemainingSec?.let { remain ->
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "定时关闭 ${remain / 60}:${(remain % 60).toString().padStart(2, '0')}",
                            style = MaterialTheme.typography.labelSmall,
                            color = onImmersiveSubtle,
                        )
                    }
                }
                IconButton(onClick = { showMoreSheet = true }) {
                    Icon(TeatimeIcons.MoreHoriz, contentDescription = "更多", tint = onImmersive)
                }
            }

            // 中央区域：大封面 <-> 全屏滚动歌词双视图切换
            AnimatedContent(
                targetState = showLyrics,
                label = "cover_or_lyrics",
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) { lyricsVisible ->
                if (!lyricsVisible) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable { showLyrics = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        CoverArtwork(
                            url = track.coverUrl,
                            size = 290.dp,
                            cornerRadius = 20.dp,
                        )
                    }
                } else {
                    LyricsPanel(
                        playbackState = playbackState,
                        onSeekTo = onSeekTo,
                        onAdjustOffset = onAdjustLyricOffset,
                        onRetryLyrics = onRetryLyrics,
                        onSwitchToCover = { showLyrics = false },
                    )
                }
            }

            // 多分 P / 视频合集专属快捷栏：与主队列“上一首/下一首”清晰分离，互不破坏歌单
            if (playbackState.currentTrackChapters.size > 1) {
                val chapters = playbackState.currentTrackChapters
                val curIdx = playbackState.currentChapterIndex.coerceIn(0, chapters.lastIndex)
                val hasPrevP = curIdx > 0
                val hasNextP = curIdx < chapters.lastIndex
                Surface(
                    color = Color.White.copy(alpha = 0.10f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            onClick = onPreviousChapter,
                            enabled = hasPrevP,
                        ) {
                            Text(
                                text = "‹ 上一P",
                                color = if (hasPrevP) onImmersive else onImmersiveSubtle.copy(alpha = 0.35f),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        TextButton(onClick = { showChaptersSheet = true }) {
                            Text(
                                text = "P${curIdx + 1} / ${chapters.size} · 选集",
                                color = Color(0xFFFFE4E6),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        TextButton(
                            onClick = onNextChapter,
                            enabled = hasNextP,
                        ) {
                            Text(
                                text = "下一P ›",
                                color = if (hasNextP) onImmersive else onImmersiveSubtle.copy(alpha = 0.35f),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }

            // 歌曲信息 + 收藏 / 歌词 / 换源 快捷栏
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = onImmersive,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = track.artist,
                        style = MaterialTheme.typography.bodyMedium,
                        color = onImmersiveSubtle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = "收藏",
                        tint = if (isFavorite) Color(0xFFFB7185) else onImmersive,
                    )
                }
                IconButton(
                    onClick = { if (!isDownloaded && downloadTask?.isDownloading != true) onDownloadTrack(track) },
                ) {
                    when {
                        downloadTask?.isDownloading == true -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = Color(0xFFFB7185),
                            )
                        }
                        isDownloaded -> {
                            Icon(
                                imageVector = TeatimeIcons.DownloadDone,
                                contentDescription = "已离线下载",
                                tint = Color(0xFFFB7185),
                            )
                        }
                        else -> {
                            Icon(
                                imageVector = TeatimeIcons.Download,
                                contentDescription = "离线下载",
                                tint = onImmersive,
                            )
                        }
                    }
                }
                IconButton(onClick = { showLyrics = !showLyrics }) {
                    Icon(
                        imageVector = TeatimeIcons.Lyrics,
                        contentDescription = "歌词",
                        tint = if (showLyrics) Color(0xFFFB7185) else onImmersive,
                    )
                }
                IconButton(onClick = { onFindAlternatives(track) }) {
                    Icon(
                        imageVector = TeatimeIcons.SwapHoriz,
                        contentDescription = "一键换源",
                        tint = onImmersive,
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 进度条
            Slider(
                value = displayPos.toFloat().coerceIn(0f, duration.toFloat()),
                onValueChange = {
                    isSeeking = true
                    sliderPos = it
                },
                onValueChangeFinished = {
                    isSeeking = false
                    onSeekTo(sliderPos.toLong())
                },
                valueRange = 0f..duration.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = onImmersive,
                    activeTrackColor = onImmersive,
                    inactiveTrackColor = Color.White.copy(alpha = 0.22f),
                ),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(formatDuration(displayPos), style = MaterialTheme.typography.labelSmall, color = onImmersiveSubtle)
                if (track.trimStartMs > 0 || track.trimEndMs > 0) {
                    Text(
                        text = "已裁剪 ${track.trimStartMs / 1000}s~${if (track.trimEndMs > 0) "${track.trimEndMs / 1000}s" else "末"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFFB7185),
                    )
                }
                Text(formatDuration(duration), style = MaterialTheme.typography.labelSmall, color = onImmersiveSubtle)
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 底部核心播控栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = onCycleRepeatMode) {
                    val repeatIcon = when (playbackState.repeatMode) {
                        PlayRepeatMode.LIST_LOOP -> TeatimeIcons.Repeat
                        PlayRepeatMode.SINGLE_LOOP -> TeatimeIcons.RepeatOne
                        PlayRepeatMode.SHUFFLE -> TeatimeIcons.Shuffle
                    }
                    Icon(repeatIcon, contentDescription = playbackState.repeatMode.label, tint = onImmersiveSubtle)
                }
                IconButton(onClick = onSkipPrevious, modifier = Modifier.size(48.dp)) {
                    Icon(TeatimeIcons.SkipPrevious, contentDescription = "上一首", tint = onImmersive, modifier = Modifier.size(34.dp))
                }
                FilledIconButton(
                    onClick = onTogglePlay,
                    modifier = Modifier.size(66.dp),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = onImmersive,
                        contentColor = Color(0xFF121216),
                    ),
                ) {
                    if (playbackState.isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(26.dp),
                            strokeWidth = 2.5.dp,
                            color = Color(0xFF121216),
                        )
                    } else {
                        Icon(
                            imageVector = if (playbackState.isPlaying) TeatimeIcons.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (playbackState.isPlaying) "暂停" else "播放",
                            modifier = Modifier.size(36.dp),
                        )
                    }
                }
                IconButton(onClick = onSkipNext, modifier = Modifier.size(48.dp)) {
                    Icon(TeatimeIcons.SkipNext, contentDescription = "下一首", tint = onImmersive, modifier = Modifier.size(34.dp))
                }
                IconButton(onClick = onOpenQueue) {
                    Icon(TeatimeIcons.QueueMusic, contentDescription = "播放队列", tint = onImmersiveSubtle)
                }
            }
        }
    }

    if (showMoreSheet) {
        ModalBottomSheet(onDismissRequest = { showMoreSheet = false }) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                Text(
                    text = "播放工具",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                ListItem(
                    headlineContent = { Text("收藏到自建歌单") },
                    leadingContent = { Icon(TeatimeIcons.PlaylistAdd, contentDescription = null) },
                    modifier = Modifier.clickable {
                        showMoreSheet = false
                        onAddCurrentToPlaylist(track)
                    },
                )
                ListItem(
                    headlineContent = { Text("单曲片头/片尾裁剪（跳过 MV 前奏）") },
                    supportingContent = { Text("当前：起点 ${track.trimStartMs / 1000}s / 终点 ${track.trimEndMs / 1000}s") },
                    leadingContent = { Icon(TeatimeIcons.ContentCut, contentDescription = null) },
                    modifier = Modifier.clickable {
                        showMoreSheet = false
                        showTrimDialog = true
                    },
                )
                ListItem(
                    headlineContent = { Text("倍速播放（当前 ${playbackState.playbackSpeed}x）") },
                    leadingContent = { Icon(TeatimeIcons.Speed, contentDescription = null) },
                    trailingContent = {
                        Row {
                            listOf(0.75f, 1.0f, 1.25f, 1.5f).forEach { speed ->
                                TextButton(onClick = { onSetSpeed(speed) }) {
                                    Text(
                                        text = "${speed}x",
                                        fontWeight = if (playbackState.playbackSpeed == speed) FontWeight.Bold else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                    },
                )
                ListItem(
                    headlineContent = { Text("定时关闭") },
                    leadingContent = { Icon(TeatimeIcons.Timer, contentDescription = null) },
                    trailingContent = {
                        Row {
                            TextButton(onClick = { onSetSleepTimer(null) }) { Text("关") }
                            TextButton(onClick = { onSetSleepTimer(15) }) { Text("15m") }
                            TextButton(onClick = { onSetSleepTimer(30) }) { Text("30m") }
                            TextButton(onClick = { onSetSleepTimer(60) }) { Text("60m") }
                        }
                    },
                )
                playbackState.currentStream?.let { stream ->
                    ListItem(
                        headlineContent = { Text("音频流信息") },
                        supportingContent = {
                            Text("${stream.mimeType ?: "unknown"} · ${stream.bitrateKbps ?: "--"} kbps · 来源 $sourceName")
                        },
                    )
                }
            }
        }
    }

    if (showChaptersSheet && playbackState.currentTrackChapters.size > 1) {
        val chapters = playbackState.currentTrackChapters
        val curIdx = playbackState.currentChapterIndex
        ModalBottomSheet(onDismissRequest = { showChaptersSheet = false }) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "分 P / 合集选集 (${chapters.size})",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    TextButton(
                        onClick = {
                            val target = chapters.getOrElse(curIdx) { chapters.first() }
                            onSetChaptersAsQueue(target, chapters)
                            showChaptersSheet = false
                        },
                    ) {
                        Text("全部设为队列")
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("播完自动连播下一 P", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "关闭后，当前 P 播完将直接切到歌单下一首",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = playbackState.autoPlayNextChapter,
                        onCheckedChange = onToggleAutoPlayNextChapter,
                    )
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(360.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    itemsIndexed(chapters) { idx, chapter ->
                        val isCurrent = idx == curIdx || chapter.uid == track.uid
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = chapter.title,
                                    color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            supportingContent = {
                                Text(
                                    text = if (chapter.durationMs > 0L) formatDuration(chapter.durationMs) else chapter.artist,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            },
                            modifier = Modifier.clickable {
                                onSelectChapter(chapter)
                                showChaptersSheet = false
                            },
                        )
                    }
                }
            }
        }
    }

    if (showTrimDialog) {
        var startSec by remember { mutableStateOf((track.trimStartMs / 1000L).toString()) }
        var endSec by remember { mutableStateOf((track.trimEndMs / 1000L).toString()) }
        AlertDialog(
            onDismissRequest = { showTrimDialog = false },
            title = { Text("设置片头/片尾裁剪") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "设为 0 表示不裁剪，适用于跳过官方 MV 开头静音或结尾字幕。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = startSec,
                        onValueChange = { startSec = it.filter(Char::isDigit) },
                        label = { Text("跳过开头（秒）") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = endSec,
                        onValueChange = { endSec = it.filter(Char::isDigit) },
                        label = { Text("提前结束于（秒，0=播完）") },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val s = (startSec.toLongOrNull() ?: 0L) * 1000L
                        val e = (endSec.toLongOrNull() ?: 0L) * 1000L
                        onUpdateTrim(s, e)
                        showTrimDialog = false
                    }
                ) { Text("保存并应用") }
            },
            dismissButton = {
                TextButton(onClick = { showTrimDialog = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun LyricsPanel(
    playbackState: PlaybackUiState,
    onSeekTo: (Long) -> Unit,
    onAdjustOffset: (Long) -> Unit,
    onRetryLyrics: () -> Unit,
    onSwitchToCover: () -> Unit,
) {
    val lyrics = playbackState.lyrics
    val effectivePos = playbackState.positionMs + playbackState.lyricOffsetMs
    val activeIndex = remember(lyrics, effectivePos) {
        lyrics.indexOfLast { it.timeMs <= effectivePos }.coerceAtLeast(0)
    }
    val listState = rememberLazyListState()

    LaunchedEffect(activeIndex, lyrics.size) {
        if (lyrics.isNotEmpty() && activeIndex in lyrics.indices) {
            listState.animateScrollToItem((activeIndex - 2).coerceAtLeast(0))
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (playbackState.isLoadingLyrics) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clickable(onClick = onSwitchToCover),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("正在匹配歌词...", color = Color(0xFFB4B4BC))
                }
            }
        } else if (lyrics.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clickable(onClick = onSwitchToCover),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "暂无匹配歌词\n点击空白处返回封面",
                        color = Color(0xFFB4B4BC),
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    TextButton(onClick = onRetryLyrics) {
                        Text("重新匹配歌词", color = Color(0xFFFB7185))
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 80.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                itemsIndexed(lyrics) { index, line ->
                    val isCurrent = index == activeIndex
                    Text(
                        text = line.text,
                        fontSize = if (isCurrent) 20.sp else 16.sp,
                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isCurrent) Color.White else Color.White.copy(alpha = 0.45f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSeekTo(line.timeMs) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { onAdjustOffset(-500L) }) {
                    Text("-0.5s", color = Color(0xFFB4B4BC))
                }
                Text(
                    text = "偏移 ${playbackState.lyricOffsetMs / 1000.0}s",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFB4B4BC),
                )
                TextButton(onClick = { onAdjustOffset(500L) }) {
                    Text("+0.5s", color = Color(0xFFB4B4BC))
                }
            }
        }
    }
}
