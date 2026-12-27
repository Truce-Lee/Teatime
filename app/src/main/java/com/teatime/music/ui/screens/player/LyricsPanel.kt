package com.teatime.music.ui.screens.player

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.teatime.music.attempt
import com.teatime.music.domain.model.LyricTimeline
import com.teatime.music.domain.model.Track
import com.teatime.music.player.LyricController
import com.teatime.music.player.LyricState
import com.teatime.music.player.PlaybackUiState
import com.teatime.music.source.lyrics.LyricMatch
import com.teatime.music.source.lyrics.TrackMetadataParser
import com.teatime.music.ui.components.formatDuration
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun LyricsPanel(
    progressMs: Long,
    playbackState: PlaybackUiState,
    controller: LyricController,
    online: Boolean,
    onSeekTo: (Long) -> Unit,
    onSwitchToCover: () -> Unit,
) {
    val track = playbackState.currentTrack ?: return
    val state by controller.state.collectAsStateWithLifecycle()
    val timing = state.timing
    if (timing.uid != track.uid) return
    val result = state.result
    val document = result.document
    val lines = document?.lines.orEmpty()
    val plain = document?.plain.orEmpty()
    val timeline = LyricTimeline(track.trimStartMs, timing.offsetMs, timing.clipRelative ?: result.clipRelative)
    val active = timeline.active(lines, progressMs)
    var showOptions by rememberSaveable(track.uid) { mutableStateOf(false) }
    val resolver = LocalContext.current.applicationContext.contentResolver
    var pendingUid by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val uid = pendingUid
        pendingUid = null
        if (uri != null && uid == track.uid) {
            showOptions = false
            controller.importFile(uid) { resolver.openInputStream(uri) }
        }
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when {
                state.loading -> CircularProgressIndicator(Modifier.size(28.dp), color = Color.White)
                lines.isEmpty() && plain.isEmpty() -> Text(
                    if (document?.instrumental == true) "纯音乐" else result.message.ifBlank { "暂无歌词" },
                    color = Color.White.copy(alpha = .75f), textAlign = TextAlign.Center,
                    modifier = Modifier.clickable(onClick = onSwitchToCover).padding(12.dp),
                )
                else -> key(track.uid) {
                    val list = rememberLazyListState()
                    LaunchedEffect(document, active) {
                        list.animateScrollToItem((active - 2).coerceAtLeast(0))
                    }
                    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(vertical = 40.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(lines.size + plain.size) { i ->
                            val line = lines.getOrNull(i)
                            Text(
                                text = line?.text ?: plain[i], textAlign = TextAlign.Center,
                                fontSize = if (i == active) 20.sp else 16.sp,
                                fontWeight = if (i == active) FontWeight.SemiBold else FontWeight.Normal,
                                color = Color.White.copy(alpha = if (line == null || i == active) 1f else .55f),
                                modifier = Modifier.fillMaxWidth().clickable(enabled = line != null) {
                                    if (line != null) onSeekTo(timeline.seek(line.timeMs, playbackState.durationMs))
                                }.padding(4.dp),
                            )
                        }
                    }
                }
            }
        }
        state.error?.let { Text(it, color = Color(0xFFFFACAC), maxLines = 2, style = MaterialTheme.typography.bodySmall) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (lines.isNotEmpty() && !state.loading) {
                TextButton(onClick = { controller.adjust(timing.copy(offsetMs = timing.offsetMs - 500)) }) { Text("−0.5s", color = Color.White) }
                TextButton(onClick = { controller.adjust(timing.copy(offsetMs = 0)) }) { Text("${timing.offsetMs / 1000.0}s", color = Color.White) }
                TextButton(onClick = { controller.adjust(timing.copy(offsetMs = timing.offsetMs + 500)) }) { Text("+0.5s", color = Color.White) }
            }
            TextButton(onClick = { showOptions = true }) { Text("歌词匹配", color = Color(0xFFFB7185)) }
        }
    }
    if (showOptions) key(track.uid) {
        LyricOptions(track, controller, state, online, onDismiss = { showOptions = false }, onImport = {
            pendingUid = track.uid
            picker.launch(arrayOf("*/*"))
        })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LyricOptions(
    track: Track,
    controller: LyricController,
    state: LyricState,
    online: Boolean,
    onDismiss: () -> Unit,
    onImport: () -> Unit,
) {
    val initial = remember(track) { TrackMetadataParser.parse(track) }
    var title by rememberSaveable { mutableStateOf(initial.title) }
    var artist by rememberSaveable { mutableStateOf(initial.artist) }
    var results by remember { mutableStateOf<List<LyricMatch>?>(null) }
    var selected by remember { mutableStateOf<LyricMatch?>(null) }
    var unbind by remember { mutableStateOf(false) }
    var replaceFile by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val timing = state.timing
    val result = state.result
    fun edited() {
        job?.cancel()
        job = null
        results = emptyList()
        message = ""
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.fillMaxWidth().imePadding(), contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text("歌词匹配", style = MaterialTheme.typography.titleLarge) }
            item {
                val source = if (result.manual) "已绑定 · ${result.origin}" else result.origin.ifBlank { result.message }
                Text(if (state.loading) "正在匹配…" else source, style = MaterialTheme.typography.bodySmall)
            }
            item {
                Row {
                    TextButton(onClick = { if (result.manual) replaceFile = true else onImport() }) { Text("导入 LRC / TXT") }
                    if (result.manual) TextButton(onClick = { unbind = true }) { Text("解除绑定") }
                    else TextButton(onClick = { controller.reload(track.uid); onDismiss() }) { Text("重新匹配") }
                }
            }
            if (track.trimStartMs > 0 && !state.loading) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("从裁剪起点计时", Modifier.weight(1f))
                    Switch(timing.clipRelative ?: result.clipRelative, { controller.adjust(timing.copy(clipRelative = it)) })
                }
            }
            if (online) {
                item {
                    OutlinedTextField(title, { edited(); title = it.take(256) }, Modifier.fillMaxWidth(),
                        label = { Text("歌名") }, singleLine = true)
                }
                item {
                    OutlinedTextField(artist, { edited(); artist = it.take(256) }, Modifier.fillMaxWidth(),
                        label = { Text("歌手（可留空）") }, singleLine = true)
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { edited(); val old = title; title = artist; artist = old }) { Text("互换歌名与歌手") }
                        Spacer(Modifier.weight(1f))
                        Button(enabled = title.isNotBlank() && job == null, onClick = {
                            edited()
                            val query = initial.copy(title = title.trim(), artist = artist.trim())
                            job = scope.launch {
                                attempt { controller.search(query) }.onSuccess {
                                    results = it
                                    if (it.isEmpty()) message = "没有结果，请修改关键词"
                                }.onFailure { message = "搜索失败，请稍后重试" }
                                job = null
                            }
                        }) { Text(if (job == null) "搜索" else "搜索中…") }
                    }
                }
            } else item { Text("在线歌词已关闭，可在设置中开启。") }
            if (message.isNotEmpty()) item { Text(message, style = MaterialTheme.typography.bodySmall) }
            if (online) items(results ?: result.choices) { match ->
                val c = match.candidate
                ListItem(
                    headlineContent = { Text(c.title, maxLines = 2) },
                    supportingContent = { Text(listOf(c.artist, c.album, match.source.displayName, c.kind,
                        if (c.durationMs > 0) formatDuration(c.durationMs) else "").filter { it.isNotBlank() }.joinToString(" · "), maxLines = 3) },
                    trailingContent = { Text("${match.score} 分") },
                    modifier = Modifier.clickable { selected = match },
                )
            }
            item {
                TextButton(onClick = {
                    scope.launch {
                        message = attempt { controller.clearCache() }.fold(
                            { "已清除 $it 条自动缓存，绑定和偏移已保留" }, { "清理失败" })
                    }
                }) { Text("清除全部自动歌词缓存") }
            }
        }
    }
    val choice = selected
    if (choice != null || unbind || replaceFile) {
        val dismiss = { selected = null; unbind = false; replaceFile = false }
        AlertDialog(onDismissRequest = dismiss,
            title = { Text(if (unbind) "解除歌词绑定？" else "替换本曲歌词？") },
            text = { Text(if (replaceFile) "导入成功后会替换当前的本地副本。"
                else if (choice == null) "将删除本曲已绑定的歌词副本，并重新自动匹配。"
                else "${choice.candidate.title} · ${choice.candidate.artist}\n将替换本曲已绑定的歌词，在本机离线保存。") },
            confirmButton = { TextButton(onClick = {
                if (replaceFile) {
                    replaceFile = false
                    onImport()
                } else {
                    if (choice == null) controller.reload(track.uid, unbind = true) else controller.select(track.uid, choice)
                    onDismiss()
                }
            }) { Text("确定") } },
            dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
        )
    }
}
