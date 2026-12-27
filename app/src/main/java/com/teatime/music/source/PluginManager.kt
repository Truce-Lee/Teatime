package com.teatime.music.source

import com.teatime.music.data.local.AppPreferences
import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.data.repository.LibraryRepository
import com.teatime.music.source.engine.CookieGrant
import com.teatime.music.source.engine.QuickJsMusicSource
import com.teatime.music.source.engine.RuleBasedMusicSource
import com.teatime.music.source.engine.SourceRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A replacement never inherits the previous plugin's authorization, even for the same ID. */
class PluginManager(
    private val registry: SourceRegistry,
    private val preferences: AppPreferences,
    private val library: LibraryRepository,
) {
    private class Authorization(@Volatile var grant: CookieGrant?)
    private val installed = mutableMapOf<String, Authorization>()
    private val lock = Mutex()

    suspend fun restore() = lock.withLock {
        val prefs = preferences.preferences.first()
        preferences.removeLegacyCookies()
        prefs.disabledSourceIds.forEach { registry.setEnabled(it, false) }
        library.savedRules.first().forEach { rule ->
            if (valid(rule)) register(rule, prefs.sourceCustomCookies[rule.id], rule.id !in prefs.disabledSourceIds)
        }
    }

    private fun valid(rule: SourceRule) = rule.id.isNotBlank() && rule.name.isNotBlank() &&
        rule.type.lowercase() in setOf("js", "html", "rss") && rule.script.length <= 1024 * 1024 &&
        (rule.supportsAudio || (rule.type.equals("js", true) && rule.supportsLyrics)) &&
        registry.sources.value.none { !it.isCustomRule && it.source.id == rule.id }

    suspend fun install(rules: List<SourceRule>) = lock.withLock {
        require(rules.isNotEmpty() && rules.all(::valid)) { "插件数据无效，或 ID 与内置音源冲突" }
        require(rules.distinctBy { it.id }.size == rules.size) { "仓库中包含重复音源 ID" }
        for (rule in rules) {
            revoke(rule.id)
            library.saveRule(rule)
            preferences.setSourceEnabled(rule.id, true)
            register(rule, null, true)
        }
    }

    private fun register(rule: SourceRule, grant: CookieGrant?, enabled: Boolean) {
        val auth = Authorization(grant)
        installed[rule.id] = auth
        val source = rule.toMusicSource(HttpClientProvider.client) { auth.grant }
        registry.register(source, enabled, isCustomRule = true, ruleType = rule.type.lowercase())
    }

    suspend fun delete(id: String) = lock.withLock {
        require(id in installed)
        revoke(id)
        library.deleteRule(id)
        installed.remove(id)
        registry.unregister(id)
    }

    private suspend fun revoke(id: String) {
        preferences.setSourceCustomCookie(id, null)
        installed[id]?.grant = null
        clearSession(id)
    }

    private fun clearSession(id: String) {
        when (val source = registry.getSource(id)) {
            is QuickJsMusicSource -> source.clearSession()
            is RuleBasedMusicSource -> source.clearSession()
        }
    }

    suspend fun setGrant(source: MusicSource, grant: CookieGrant?) = lock.withLock {
        require(registry.getSource(source.id) === source) { "插件已变更，请重新授权" }
        val auth = installed.getValue(source.id)
        preferences.setSourceCustomCookie(source.id, grant)
        auth.grant = grant
        clearSession(source.id)
    }
}
