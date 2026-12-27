package com.teatime.music.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.domain.model.PlayRepeatMode
import com.teatime.music.source.engine.CookieGrant
import com.teatime.music.ui.theme.AppThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString

private val Context.teatimeDataStore by preferencesDataStore(name = "teatime_settings")

data class UserPreferences(
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val dynamicPlayerColor: Boolean = true,
    val enableOnlineLyrics: Boolean = true,
    val repeatMode: PlayRepeatMode = PlayRepeatMode.LIST_LOOP,
    val searchHistory: List<String> = emptyList(),
    val disabledSourceIds: Set<String> = emptySet(),
    val ruleRepoUrls: List<String> = emptyList(),
    val streamCacheLimitMb: Int = 300,
    val sourceCustomCookies: Map<String, CookieGrant> = emptyMap(),
    val autoPlayNextChapter: Boolean = true,
)

class AppPreferences(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_player_color")
        val ENABLE_ONLINE_LYRICS = booleanPreferencesKey("enable_online_lyrics")
        val REPEAT_MODE = stringPreferencesKey("repeat_mode")
        val SEARCH_HISTORY = stringPreferencesKey("search_history_json")
        val DISABLED_SOURCES = stringSetPreferencesKey("disabled_source_ids")
        val RULE_REPO_URLS = stringPreferencesKey("rule_repo_urls_json")
        val STREAM_CACHE_LIMIT_MB = intPreferencesKey("stream_cache_limit_mb")
        val SOURCE_CUSTOM_COOKIES = stringPreferencesKey("source_cookie_grants_v2")
        val AUTO_PLAY_NEXT_CHAPTER = booleanPreferencesKey("auto_play_next_chapter")
    }

    val preferences: Flow<UserPreferences> = context.teatimeDataStore.data.map { prefs ->
        val theme = prefs[Keys.THEME_MODE]
            ?.let { raw -> runCatching { AppThemeMode.valueOf(raw) }.getOrNull() }
            ?: AppThemeMode.SYSTEM

        val repeat = prefs[Keys.REPEAT_MODE]
            ?.let { raw -> runCatching { PlayRepeatMode.valueOf(raw) }.getOrNull() }
            ?: PlayRepeatMode.LIST_LOOP

        val history = prefs[Keys.SEARCH_HISTORY]
            ?.let { raw -> runCatching { HttpClientProvider.json.decodeFromString<List<String>>(raw) }.getOrNull() }
            ?: emptyList()

        val repoUrls = prefs[Keys.RULE_REPO_URLS]
            ?.let { raw -> runCatching { HttpClientProvider.json.decodeFromString<List<String>>(raw) }.getOrNull() }
            ?: emptyList()

        val customCookies = prefs[Keys.SOURCE_CUSTOM_COOKIES]
            ?.let { raw -> runCatching { HttpClientProvider.json.decodeFromString<Map<String, CookieGrant>>(raw) }.getOrNull() }
            ?: emptyMap()

        UserPreferences(
            themeMode = theme,
            dynamicPlayerColor = prefs[Keys.DYNAMIC_COLOR] ?: true,
            enableOnlineLyrics = prefs[Keys.ENABLE_ONLINE_LYRICS] ?: true,
            repeatMode = repeat,
            searchHistory = history,
            disabledSourceIds = prefs[Keys.DISABLED_SOURCES] ?: emptySet(),
            ruleRepoUrls = repoUrls,
            streamCacheLimitMb = prefs[Keys.STREAM_CACHE_LIMIT_MB] ?: 300,
            sourceCustomCookies = customCookies,
            autoPlayNextChapter = prefs[Keys.AUTO_PLAY_NEXT_CHAPTER] ?: true,
        )
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.teatimeDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setDynamicPlayerColor(enabled: Boolean) {
        context.teatimeDataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun setEnableOnlineLyrics(enabled: Boolean) {
        context.teatimeDataStore.edit { it[Keys.ENABLE_ONLINE_LYRICS] = enabled }
    }

    suspend fun setRepeatMode(mode: PlayRepeatMode) {
        context.teatimeDataStore.edit { it[Keys.REPEAT_MODE] = mode.name }
    }

    suspend fun setSourceEnabled(sourceId: String, enabled: Boolean) {
        context.teatimeDataStore.edit { prefs ->
            val current = prefs[Keys.DISABLED_SOURCES]?.toMutableSet() ?: mutableSetOf()
            if (enabled) current.remove(sourceId) else current.add(sourceId)
            prefs[Keys.DISABLED_SOURCES] = current
        }
    }

    suspend fun recordSearchKeyword(keyword: String) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return
        context.teatimeDataStore.edit { prefs ->
            val current = prefs[Keys.SEARCH_HISTORY]
                ?.let { runCatching { HttpClientProvider.json.decodeFromString<List<String>>(it) }.getOrNull() }
                .orEmpty()
                .filterNot { it.equals(trimmed, ignoreCase = true) }
            val updated = (listOf(trimmed) + current).take(12)
            prefs[Keys.SEARCH_HISTORY] = HttpClientProvider.json.encodeToString(updated)
        }
    }

    suspend fun clearSearchHistory() {
        context.teatimeDataStore.edit { it.remove(Keys.SEARCH_HISTORY) }
    }

    suspend fun addRuleRepoUrl(url: String) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return
        context.teatimeDataStore.edit { prefs ->
            val current = prefs[Keys.RULE_REPO_URLS]
                ?.let { runCatching { HttpClientProvider.json.decodeFromString<List<String>>(it) }.getOrNull() }
                .orEmpty()
                .filterNot { it == trimmed }
            prefs[Keys.RULE_REPO_URLS] = HttpClientProvider.json.encodeToString(listOf(trimmed) + current)
        }
    }

    suspend fun removeRuleRepoUrl(url: String) {
        context.teatimeDataStore.edit { prefs ->
            val current = prefs[Keys.RULE_REPO_URLS]
                ?.let { runCatching { HttpClientProvider.json.decodeFromString<List<String>>(it) }.getOrNull() }
                .orEmpty()
                .filterNot { it == url }
            prefs[Keys.RULE_REPO_URLS] = HttpClientProvider.json.encodeToString(current)
        }
    }

    suspend fun setStreamCacheLimitMb(limitMb: Int) {
        context.teatimeDataStore.edit { it[Keys.STREAM_CACHE_LIMIT_MB] = limitMb.coerceIn(50, 2048) }
    }

    suspend fun removeLegacyCookies() {
        context.teatimeDataStore.edit { it.remove(stringPreferencesKey("source_custom_cookies_json")) }
    }

    suspend fun setSourceCustomCookie(sourceId: String, grant: CookieGrant?) {
        context.teatimeDataStore.edit { prefs ->
            val current = prefs[Keys.SOURCE_CUSTOM_COOKIES]
                ?.let { runCatching { HttpClientProvider.json.decodeFromString<Map<String, CookieGrant>>(it) }.getOrNull() }
                .orEmpty()
                .toMutableMap()
            if (grant == null) {
                current.remove(sourceId)
            } else {
                current[sourceId] = grant
            }
            prefs[Keys.SOURCE_CUSTOM_COOKIES] = HttpClientProvider.json.encodeToString(current)
        }
    }

    suspend fun setAutoPlayNextChapter(enabled: Boolean) {
        context.teatimeDataStore.edit { it[Keys.AUTO_PLAY_NEXT_CHAPTER] = enabled }
    }
}
