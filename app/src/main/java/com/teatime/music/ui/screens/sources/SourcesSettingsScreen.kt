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

private enum class ImportSourceMode(val label: String) {
    URL("URL / .js / RSS"),
    JS_SCRIPT("粘贴 JS 插件"),
    JSON_RULE("粘贴 JSON"),
}

private val JS_PLUGIN_TEMPLATE = """
// Teatime QuickJS 外部音源插件模板
globalThis.teatimePlugin = {
  id: "demo_js_plugin",
  name: "示例 JS 插件",
  version: "1.0.0",
  author: "Community",
  description: "通过 QuickJS 沙箱调用公开 HTTP API 的插件模板",
  supportsChapters: false,

  async searchTracks(query, page) {
    const url = "https://api.audius.co/v1/tracks/search?query=" +
      encodeURIComponent(query || "lofi") + "&limit=10&app_name=TeatimeJS";
    const resp = JSON.parse(await teatime.httpGet(url));
    const json = JSON.parse(resp.body);
    return (json.data || []).map(item => ({
      trackId: item.id,
      title: item.title,
      artist: (item.user && item.user.name) || "Artist",
      album: item.genre || "Audius",
      coverUrl: item.artwork ? item.artwork["480x480"] : null,
      durationMs: (item.duration || 0) * 1000
    }));
  },

  async resolveStream(track) {
    return {
      url: "https://api.audius.co/v1/tracks/" + track.trackId + "/stream?app_name=TeatimeJS",
      mimeType: "audio/mpeg",
      bitrateKbps: 320
    };
  }
};
""".trimIndent()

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
    configuredCookieSourceIds: Set<String>,
    themeMode: AppThemeMode,
    dynamicPlayerColor: Boolean,
    enableOnlineLyrics: Boolean,
    onOpenRuleRepo: () -> Unit,
    onSaveSourceCookie: (String, String) -> Unit,
    onToggleSource: (String, Boolean) -> Unit,
    onDeleteCustomRule: (String) -> Unit,
    onTestSource: suspend (String) -> SourceTestResult,
    onImportRuleJson: (String) -> String?,
    onImportJsPlugin: suspend (String) -> Result<String>,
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
    var importMode by remember { mutableStateOf(ImportSourceMode.URL) }
    var ruleUrlInput by remember { mutableStateOf("") }
    var jsScriptInput by remember { mutableStateOf("") }
    var ruleJsonInput by remember { mutableStateOf("") }
    var importRuleError by remember { mutableStateOf<String?>(null) }
    var isImporting by remember { mutableStateOf(false) }

    var editingCookieSource by remember { mutableStateOf<RegisteredSource?>(null) }
    var cookieInput by remember { mutableStateOf("") }

    var exportedBackupText by remember { mutableStateOf<String?>(null) }
    var showImportBackupDialog by remember { mutableStateOf(false) }
    var backupJsonInput by remember { mutableStateOf("") }
    var backupStatusMsg by remember { mutableStateOf<String?>(null) }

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
                    Text("导入插件")
                }
            }
        }

        // 类 Kazumi 公共规则/插件仓库入口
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
                        Text("公共规则 / 插件仓库", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (repoCount > 0) "已添加 $repoCount 个仓库 · 支持 JS 插件与 HTML/RSS 规则" else "添加外部 index.json 仓库地址，一键安装与更新插件",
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
                text = "已注册音源（壳与源完全解耦）",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        items(registeredSources, key = { it.source.id }) { reg ->
            val hasCustomCookie = reg.source.id in configuredCookieSourceIds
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(reg.source.displayName, style = MaterialTheme.typography.titleMedium)
                                if (reg.isCustomRule) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        shape = RoundedCornerShape(4.dp),
                                    ) {
                                        Text(
                                            text = reg.ruleType.uppercase(),
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = reg.source.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (reg.isCustomRule) {
                            IconButton(onClick = {
                                cookieInput = ""
                                editingCookieSource = reg
                            }) {
                                Icon(
                                    imageVector = TeatimeIcons.Key,
                                    contentDescription = "配置可选 Cookie",
                                    tint = if (hasCustomCookie) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(19.dp),
                                )
                            }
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
                                    contentDescription = "删除插件",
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
                    Text("离线缓存与边播边缓存", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "已缓存曲目：$downloadedCount 首（${formatBytes(downloadedBytes)}） · 流缓存：${formatBytes(streamCacheBytes)}",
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
                            Text("清空离线曲目")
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
                text = "Teatime v${BuildConfig.VERSION_NAME} · 原生轻量化 QuickJS 插件架构",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            )
        }
    }

    if (showImportRuleDialog) {
        AlertDialog(
            onDismissRequest = { if (!isImporting) showImportRuleDialog = false },
            title = { Text("导入外部音源插件") },
            text = {
                Column {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ImportSourceMode.entries.forEach { mode ->
                            FilterChip(
                                selected = importMode == mode,
                                onClick = {
                                    importMode = mode
                                    importRuleError = null
                                },
                                label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))

                    when (importMode) {
                        ImportSourceMode.URL -> {
                            Text(
                                text = "支持 .js 插件直链、规则仓库 index.json、JSON 规则链接或公开 RSS 链接：",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = ruleUrlInput,
                                onValueChange = { ruleUrlInput = it },
                                placeholder = { Text("https://.../plugin.js 或 index.json") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        ImportSourceMode.JS_SCRIPT -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "导出 globalThis.teatimePlugin",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                TextButton(onClick = { jsScriptInput = JS_PLUGIN_TEMPLATE }) {
                                    Text("填入 JS 模板")
                                }
                            }
                            OutlinedTextField(
                                value = jsScriptInput,
                                onValueChange = { jsScriptInput = it },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(220.dp),
                                textStyle = MaterialTheme.typography.bodySmall,
                            )
                        }

                        ImportSourceMode.JSON_RULE -> {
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
                    enabled = !isImporting,
                    onClick = {
                        when (importMode) {
                            ImportSourceMode.URL -> {
                                val target = ruleUrlInput.trim()
                                if (target.isEmpty()) {
                                    importRuleError = "请输入有效链接"
                                    return@TextButton
                                }
                                isImporting = true
                                importRuleError = null
                                scope.launch {
                                    val res = onImportRulesFromUrl(target)
                                    isImporting = false
                                    if (res.isSuccess) {
                                        ruleUrlInput = ""
                                        showImportRuleDialog = false
                                    } else {
                                        importRuleError = "导入失败：${res.exceptionOrNull()?.localizedMessage}"
                                    }
                                }
                            }

                            ImportSourceMode.JS_SCRIPT -> {
                                val script = jsScriptInput.trim()
                                if (script.isEmpty()) {
                                    importRuleError = "请粘贴 JS 插件代码"
                                    return@TextButton
                                }
                                isImporting = true
                                importRuleError = null
                                scope.launch {
                                    val res = onImportJsPlugin(script)
                                    isImporting = false
                                    if (res.isSuccess) {
                                        jsScriptInput = ""
                                        showImportRuleDialog = false
                                    } else {
                                        importRuleError = "脚本解析失败：${res.exceptionOrNull()?.localizedMessage}"
                                    }
                                }
                            }

                            ImportSourceMode.JSON_RULE -> {
                                val err = onImportRuleJson(ruleJsonInput)
                                if (err == null) {
                                    ruleJsonInput = ""
                                    showImportRuleDialog = false
                                } else {
                                    importRuleError = err
                                }
                            }
                        }
                    }
                ) {
                    if (isImporting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text("导入并启用")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isImporting,
                    onClick = { showImportRuleDialog = false },
                ) { Text("取消") }
            },
        )
    }

    editingCookieSource?.let { reg ->
        val hasExisting = reg.source.id in configuredCookieSourceIds
        AlertDialog(
            onDismissRequest = { editingCookieSource = null },
            title = { Text("配置「${reg.source.displayName}」本地 Cookie") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "可选功能：仅保存在本机 DataStore，不会上传到任何第三方服务器，仅注入该插件发出的请求中。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = cookieInput,
                        onValueChange = { cookieInput = it },
                        placeholder = { Text("key1=value1; key2=value2;") },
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
                        onSaveSourceCookie(reg.source.id, cookieInput)
                        editingCookieSource = null
                    }
                ) { Text("保存生效") }
            },
            dismissButton = {
                Row {
                    if (hasExisting) {
                        TextButton(
                            onClick = {
                                onSaveSourceCookie(reg.source.id, "")
                                editingCookieSource = null
                            }
                        ) { Text("清除", color = MaterialTheme.colorScheme.error) }
                    }
                    TextButton(onClick = { editingCookieSource = null }) { Text("取消") }
                }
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
}
