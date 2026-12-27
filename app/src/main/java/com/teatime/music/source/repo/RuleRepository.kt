package com.teatime.music.source.repo

import com.teatime.music.attempt
import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.source.engine.QuickJsMusicSource
import com.teatime.music.source.engine.SourceRule
import com.teatime.music.source.engine.limitedText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 公共规则仓库清单协议（参考 Kazumi 公共规则仓库 index.json 模式）：
 *
 * 仓库索引 JSON 支持两种常见格式：
 * 1) 完整清单对象：
 *    {
 *      "name": "我的音乐规则仓库",
 *      "description": "个人或社区维护的音频规则合集",
 *      "rules": [ { "id": "...", "name": "...", "version": "1.0.0", "ruleUrl": "https://..." } ]
 *    }
 * 2) 纯规则数组（直接列出多个 SourceRule 或 RepoRuleItem）：
 *    [ { "id": "...", "name": "...", ... } ]
 */
@Serializable
data class RepoRuleItem(
    val id: String,
    val name: String,
    val version: String = "1.0.0",
    val author: String = "Community",
    val type: String = "html",
    val description: String = "",
    val ruleUrl: String? = null,   // 独立规则 JSON 地址（支持相对路径）
    val rule: SourceRule? = null,  // 也可以直接内嵌完整 SourceRule
)

@Serializable
data class RuleRepositoryIndex(
    val name: String = "公共规则仓库",
    val description: String = "",
    val repoUrl: String = "",
    val rules: List<RepoRuleItem> = emptyList(),
)

/**
 * 公共规则仓库客户端：
 * 负责拉取远程公共仓库的 index.json 清单、一键下载单条规则、或直接从任意 URL 导入规则。
 */
class RuleRepositoryClient(
    private val okHttpClient: OkHttpClient = HttpClientProvider.client,
) {
    /**
     * 拉取公共仓库清单（兼容 index.json 对象格式 & 纯数组格式）。
     */
    suspend fun fetchRepositoryIndex(repoUrl: String): Result<RuleRepositoryIndex> =
        withContext(Dispatchers.IO) {
            attempt {
                val raw = fetchString(repoUrl)
                val element = HttpClientProvider.json.parseToJsonElement(raw)
                val baseDir = repoUrl.substringBeforeLast('/') + "/"

                when (element) {
                    is JsonObject -> {
                        if (element.containsKey("rules")) {
                            val parsed = HttpClientProvider.json.decodeFromJsonElement<RuleRepositoryIndex>(element)
                            parsed.copy(
                                repoUrl = repoUrl,
                                rules = parsed.rules.map { it.resolveRelativeUrl(baseDir) },
                            )
                        } else {
                            // 单个 SourceRule JSON 对象
                            val single = HttpClientProvider.json.decodeFromJsonElement<SourceRule>(element)
                            RuleRepositoryIndex(
                                name = single.name,
                                description = single.description,
                                repoUrl = repoUrl,
                                rules = listOf(single.toRepoItem()),
                            )
                        }
                    }

                    is JsonArray -> {
                        val items = element.mapNotNull { itemElem ->
                            attempt {
                                val obj = itemElem as JsonObject
                                if (obj.containsKey("ruleUrl") || obj.containsKey("rule")) {
                                    HttpClientProvider.json
                                        .decodeFromJsonElement<RepoRuleItem>(obj)
                                        .resolveRelativeUrl(baseDir)
                                } else {
                                    HttpClientProvider.json
                                        .decodeFromJsonElement<SourceRule>(obj)
                                        .toRepoItem()
                                }
                            }.getOrNull()
                        }
                        RuleRepositoryIndex(
                            name = repoUrl.substringAfter("://").substringBefore('/'),
                            description = "共 ${items.size} 条可用规则",
                            repoUrl = repoUrl,
                            rules = items,
                        )
                    }

                    else -> error("不支持的仓库 JSON 格式")
                }
            }
        }

    /**
     * 安装仓库中的某一条规则（支持内嵌 rule、独立 .json 规则以及独立 .js QuickJS 插件）。
     */
    suspend fun fetchRuleDetail(item: RepoRuleItem): Result<SourceRule> = withContext(Dispatchers.IO) {
        attempt {
            val rule = item.rule ?: run {
                val url = item.ruleUrl?.takeIf { it.isNotBlank() } ?: error("缺少插件地址")
                val raw = fetchString(url)
                if (item.type.equals("js", true) || url.substringBefore('?').endsWith(".js", true)) {
                    QuickJsMusicSource.inspectScriptToRule(raw)
                } else HttpClientProvider.json.decodeFromString<SourceRule>(raw)
            }
            require(rule.id == item.id) { "插件 ID 与仓库清单不一致" }
            rule
        }
    }

    /**
     * 直接从任意 URL 导入一条或多条规则/插件（支持 .js 脚本、单对象/数组 JSON、仓库 index.json 或 RSS Feed）。
     */
    suspend fun importRulesFromUrl(url: String): Result<List<SourceRule>> = withContext(Dispatchers.IO) {
        attempt {
            val trimmed = url.trim()
            val cleanPath = trimmed.substringBefore('?')

            // 1. 直接指向 .js 外部插件文件
            if (cleanPath.endsWith(".js", ignoreCase = true)) {
                val script = fetchString(trimmed)
                return@attempt listOf(QuickJsMusicSource.inspectScriptToRule(script))
            }

            // 2. RSS / XML 播客地址，自动包装为 RSS 规则源
            if (cleanPath.endsWith(".xml", true) ||
                cleanPath.endsWith(".rss", true) ||
                trimmed.contains("feed", true)
            ) {
                val content = fetchString(trimmed)
                if (content.trimStart().startsWith("<")) {
                    val title = Regex("<title><!\\[CDATA\\[(.+?)]]></title>|<title>(.+?)</title>")
                        .find(content)
                        ?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }
                        ?.trim()
                        .orEmpty()
                        .ifBlank { "RSS 音频订阅" }
                    val id = "rss_${trimmed.hashCode().toUInt()}"
                    return@attempt listOf(
                        SourceRule(
                            id = id,
                            name = title,
                            type = "rss",
                            description = "RSS 公开音频订阅源",
                            baseUrl = trimmed,
                            searchUrlTemplate = trimmed,
                        )
                    )
                }
            }

            val index = fetchRepositoryIndex(trimmed).getOrThrow()
            index.rules.map { item ->
                fetchRuleDetail(item).getOrThrow()
            }.also { list ->
                if (list.isEmpty()) error("未从该链接解析出有效规则")
            }
        }
    }

    private fun fetchString(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", SourceRule.DEFAULT_UA)
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}: $url")
            return resp.body?.limitedText().orEmpty()
        }
    }

    private fun RepoRuleItem.resolveRelativeUrl(baseDir: String): RepoRuleItem {
        val rawUrl = ruleUrl ?: return this
        if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) return this
        return copy(ruleUrl = baseDir + rawUrl.trimStart('/'))
    }

    private fun SourceRule.toRepoItem(): RepoRuleItem = RepoRuleItem(
        id = id,
        name = name,
        version = version,
        author = author,
        type = type,
        description = description,
        rule = this,
    )
}
