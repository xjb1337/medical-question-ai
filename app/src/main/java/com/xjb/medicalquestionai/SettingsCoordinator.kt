package com.xjb.medicalquestionai

import com.xjb.medicalquestionai.data.AnswerMode
import com.xjb.medicalquestionai.data.ApiException
import com.xjb.medicalquestionai.data.AppSettings
import com.xjb.medicalquestionai.data.DeepSeekClient
import com.xjb.medicalquestionai.data.ModelCatalog
import com.xjb.medicalquestionai.data.ProviderCatalog
import com.xjb.medicalquestionai.data.ReasoningProtocol
import com.xjb.medicalquestionai.data.SecureKeyStore
import com.xjb.medicalquestionai.data.ServiceProfile
import com.xjb.medicalquestionai.data.SettingsRepository
import com.xjb.medicalquestionai.data.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class DraftConnectionTestResult(
    val ok: Boolean,
    val message: String,
    val modelIds: List<String> = emptyList(),
    val latencyMs: Long = 0L
)

/**
 * Owns settings persistence and connection/model checks so MainViewModel stays focused on
 * question and analysis orchestration.
 */
class SettingsCoordinator(
    private val settingsRepository: SettingsRepository,
    private val client: DeepSeekClient,
    private val settings: StateFlow<AppSettings>,
    private val scope: CoroutineScope
) {
    private val _isCheckingConnection = MutableStateFlow(false)
    val isCheckingConnection: StateFlow<Boolean> = _isCheckingConnection.asStateFlow()

    private val _isVerifyingModel = MutableStateFlow(false)
    val isVerifyingModel: StateFlow<Boolean> = _isVerifyingModel.asStateFlow()
    private var connectionSettingsVersion = 0L

    fun saveApiKey(key: String, onDone: (String?) -> Unit) {
        val cleaned = SecureKeyStore.sanitizeApiKey(key)
        val validationError = SecureKeyStore.validateApiKey(cleaned)
        if (validationError != null) {
            onDone(validationError)
            return
        }
        settingsRepository.saveApiKey(cleaned)
        connectionSettingsVersion++
        onDone(null)
    }

    /** 检查连接：只请求 /models，报告接口是否可达、Key 是否可用、当前模型是否在列表中。 */
    fun checkSavedConnection(onDone: (message: String, ok: Boolean) -> Unit) =
        runDiagnostic(_isCheckingConnection, onDone) { config, key ->
            val profile = config.activeProfile
            val result = client.checkConnection(
                baseUrl = config.baseUrl,
                apiKey = key,
                model = config.model,
                providerName = profile.name
            )
            val latencyText = if (result.latencyMs > 0) "（${result.latencyMs} ms）" else ""
            when {
                !result.modelListAvailable ->
                    "接口已响应$latencyText，但未返回模型列表。可点击“验证模型”确认文字生成是否可用。" to true
                result.selectedModelFound ->
                    "接口可达$latencyText，已找到模型 ${config.model}（共 ${result.modelIds.size} 个）。" to true
                else ->
                    "接口可达$latencyText，但列表中未找到 ${config.model}。请检查模型名称或点击选择模型。" to false
            }
        }

    /** 验证模型：发一次极短文字请求，确认当前模型可以真正生成内容。 */
    fun verifySavedModel(onDone: (message: String, ok: Boolean) -> Unit) =
        runDiagnostic(_isVerifyingModel, onDone) { config, key ->
            val profile = config.activeProfile
            val error = client.verifyModel(
                baseUrl = config.baseUrl,
                apiKey = key,
                model = config.model,
                reasoningProtocol = config.effectiveReasoningProtocol,
                providerName = profile.name
            )
            if (error == null) "当前模型已通过文字生成验证。图片识别需另行验证。" to true
            else error to false
        }

    /** 直接测试草稿配置（编辑器内未保存的地址/密钥/模型）并返回可用模型列表。 */
    fun testDraftConnection(
        baseUrl: String,
        rawApiKey: String,
        profileIdForExistingKey: String?,
        model: String,
        providerName: String,
        onDone: (DraftConnectionTestResult) -> Unit
    ) {
        if (_isCheckingConnection.value || _isVerifyingModel.value) return
        val effectiveKey = rawApiKey.takeIf { it.isNotBlank() }?.let(SecureKeyStore::sanitizeApiKey)
            ?: profileIdForExistingKey?.let { settingsRepository.apiKey(it) }
            ?: ""
        val keyError = SecureKeyStore.validateApiKey(effectiveKey)
        if (keyError != null) {
            onDone(DraftConnectionTestResult(ok = false, message = keyError))
            return
        }
        val normalizedUrl = SettingsRepository.normalizeBaseUrl(baseUrl)
        SettingsRepository.validateBaseUrl(normalizedUrl)?.let { urlError ->
            onDone(DraftConnectionTestResult(ok = false, message = urlError))
            return
        }
        _isCheckingConnection.value = true
        scope.launch {
            try {
                val res = client.checkConnection(
                    baseUrl = normalizedUrl,
                    apiKey = effectiveKey,
                    model = model.trim(),
                    providerName = providerName.ifBlank { "模型服务" }
                )
                val latency = if (res.latencyMs > 0) " · ${res.latencyMs} ms" else ""
                val msg = when {
                    !res.modelListAvailable -> "接口已响应$latency，但未返回模型列表"
                    model.isBlank() -> "连接成功$latency · 已获取 ${res.modelIds.size} 个模型"
                    res.selectedModelFound -> "连接成功$latency · 已确认模型 $model（共 ${res.modelIds.size} 个）"
                    else -> "接口可达$latency · 获取到 ${res.modelIds.size} 个模型，未匹配到 $model"
                }
                onDone(
                    DraftConnectionTestResult(
                        ok = res.modelListAvailable.not() || model.isBlank() || res.selectedModelFound,
                        message = msg,
                        modelIds = res.modelIds,
                        latencyMs = res.latencyMs
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onDone(
                    DraftConnectionTestResult(
                        ok = false,
                        message = e.message ?: "连接检查失败，请检查地址与网络"
                    )
                )
            } finally {
                _isCheckingConnection.value = false
            }
        }
    }

    /** 拉取当前已保存服务的可用模型列表。 */
    fun fetchSavedModels(onDone: (models: List<String>, error: String?) -> Unit) {
        if (_isCheckingConnection.value || _isVerifyingModel.value) return
        val key = settingsRepository.apiKey()
        if (key.isNullOrBlank()) {
            onDone(emptyList(), "尚未保存 API 密钥")
            return
        }
        val config = settings.value
        val version = connectionSettingsVersion
        _isCheckingConnection.value = true
        scope.launch {
            try {
                val res = client.checkConnection(
                    baseUrl = config.baseUrl,
                    apiKey = key,
                    model = config.model,
                    providerName = config.activeProfile.name
                )
                if (connectionSettingsVersion == version) {
                    if (res.modelIds.isEmpty()) {
                        onDone(emptyList(), "该接口未返回模型列表，请手动填写模型名")
                    } else {
                        onDone(res.modelIds, null)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (connectionSettingsVersion == version) {
                    onDone(emptyList(), e.message ?: "拉取模型失败")
                }
            } finally {
                _isCheckingConnection.value = false
            }
        }
    }

    private fun runDiagnostic(
        running: MutableStateFlow<Boolean>,
        onDone: (String, Boolean) -> Unit,
        request: suspend (AppSettings, String) -> Pair<String, Boolean>
    ) {
        if (_isCheckingConnection.value || _isVerifyingModel.value) return
        val key = settingsRepository.apiKey()
        if (key.isNullOrBlank()) {
            onDone("尚未保存 API 密钥", false)
            return
        }
        val config = settings.value
        val version = connectionSettingsVersion
        running.value = true
        scope.launch {
            try {
                val (message, ok) = try {
                    request(config, key)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ApiException) {
                    (e.message ?: "接口请求失败，请重试") to false
                } catch (e: Exception) {
                    (e.message ?: "接口请求失败，请重试") to false
                }
                if (connectionSettingsVersion == version) onDone(message, ok)
            } finally {
                running.value = false
            }
        }
    }

    fun removeApiKey() {
        settingsRepository.clearApiKey()
        connectionSettingsVersion++
    }

    fun saveModel(model: String) {
        val previous = settings.value.model
        settingsRepository.saveModel(model)
        if (settings.value.model != previous) connectionSettingsVersion++
    }

    fun saveAnswerMode(mode: AnswerMode) {
        settingsRepository.saveAnswerMode(mode)
    }

    fun saveBaseUrl(url: String): Boolean {
        val previous = settings.value
        val saved = settingsRepository.saveBaseUrl(url)
        if (saved && (settings.value.baseUrl != previous.baseUrl || settings.value.model != previous.model)) {
            connectionSettingsVersion++
        }
        return saved
    }

    fun selectProfile(profileId: String): Boolean {
        val previous = settings.value.activeProfileId
        val selected = settingsRepository.selectProfile(profileId)
        if (selected && settings.value.activeProfileId != previous) {
            connectionSettingsVersion++
        }
        return selected
    }

    fun upsertProfile(
        profile: ServiceProfile,
        newApiKey: String? = null,
        activate: Boolean = true,
        onError: ((String) -> Unit)? = null
    ): Boolean {
        val sanitizedKey = newApiKey?.takeIf { it.isNotBlank() }?.let(SecureKeyStore::sanitizeApiKey)
        if (sanitizedKey != null) {
            SecureKeyStore.validateApiKey(sanitizedKey)?.let { err ->
                onError?.invoke(err)
                return false
            }
        }
        val normalizedUrl = SettingsRepository.normalizeBaseUrl(profile.baseUrl)
        SettingsRepository.validateBaseUrl(normalizedUrl)?.let { err ->
            onError?.invoke(err)
            return false
        }
        if (profile.model.isBlank()) {
            onError?.invoke("请填写或选择模型名称")
            return false
        }
        val saved = settingsRepository.upsertProfile(profile, sanitizedKey, activate)
        if (saved) connectionSettingsVersion++ else onError?.invoke("服务配置保存失败")
        return saved
    }

    fun deleteProfile(profileId: String): Boolean {
        val deleted = settingsRepository.deleteProfile(profileId)
        if (deleted) connectionSettingsVersion++
        return deleted
    }

    fun quickSwitchModel(profileId: String, model: String, supportsImages: Boolean? = null) {
        val current = settings.value
        val target = current.serviceProfiles.firstOrNull { it.id == profileId } ?: return
        val resolvedImages = supportsImages ?: if (ModelCatalog.isOfficialBaseUrl(target.baseUrl)) {
            ModelCatalog.supportsImages(model, target.supportsImages)
        } else {
            ProviderCatalog.inferModelSupportsImages(model) ?: target.supportsImages
        }
        val updated = target.copy(
            model = model.trim(),
            supportsImages = resolvedImages
        )
        settingsRepository.upsertProfile(updated, newApiKey = null, activate = true)
        connectionSettingsVersion++
    }

    fun saveHistoryPreference(enabled: Boolean) {
        settingsRepository.setSaveHistory(enabled)
    }

    fun dismissModelMigrationNote() {
        settingsRepository.dismissModelMigrationNote()
    }

    fun saveThemeMode(mode: ThemeMode) {
        settingsRepository.saveThemeMode(mode)
    }

    fun saveCustomModelSupportsImages(enabled: Boolean) {
        settingsRepository.saveCustomModelCapabilities(enabled, settings.value.customModelStreaming)
    }

    fun saveCustomModelStreaming(enabled: Boolean) {
        settingsRepository.saveCustomModelCapabilities(settings.value.customModelSupportsImages, enabled)
    }
}
