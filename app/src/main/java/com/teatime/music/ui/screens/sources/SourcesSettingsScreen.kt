package com.teatime.music.ui.screens.sources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.teatime.music.BuildConfig
import com.teatime.music.source.RegisteredSource
import com.teatime.music.source.SourceTestResult
import com.teatime.music.ui.components.TeatimeIcons
import com.teatime.music.ui.components.formatBytes
import com.teatime.music.ui.theme.AppThemeMode
import kotlinx.coroutines.launch

private val HTML_RULE_TEMPLATE = """
{
  "id": "custom_web_demo",
  "name": "自定义网页示例源",
  "type": "html",
  "version": "1.0.0",
  "description": "基于 Jsoup CSS 选择器的声明式音频规则",
  "baseUrl": "https://example.com",
  "searchUrlTemplate": "https://example.com/search?q=@keyword&page=@page",
  "listSelector": ".track-list .item",
  "titleSelector": ".title",
  "artistSelector": ".artist",
  "linkSelector": "a",
  "coverSelector": "img",
  "audioUrlSelector": "audio source[src], audio[src]"
}
""".trimIndent()

private val RSS_RULE_TEMPLATE = """
{
  "id": "custom_rss_radio",
  "name": "公开 RSS 音频电台",
  "type": "rss",
  "version": "1.0.0",
  "description": "解析标准播客 / 音乐电台 RSS Feed",
  "baseUrl": "https://example.com/feed.xml",
  "searchUrlTemplate": "https://example.com/feed.xml"
}
""".trimIndent()

@Composable
fun SourcesSettingsScreen(
    registeredSources: List<RegisteredSource>,
    repoCount: Int,
    downloadedCount: Int,
    downloadedBytes: Long,
    streamCacheBytes: Long,
    streamCacheLimitMb: Int,
    biliCookieConfigured: Boolean,
    themeMode: AppThemeMode,
    dynamicPlayerColor: Boolean,
    enableOnlineLyrics: Boolean,
    onOpenRuleRepo: () -> Unit,
    onSaveBiliCookie: (String) -> Unit,
    onToggleSource: (String, Boolean) -> Unit,
    onDeleteCustomRule: (String) -> Unit,
    onTestSource: suspend (String) -> SourceTestResult,
    onImportRuleJson: (String) -> String?,
    onImportRulesFromUrl: suspend (String) -> Result<Int>,
    onChangeThemeMode: (AppThemeMode) -> Unit,
    onToggleDynamicColor: (Boolean) -> Unit,
    onToggleOnlineLyrics: (Boolean) -> Unit,
    onChangeCacheLimitMb: (Int) -> Unit,
    onClearStreamCache: suspend () -> Unit,
    onClearAllDownloads: suspend () -> Unit,
    onExportBackup: suspend () -> String,
    onImportBackup: suspend (String) -> Result<String>,
) {
    val scope = rememberCoroutineScope()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    var showImportRuleDialog by remember { mutableStateOf(false) }
    var importByUrlMode by remember { mutableStateOf(true) }
    var ruleUrlInput by remember { mutableStateOf("") }
    var ruleJsonInput by remember { mutableStateOf("") }
    var importRuleError by remember { mutableStateOf<String?>(null) }
    var isImportingUrl by remember { mutableStateOf(false) }

    var exportedBackupText by remember { mutableStateOf<String?>(null) }
    var showImportBackupDialog by remember { mutableStateOf(false) }
    var backupJsonInput by remember { mutableStateOf("") }
    var backupStatusMsg by remember { mutableStateOf<String?>(null) }
    var showBiliCookieDialog by remember { mutableStateOf(false) }
    var biliCookieInput by remember { mutableStateOf("") }

    val testResults = remember { mutableStateMapOf<String, String>() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("音源与设置", style = MaterialTheme.typography.headlineSmall)
                TextButton(onClick = {
                    importRuleError = null
                    showImportRuleDialog = true
                }) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("导入源")
                }
            }
        }

        // 类 Kazumi 公共规则仓库卡片入口
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = TeatimeIcons.CloudDownload,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("公共规则仓库", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (repoCount > 0) "已添加 $repoCount 个仓库 · 一键安装与更新规则" else "添加 GitHub / 静态 JSON 仓库 URL 浏览并安装音源",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FilledTonalButton(onClick = onOpenRuleRepo) {
                        Text("进入")
                    }
                }
            }
        }

        item {
            Text(
                text = "已注册音源（壳与源解耦）",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        items(registeredSources, key = { it.source.id }) { reg ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                tonalElevation = 1.dp,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(reg.source.displayName, style = MaterialTheme.typography.titleMedium)
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = reg.source.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = {
                            testResults[reg.source.id] = "检测中..."
                            scope.launch {
                                val res = onTestSource(reg.source.id)
                                testResults[reg.source.id] = res.message
                            }
                        }) {
                            Icon(
                                imageVector = TeatimeIcons.NetworkCheck,
                                contentDescription = "测试连通性",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        if (reg.isCustomRule) {
                            IconButton(onClick = { onDeleteCustomRule(reg.source.id) }) {
                                Icon(
                                    imageVector = TeatimeIcons.DeleteOutline,
                                    contentDescription = "删除规则",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                        Switch(
                            checked = reg.enabled,
                            onCheckedChange = { onToggleSource(reg.source.id, it) },
                        )
                    }
                    testResults[reg.source.id]?.let { msg ->
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (msg.startsWith("正常")) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                tonalElevation = 1.dp,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("B 站可选 Cookie（仅本地存储）", style = MaterialTheme.typography.titleMedium)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = if (biliCookieConfigured) {
                                "已配置本地 Cookie · 搜索更稳定且可解锁更高音质"
                            } else {
                                "未配置（匿名模式）· 偶发 412/-352 风控时可按需填入"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(onClick = { showBiliCookieDialog = true }) {
                        Text(if (biliCookieConfigured) "管理" else "配置")
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(4.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "外观与播放体验",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                tonalElevation = 1.dp,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("主题模式", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AppThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = themeMode == mode,
                                onClick = { onChangeThemeMode(mode) },
                                label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("播放页封面动态取色", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "根据专辑封面主色调生成低饱和度沉浸渐变背景",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = dynamicPlayerColor, onCheckedChange = onToggleDynamicColor)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("公共歌词自动匹配 (LRCLIB)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "当音源无歌词时，自动按歌名与歌手匹配同步 LRC 歌词",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = enableOnlineLyrics, onCheckedChange = onToggleOnlineLyrics)
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                tonalElevation = 1.dp,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("离线下载与边播边缓存", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "已下载：$downloadedCount 首（${formatBytes(downloadedBytes)}） · 边播缓存：${formatBytes(streamCacheBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "边播边缓存上限（下次重启生效）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(100, 300, 500, 1024).forEach { mb ->
                            val label = if (mb >= 1024) "1GB" else "${mb}MB"
                            FilterChip(
                                selected = streamCacheLimitMb == mb,
                                onClick = { onChangeCacheLimitMb(mb) },
                                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { scope.launch { onClearStreamCache() } },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("清理流缓存")
                        }
                        OutlinedButton(
                            onClick = { scope.launch { onClearAllDownloads() } },
                            enabled = downloadedCount > 0,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("清空已下载")
                        }
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                tonalElevation = 1.dp,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("歌单与收藏备份 (JSON)", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "仅备份歌曲逻辑标识与自建歌单结构，轻量易迁移",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val json = onExportBackup()
                                    clipboard.setText(AnnotatedString(json))
                                    exportedBackupText = json
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(TeatimeIcons.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("导出并复制")
                        }
                        OutlinedButton(
                            onClick = {
                                backupStatusMsg = null
                                showImportBackupDialog = true
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(TeatimeIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("导入恢复")
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Teatime v${BuildConfig.VERSION_NAME} · 纯净原生 Android 轻量化架构",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            )
        }
    }

    if (showImportRuleDialog) {
        AlertDialog(
            onDismissRequest = { if (!isImportingUrl) showImportRuleDialog = false },
            title = { Text("导入外部音源") },
            text = {
                Column {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = importByUrlMode,
                            onClick = {
                                importByUrlMode = true
                                importRuleError = null
                            },
                            label = { Text("URL / RSS 链接") },
                        )
                        FilterChip(
                            selected = !importByUrlMode,
                            onClick = {
                                importByUrlMode = false
                                importRuleError = null
                            },
                            label = { Text("粘贴 JSON") },
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))

                    if (importByUrlMode) {
                        Text(
                            text = "支持单条/批量 JSON 规则链接、规则仓库 index.json 或公开播客 RSS 链接：",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = ruleUrlInput,
                            onValueChange = { ruleUrlInput = it },
                            placeholder = { Text("https://.../rule.json 或 feed.xml") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = { ruleJsonInput = HTML_RULE_TEMPLATE }) { Text("HTML 模板") }
                            TextButton(onClick = { ruleJsonInput = RSS_RULE_TEMPLATE }) { Text("RSS 模板") }
                        }
                        OutlinedTextField(
                            value = ruleJsonInput,
                            onValueChange = { ruleJsonInput = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp),
                            textStyle = MaterialTheme.typography.bodySmall,
                        )
                    }

                    if (!importRuleError.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = importRuleError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isImportingUrl,
                    onClick = {
                        if (importByUrlMode) {
                            val target = ruleUrlInput.trim()
                            if (target.isEmpty()) {
                                importRuleError = "请输入有效链接"
                                return@TextButton
                            }
                            isImportingUrl = true
                            importRuleError = null
                            scope.launch {
                                val res = onImportRulesFromUrl(target)
                                isImportingUrl = false
                                if (res.isSuccess) {
                                    ruleUrlInput = ""
                                    showImportRuleDialog = false
                                } else {
                                    importRuleError = "导入失败：${res.exceptionOrNull()?.localizedMessage}"
                                }
                            }
                        } else {
                            val err = onImportRuleJson(ruleJsonInput)
                            if (err == null) {
                                ruleJsonInput = ""
                                showImportRuleDialog = false
                            } else {
                                importRuleError = err
                            }
                        }
                    }
                ) {
                    if (isImportingUrl) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text("导入并启用")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isImportingUrl,
                    onClick = { showImportRuleDialog = false },
                ) { Text("取消") }
            },
        )
    }

    exportedBackupText?.let { jsonText ->
        AlertDialog(
            onDismissRequest = { exportedBackupText = null },
            title = { Text("备份 JSON 已复制到剪贴板") },
            text = {
                OutlinedTextField(
                    value = jsonText,
                    onValueChange = {},
                    readOnly = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    textStyle = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                TextButton(onClick = { exportedBackupText = null }) { Text("完成") }
            },
        )
    }

    if (showImportBackupDialog) {
        AlertDialog(
            onDismissRequest = { showImportBackupDialog = false },
            title = { Text("导入歌单备份 JSON") },
            text = {
                Column {
                    OutlinedTextField(
                        value = backupJsonInput,
                        onValueChange = { backupJsonInput = it },
                        placeholder = { Text("粘贴之前导出的备份 JSON...") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                        textStyle = MaterialTheme.typography.bodySmall,
                    )
                    backupStatusMsg?.let { msg ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            val res = onImportBackup(backupJsonInput)
                            if (res.isSuccess) {
                                backupJsonInput = ""
                                showImportBackupDialog = false
                            } else {
                                backupStatusMsg = "导入失败：${res.exceptionOrNull()?.localizedMessage}"
                            }
                        }
                    }
                ) { Text("导入合并") }
            },
            dismissButton = {
                TextButton(onClick = { showImportBackupDialog = false }) { Text("取消") }
            },
        )
    }

    if (showBiliCookieDialog) {
        AlertDialog(
            onDismissRequest = { showBiliCookieDialog = false },
            title = { Text("配置 B 站本地 Cookie") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "可选功能：仅保存在本机 DataStore，不会上传到任何第三方服务器。填入包含 SESSDATA 的 Cookie 字符串可有效缓解匿名搜索风控并提升音质。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = biliCookieInput,
                        onValueChange = { biliCookieInput = it },
                        placeholder = { Text("SESSDATA=...; buvid3=...;") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        textStyle = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSaveBiliCookie(biliCookieInput)
                        biliCookieInput = ""
                        showBiliCookieDialog = false
                    }
                ) { Text("保存生效") }
            },
            dismissButton = {
                Row {
                    if (biliCookieConfigured) {
                        TextButton(
                            onClick = {
                                onSaveBiliCookie("")
                                biliCookieInput = ""
                                showBiliCookieDialog = false
                            }
                        ) { Text("清除", color = MaterialTheme.colorScheme.error) }
                    }
                    TextButton(onClick = { showBiliCookieDialog = false }) { Text("取消") }
                }
            },
        )
    }
}
