package com.xjb.medicalquestionai.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class SecureKeyStore(private val context: Context) {
    private val memoryFallback = ConcurrentHashMap<String, String>()

    @Volatile
    var keyStoreUnavailable: Boolean = false
        private set

    private val prefs: SharedPreferences? by lazy { createEncryptedPrefsOrNull() }

    private fun createEncryptedPrefsOrNull(): SharedPreferences? {
        try {
            return openEncryptedPrefs()
        } catch (_: Exception) {
            // 某些设备在备份恢复、换机或系统 Keystore 损坏后会抛出 AEADBadTagException / KeyStoreException。
            // 清理损坏的密文文件并重建一次，避免 App 每次启动立即崩溃。
            runCatching {
                context.deleteSharedPreferences(FILE_NAME)
                File(context.applicationInfo.dataDir, "shared_prefs/$FILE_NAME.xml").delete()
            }
            return try {
                openEncryptedPrefs()
            } catch (_: Exception) {
                keyStoreUnavailable = true
                null
            }
        }
    }

    private fun openEncryptedPrefs(): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun getApiKey(): String? = getApiKey(ProviderCatalog.PRESET_DEEPSEEK)

    fun saveApiKey(key: String) {
        saveApiKey(key, ProviderCatalog.PRESET_DEEPSEEK)
    }

    fun clearApiKey() {
        clearApiKey(ProviderCatalog.PRESET_DEEPSEEK)
    }

    fun getApiKey(profileId: String): String? {
        val prefKey = prefKeyFor(profileId)
        val stored = prefs?.let {
            runCatching { it.getString(prefKey, null) }.getOrNull()
        } ?: memoryFallback[prefKey]
        return stored?.let(::sanitizeApiKey)?.takeIf { it.isNotBlank() }
    }

    fun saveApiKey(key: String, profileId: String) {
        val cleaned = sanitizeApiKey(key)
        val prefKey = prefKeyFor(profileId)
        if (cleaned.isBlank()) {
            clearApiKey(profileId)
            return
        }
        val encrypted = prefs
        if (encrypted != null) {
            runCatching {
                encrypted.edit().putString(prefKey, cleaned).apply()
            }.onFailure {
                keyStoreUnavailable = true
                memoryFallback[prefKey] = cleaned
            }
        } else {
            memoryFallback[prefKey] = cleaned
        }
    }

    fun clearApiKey(profileId: String) {
        val prefKey = prefKeyFor(profileId)
        memoryFallback.remove(prefKey)
        prefs?.let {
            runCatching { it.edit().remove(prefKey).apply() }
        }
    }

    companion object {
        private const val FILE_NAME = "secure_settings"
        private const val KEY_API_KEY = "deepseek_api_key"
        private const val KEY_PROFILE_PREFIX = "profile_api_key_"

        private fun prefKeyFor(profileId: String): String =
            if (profileId.isBlank() || profileId == ProviderCatalog.PRESET_DEEPSEEK) {
                KEY_API_KEY
            } else {
                "$KEY_PROFILE_PREFIX$profileId"
            }

        /** 清理剪贴板粘贴时常见的 Bearer 前缀、换行、空格与零宽字符。 */
        fun sanitizeApiKey(raw: String): String {
            val trimmed = raw.trim { it.isWhitespace() || it == '\u200B' || it == '\u200C' || it == '\u200D' || it == '\uFEFF' }
            val withoutBearer = if (trimmed.length > 7 && trimmed.startsWith("bearer", ignoreCase = true) && trimmed[6].isWhitespace()) {
                trimmed.substring(6)
            } else {
                trimmed
            }
            return buildString(withoutBearer.length) {
                for (ch in withoutBearer) {
                    if (!ch.isWhitespace() && ch != '\u200B' && ch != '\u200C' && ch != '\u200D' && ch != '\uFEFF') {
                        append(ch)
                    }
                }
            }
        }

        /** OkHttp addHeader 仅允许 ASCII 可打印字符；提前拦截可防止运行时崩溃。 */
        fun validateApiKey(raw: String): String? {
            val cleaned = sanitizeApiKey(raw)
            if (cleaned.isBlank()) return "请输入 API 密钥"
            if (cleaned.any { it !in '\u0021'..'\u007E' }) {
                return "API 密钥包含非法字符或中文符号，请核对后重新粘贴"
            }
            return null
        }
    }
}

class SettingsRepository(context: Context, private val keyStore: SecureKeyStore) {
    private val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
    private val keyCache = ConcurrentHashMap<String, String>()
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    @Volatile
    private var suppressListener = false

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        if (!suppressListener) _settings.value = load()
    }

    private inline fun editPrefsAndReload(block: android.content.SharedPreferences.Editor.() -> Unit) {
        suppressListener = true
        try {
            prefs.edit().apply(block).apply()
        } finally {
            suppressListener = false
        }
        _settings.value = load()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun refresh() {
        keyCache.clear()
        _settings.value = load()
    }

    fun apiKey(): String? = apiKey(_settings.value.activeProfileId)

    fun apiKey(profileId: String): String? {
        keyCache[profileId]?.let { return it }
        val loaded = keyStore.getApiKey(profileId)
        if (!loaded.isNullOrBlank()) keyCache[profileId] = loaded
        return loaded
    }

    fun saveApiKey(key: String, profileId: String = _settings.value.activeProfileId) {
        val cleaned = SecureKeyStore.sanitizeApiKey(key)
        keyStore.saveApiKey(cleaned, profileId)
        if (cleaned.isNotBlank()) keyCache[profileId] = cleaned else keyCache.remove(profileId)
        _settings.value = load()
    }

    fun clearApiKey(profileId: String = _settings.value.activeProfileId) {
        keyStore.clearApiKey(profileId)
        keyCache.remove(profileId)
        _settings.value = load()
    }

    fun saveModel(model: String) {
        val trimmed = model.trim()
        val current = _settings.value
        val active = current.activeProfile
        val inferredImages = if (ModelCatalog.isOfficialBaseUrl(active.baseUrl)) {
            ModelCatalog.supportsImages(trimmed, current.customModelSupportsImages)
        } else {
            ProviderCatalog.inferModelSupportsImages(trimmed) ?: active.supportsImages
        }
        val updatedActive = active.copy(
            model = trimmed,
            supportsImages = inferredImages
        )
        val updatedProfiles = current.serviceProfiles.map {
            if (it.id == updatedActive.id) updatedActive else it
        }
        // 用户主动保存模型就是一次明确选择；标记迁移版本已到最新，避免下次启动把旧模型名再次迁移。
        editPrefsAndReload {
            putString(KEY_MODEL, trimmed)
            putBoolean(KEY_CUSTOM_MODEL_IMAGES, inferredImages)
            putString(KEY_SERVICE_PROFILES, ServiceProfile.listToJson(updatedProfiles))
            putInt(KEY_SETTINGS_VERSION, SettingsMigrations.CURRENT_VERSION)
        }
    }

    fun saveAnswerMode(mode: AnswerMode) {
        editPrefsAndReload {
            putString(KEY_ANSWER_MODE, mode.storageValue)
            putInt(KEY_SETTINGS_VERSION, SettingsMigrations.CURRENT_VERSION)
        }
    }

    fun saveBaseUrl(url: String): Boolean {
        val normalized = normalizeBaseUrl(url)
        if (validateBaseUrl(normalized) != null) return false
        val current = _settings.value
        val active = current.activeProfile
        val isOfficial = ModelCatalog.isOfficialBaseUrl(normalized)
        val updatedActive = active.copy(
            baseUrl = normalized,
            presetId = if (isOfficial) ProviderCatalog.PRESET_DEEPSEEK else active.presetId,
            reasoningProtocol = if (isOfficial) ReasoningProtocol.DEEPSEEK_THINKING else active.reasoningProtocol
        )
        val updatedProfiles = current.serviceProfiles.map {
            if (it.id == updatedActive.id) updatedActive else it
        }
        prefs.edit()
            .putString(KEY_BASE_URL, normalized)
            .putString(KEY_SERVICE_PROFILES, ServiceProfile.listToJson(updatedProfiles))
            .apply()
        _settings.value = load()
        return true
    }

    fun setSaveHistory(value: Boolean) {
        prefs.edit().putBoolean(KEY_SAVE_HISTORY, value).apply()
        _settings.value = load()
    }

    fun saveThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.storageValue).apply()
        _settings.value = load()
    }

    fun saveCustomModelCapabilities(supportsImages: Boolean, streaming: Boolean) {
        val current = _settings.value
        val updatedProfiles = current.serviceProfiles.map {
            if (it.id == current.activeProfileId) {
                it.copy(supportsImages = supportsImages, supportsStreaming = streaming)
            } else it
        }
        prefs.edit()
            .putBoolean(KEY_CUSTOM_MODEL_IMAGES, supportsImages)
            .putBoolean(KEY_CUSTOM_MODEL_STREAMING, streaming)
            .putString(KEY_SERVICE_PROFILES, ServiceProfile.listToJson(updatedProfiles))
            .apply()
        _settings.value = load()
    }

    fun selectProfile(profileId: String): Boolean {
        val current = _settings.value
        val target = current.serviceProfiles.firstOrNull { it.id == profileId } ?: return false
        prefs.edit()
            .putString(KEY_ACTIVE_PROFILE_ID, target.id)
            .putString(KEY_BASE_URL, target.baseUrl)
            .putString(KEY_MODEL, target.model)
            .putBoolean(KEY_CUSTOM_MODEL_IMAGES, target.supportsImages)
            .putBoolean(KEY_CUSTOM_MODEL_STREAMING, target.supportsStreaming)
            .putInt(KEY_SETTINGS_VERSION, SettingsMigrations.CURRENT_VERSION)
            .apply()
        _settings.value = load()
        return true
    }

    fun upsertProfile(profile: ServiceProfile, newApiKey: String? = null, activate: Boolean = true): Boolean {
        val normalizedUrl = normalizeBaseUrl(profile.baseUrl)
        if (validateBaseUrl(normalizedUrl) != null) return false
        val cleaned = profile.copy(
            name = profile.name.trim().ifBlank { "OpenAI 兼容服务" },
            baseUrl = normalizedUrl,
            model = profile.model.trim()
        )
        if (!newApiKey.isNullOrBlank()) {
            val sanitized = SecureKeyStore.sanitizeApiKey(newApiKey)
            keyStore.saveApiKey(sanitized, cleaned.id)
            if (sanitized.isNotBlank()) keyCache[cleaned.id] = sanitized else keyCache.remove(cleaned.id)
        }
        val current = _settings.value
        val exists = current.serviceProfiles.any { it.id == cleaned.id }
        val updatedProfiles = if (exists) {
            current.serviceProfiles.map { if (it.id == cleaned.id) cleaned else it }
        } else {
            current.serviceProfiles + cleaned
        }
        val editor = prefs.edit()
            .putString(KEY_SERVICE_PROFILES, ServiceProfile.listToJson(updatedProfiles))
            .putInt(KEY_SETTINGS_VERSION, SettingsMigrations.CURRENT_VERSION)
        if (activate || current.activeProfileId == cleaned.id) {
            editor
                .putString(KEY_ACTIVE_PROFILE_ID, cleaned.id)
                .putString(KEY_BASE_URL, cleaned.baseUrl)
                .putString(KEY_MODEL, cleaned.model)
                .putBoolean(KEY_CUSTOM_MODEL_IMAGES, cleaned.supportsImages)
                .putBoolean(KEY_CUSTOM_MODEL_STREAMING, cleaned.supportsStreaming)
        }
        editor.apply()
        _settings.value = load()
        return true
    }

    fun deleteProfile(profileId: String): Boolean {
        val current = _settings.value
        if (current.serviceProfiles.size <= 1) return false
        val remaining = current.serviceProfiles.filterNot { it.id == profileId }
        if (remaining.size == current.serviceProfiles.size) return false
        keyStore.clearApiKey(profileId)
        keyCache.remove(profileId)
        val nextActive = if (current.activeProfileId == profileId) remaining.first() else {
            remaining.firstOrNull { it.id == current.activeProfileId } ?: remaining.first()
        }
        prefs.edit()
            .putString(KEY_SERVICE_PROFILES, ServiceProfile.listToJson(remaining))
            .putString(KEY_ACTIVE_PROFILE_ID, nextActive.id)
            .putString(KEY_BASE_URL, nextActive.baseUrl)
            .putString(KEY_MODEL, nextActive.model)
            .putBoolean(KEY_CUSTOM_MODEL_IMAGES, nextActive.supportsImages)
            .putBoolean(KEY_CUSTOM_MODEL_STREAMING, nextActive.supportsStreaming)
            .apply()
        _settings.value = load()
        return true
    }

    fun dismissModelMigrationNote() {
        prefs.edit().remove(KEY_MIGRATION_NOTE).apply()
        _settings.value = load()
    }

    private fun readApiKeyFast(profileId: String): String? {
        keyCache[profileId]?.let { return it }
        val loaded = keyStore.getApiKey(profileId)
        if (!loaded.isNullOrBlank()) keyCache[profileId] = loaded
        return loaded
    }

    private fun load(): AppSettings {
        val storedModel = prefs.getString(KEY_MODEL, null)
        val storedBaseUrl = prefs.getString(KEY_BASE_URL, DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL
        val storedMode = prefs.getString(KEY_ANSWER_MODE, null)
        val storedVersion = prefs.getInt(KEY_SETTINGS_VERSION, 0)
        val migration = SettingsMigrations.migrate(storedModel, storedBaseUrl, storedMode, storedVersion)
        if (migration.changed) {
            val editor = prefs.edit()
                .putString(KEY_MODEL, migration.model)
                .putString(KEY_ANSWER_MODE, migration.answerMode.storageValue)
                .putInt(KEY_SETTINGS_VERSION, migration.version)
            if (migration.note.isNotBlank()) editor.putString(KEY_MIGRATION_NOTE, migration.note)
            // 迁移是低频一次性写入，用 commit 保证内存状态与磁盘版本号一致，避免重复迁移。
            editor.commit()
        }
        val legacyImages = prefs.getBoolean(KEY_CUSTOM_MODEL_IMAGES, false)
        val legacyStreaming = prefs.getBoolean(KEY_CUSTOM_MODEL_STREAMING, false)
        val storedProfilesJson = prefs.getString(KEY_SERVICE_PROFILES, null)
        val rawProfiles = ServiceProfile.listFromJson(storedProfilesJson)
        val baseProfiles = if (rawProfiles.isNotEmpty()) {
            rawProfiles
        } else {
            val initial = ProviderCatalog.defaultDeepSeekProfile(
                baseUrl = storedBaseUrl,
                model = migration.model,
                supportsImages = if (ModelCatalog.isOfficialBaseUrl(storedBaseUrl)) {
                    ModelCatalog.supportsImages(migration.model, legacyImages)
                } else {
                    legacyImages
                },
                supportsStreaming = if (ModelCatalog.isOfficialBaseUrl(storedBaseUrl)) true else legacyStreaming,
                supportsJsonMode = true
            )
            listOf(initial)
        }
        val storedActiveId = prefs.getString(KEY_ACTIVE_PROFILE_ID, null).orEmpty()
        val resolvedActiveId = baseProfiles.firstOrNull { it.id == storedActiveId }?.id
            ?: baseProfiles.first().id

        val enrichedProfiles = baseProfiles.map { profile ->
            val key = readApiKeyFast(profile.id)
            profile.copy(
                apiKeyConfigured = !key.isNullOrBlank(),
                apiKeyHint = key?.takeLast(4)?.let { "末尾 $it" }.orEmpty()
            )
        }
        val activeProfile = enrichedProfiles.first { it.id == resolvedActiveId }
        val activeKey = readApiKeyFast(activeProfile.id)
        val activeOfficial = ModelCatalog.isOfficialBaseUrl(activeProfile.baseUrl)
        val effectiveModel = if (rawProfiles.isNotEmpty()) {
            activeProfile.model.ifBlank { migration.model }
        } else {
            migration.model
        }
        val effectiveBaseUrl = if (rawProfiles.isNotEmpty()) activeProfile.baseUrl else storedBaseUrl

        return AppSettings(
            apiKeyConfigured = !activeKey.isNullOrBlank(),
            apiKeyHint = activeKey?.takeLast(4)?.let { "末尾 $it" }.orEmpty(),
            model = effectiveModel,
            baseUrl = effectiveBaseUrl,
            saveHistory = prefs.getBoolean(KEY_SAVE_HISTORY, true),
            answerMode = migration.answerMode,
            settingsVersion = migration.version,
            modelMigrationNote = prefs.getString(KEY_MIGRATION_NOTE, "").orEmpty(),
            customModelSupportsImages = if (rawProfiles.isNotEmpty() && !activeOfficial) {
                activeProfile.supportsImages
            } else {
                legacyImages
            },
            customModelStreaming = if (rawProfiles.isNotEmpty() && !activeOfficial) {
                activeProfile.supportsStreaming
            } else {
                legacyStreaming
            },
            themeMode = ThemeMode.fromStorage(prefs.getString(KEY_THEME_MODE, null)),
            serviceProfiles = enrichedProfiles,
            activeProfileId = activeProfile.id,
            keyStoreUnavailable = keyStore.keyStoreUnavailable
        )
    }

    companion object {
        const val DEFAULT_MODEL = "deepseek-flash"
        const val DEFAULT_BASE_URL = "https://api.deepseek.com"
        private const val KEY_MODEL = "model"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_SAVE_HISTORY = "save_history"
        private const val KEY_ANSWER_MODE = "answer_mode"
        private const val KEY_SETTINGS_VERSION = "settings_version"
        private const val KEY_MIGRATION_NOTE = "model_migration_note"
        private const val KEY_CUSTOM_MODEL_IMAGES = "custom_model_images"
        private const val KEY_CUSTOM_MODEL_STREAMING = "custom_model_streaming"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_SERVICE_PROFILES = "service_profiles_json"
        private const val KEY_ACTIVE_PROFILE_ID = "active_profile_id"

        fun normalizeBaseUrl(url: String): String {
            var trimmed = url.trim().trimEnd('/')
            val lower = trimmed.lowercase()
            when {
                lower.endsWith("/chat/completions") -> {
                    trimmed = trimmed.dropLast("/chat/completions".length).trimEnd('/')
                }
                lower.endsWith("/models") -> {
                    trimmed = trimmed.dropLast("/models".length).trimEnd('/')
                }
            }
            return trimmed
        }

        /** Returns a user-facing error, or null when the base URL is syntactically usable. */
        fun validateBaseUrl(url: String): String? {
            val value = normalizeBaseUrl(url)
            if (value.isEmpty()) return "接口地址不能为空"
            if (value.any { it.isWhitespace() }) return "接口地址不能包含空格"
            val uri = runCatching { java.net.URI(value) }.getOrNull()
                ?: return "接口地址格式不正确"
            val scheme = uri.scheme?.lowercase()
            if (scheme != "https") return "Android 版仅允许 https:// 接口地址（禁止明文 HTTP）"
            if (uri.host.isNullOrBlank()) return "接口地址缺少有效主机名"
            val httpUrl = value.toHttpUrlOrNull() ?: return "接口地址包含无效主机或端口"
            if (httpUrl.host.isBlank()) return "接口地址缺少有效主机名"
            return null
        }
    }
}
