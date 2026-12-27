package com.teatime.music.ui.screens.sources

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.teatime.music.attempt
import com.teatime.music.source.engine.SourceRule
import com.teatime.music.source.repo.RepoRuleItem
import com.teatime.music.source.repo.RuleRepositoryClient
import com.teatime.music.source.repo.RuleRepositoryIndex
import com.teatime.music.ui.components.TeatimeIcons
import kotlinx.coroutines.launch

/**
 * 公共规则仓库页面（参考 Kazumi 规则仓库体验）：
 * 支持添加任意托管在 GitHub Raw / 静态站点的 index.json 公共仓库地址，
 * 浏览清单并一键安装或更新规则。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RuleRepoScreen(
    repoUrls: List<String>,
    installedRuleIds: Set<String>,
    repoClient: RuleRepositoryClient,
    onBack: () -> Unit,
    onAddRepoUrl: (String) -> Unit,
    onRemoveRepoUrl: (String) -> Unit,
    onInstallRule: suspend (SourceRule) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var selectedRepoUrl by remember(repoUrls) { mutableStateOf(repoUrls.firstOrNull()) }
    var isLoading by remember { mutableStateOf(false) }
    var currentIndex by remember { mutableStateOf<RuleRepositoryIndex?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var installingId by remember { mutableStateOf<String?>(null) }

    var showAddRepoDialog by remember { mutableStateOf(false) }
    var newRepoInput by remember { mutableStateOf("") }

    fun loadRepo(url: String?) {
        if (url.isNullOrBlank()) {
            currentIndex = null
            errorMessage = null
            return
        }
        scope.launch {
            isLoading = true
            errorMessage = null
            val res = repoClient.fetchRepositoryIndex(url)
            if (res.isSuccess) {
                currentIndex = res.getOrThrow()
            } else {
                currentIndex = null
                errorMessage = "拉取仓库失败：${res.exceptionOrNull()?.localizedMessage ?: "网络错误"}"
            }
            isLoading = false
        }
    }

    LaunchedEffect(selectedRepoUrl) {
        loadRepo(selectedRepoUrl)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("公共规则仓库") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                }
            },
            actions = {
                if (selectedRepoUrl != null) {
                    IconButton(onClick = { loadRepo(selectedRepoUrl) }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新仓库")
                    }
                }
                TextButton(onClick = { showAddRepoDialog = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("添加仓库")
                }
            },
        )

        if (repoUrls.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repoUrls.forEach { url ->
                    val label = url.substringAfter("://").substringBefore('/').ifBlank { url }
                    FilterChip(
                        selected = selectedRepoUrl == url,
                        onClick = { selectedRepoUrl = url },
                        label = { Text(label) },
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    onRemoveRepoUrl(url)
                                    if (selectedRepoUrl == url) {
                                        selectedRepoUrl = repoUrls.firstOrNull { it != url }
                                    }
                                },
                                modifier = Modifier.size(18.dp),
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "删除仓库", modifier = Modifier.size(14.dp))
                            }
                        },
                    )
                }
            }
        }

        when {
            repoUrls.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                imageVector = TeatimeIcons.CloudDownload,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(40.dp),
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text("尚未添加公共规则仓库", style = MaterialTheme.typography.titleLarge)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "与 Kazumi 类似，Teatime 本身不绑定第三方仓库。你可以添加任意托管在 GitHub Raw 或静态服务器上的 index.json 规则仓库链接，一键浏览和安装音源规则。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Button(onClick = { showAddRepoDialog = true }) {
                                Icon(Icons.Rounded.Add, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("添加第一个仓库地址")
                            }
                        }
                    }
                }
            }

            isLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }

            errorMessage != null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(errorMessage!!, color = MaterialTheme.colorScheme.error)
                        Spacer(modifier = Modifier.height(12.dp))
                        TextButton(onClick = { loadRepo(selectedRepoUrl) }) { Text("重试") }
                    }
                }
            }

            currentIndex != null -> {
                val repo = currentIndex!!
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item {
                        Column(modifier = Modifier.padding(bottom = 4.dp)) {
                            Text(repo.name, style = MaterialTheme.typography.titleLarge)
                            if (repo.description.isNotBlank()) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = repo.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    items(repo.rules, key = { it.id }) { item ->
                        RepoRuleCard(
                            item = item,
                            isInstalled = item.id in installedRuleIds,
                            isInstalling = installingId == item.id,
                            onInstall = {
                                installingId = item.id
                                scope.launch {
                                    val detail = attempt {
                                        onInstallRule(repoClient.fetchRuleDetail(item).getOrThrow())
                                    }
                                    detail.exceptionOrNull()?.let { err ->
                                        errorMessage = "安装失败：${err.localizedMessage}"
                                    }
                                    installingId = null
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (showAddRepoDialog) {
        AlertDialog(
            onDismissRequest = { showAddRepoDialog = false },
            title = { Text("添加公共规则仓库") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "输入仓库索引 JSON 地址（例如 GitHub Raw 的 index.json，项目根目录已附带 rules-repo-example/index.json 规范示例）：",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = newRepoInput,
                        onValueChange = { newRepoInput = it },
                        placeholder = { Text("https://raw.githubusercontent.com/.../index.json") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = newRepoInput.trim()
                        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                            onAddRepoUrl(trimmed)
                            selectedRepoUrl = trimmed
                            newRepoInput = ""
                            showAddRepoDialog = false
                        }
                    }
                ) { Text("添加并加载") }
            },
            dismissButton = {
                TextButton(onClick = { showAddRepoDialog = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun RepoRuleCard(
    item: RepoRuleItem,
    isInstalled: Boolean,
    isInstalling: Boolean,
    onInstall: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 1.dp,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.name, style = MaterialTheme.typography.titleMedium)
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(4.dp),
                    ) {
                        Text(
                            text = "${item.type.uppercase()} v${item.version}",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = item.description.ifBlank { "作者：${item.author}" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            FilledTonalButton(
                onClick = onInstall,
                enabled = !isInstalling,
            ) {
                if (isInstalling) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(if (isInstalled) "更新" else "安装")
                }
            }
        }
    }
}
