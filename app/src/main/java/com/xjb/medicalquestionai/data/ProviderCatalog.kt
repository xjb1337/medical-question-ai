package com.xjb.medicalquestionai.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 思考/推理参数协议：不同 OpenAI 兼容服务商对 reasoning / thinking 字段约定不同。
 */
enum class ReasoningProtocol(val storageValue: String, val label: String) {
    NONE("none", "不发送推理参数"),
    DEEPSEEK_THINKING("deepseek_thinking", "DeepSeek thinking"),
    OPENAI_REASONING_EFFORT("openai_reasoning_effort", "OpenAI reasoning_effort"),
    AUTO("auto", "自动兼容（标准字段）");

    companion object {
        fun fromStorage(value: String?): ReasoningProtocol =
            entries.firstOrNull { it.storageValue == value?.trim()?.lowercase() } ?: AUTO
    }
}

data class ProviderPreset(
    val id: String,
    val name: String,
    val defaultBaseUrl: String,
    val defaultModels: List<ModelSpec>,
    val reasoningProtocol: ReasoningProtocol,
    val supportsJsonMode: Boolean,
    val supportsStreaming: Boolean,
    val supportsStreamUsage: Boolean,
    val apiKeyPlaceholder: String,
    val consoleUrl: String? = null
)

data class ServiceProfile(
    val id: String,
    val presetId: String,
    val name: String,
    val baseUrl: String,
    val model: String,
    val supportsImages: Boolean,
    val supportsStreaming: Boolean,
    val supportsJsonMode: Boolean,
    val reasoningProtocol: ReasoningProtocol,
    val apiKeyConfigured: Boolean = false,
    val apiKeyHint: String = ""
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("presetId", presetId)
        put("name", name)
        put("baseUrl", baseUrl)
        put("model", model)
        put("supportsImages", supportsImages)
        put("supportsStreaming", supportsStreaming)
        put("supportsJsonMode", supportsJsonMode)
        put("reasoningProtocol", reasoningProtocol.storageValue)
    }

    fun toJson(): String = toJsonObject().toString()

    companion object {
        fun fromJsonObject(obj: JSONObject): ServiceProfile? {
            val id = obj.optString("id").trim()
            val baseUrl = obj.optString("baseUrl").trim()
            if (id.isBlank()) return null
            val presetId = obj.optString("presetId").trim().ifBlank { ProviderCatalog.PRESET_CUSTOM }
            val preset = ProviderCatalog.findPreset(presetId)
            val model = obj.optString("model").trim()
            return ServiceProfile(
                id = id,
                presetId = presetId,
                name = obj.optString("name").trim().ifBlank { preset?.name ?: "自定义服务" },
                baseUrl = baseUrl.ifBlank { preset?.defaultBaseUrl ?: "" },
                model = model.ifBlank { preset?.defaultModels?.firstOrNull()?.id.orEmpty() },
                supportsImages = obj.optBoolean(
                    "supportsImages",
                    ProviderCatalog.inferModelSupportsImages(model) ?: false
                ),
                supportsStreaming = obj.optBoolean("supportsStreaming", preset?.supportsStreaming ?: true),
                supportsJsonMode = obj.optBoolean("supportsJsonMode", preset?.supportsJsonMode ?: false),
                reasoningProtocol = ReasoningProtocol.fromStorage(
                    obj.optString("reasoningProtocol", preset?.reasoningProtocol?.storageValue.orEmpty())
                )
            )
        }

        fun fromJson(raw: String): ServiceProfile? =
            runCatching { fromJsonObject(JSONObject(raw)) }.getOrNull()

        fun listToJson(profiles: List<ServiceProfile>): String = JSONArray().apply {
            profiles.forEach { put(it.toJsonObject()) }
        }.toString()

        fun listFromJson(raw: String?): List<ServiceProfile> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { idx ->
                    arr.optJSONObject(idx)?.let(::fromJsonObject)
                }
            }.getOrDefault(emptyList())
        }
    }
}

object ProviderCatalog {
    const val PRESET_DEEPSEEK = "deepseek"
    const val PRESET_OPENAI = "openai"
    const val PRESET_GEMINI = "gemini"
    const val PRESET_OPENROUTER = "openrouter"
    const val PRESET_DASHSCOPE = "dashscope"
    const val PRESET_SILICONFLOW = "siliconflow"
    const val PRESET_ZHIPU = "zhipu"
    const val PRESET_MOONSHOT = "moonshot"
    const val PRESET_CUSTOM = "custom"

    val presets: List<ProviderPreset> = listOf(
        ProviderPreset(
            id = PRESET_DEEPSEEK,
            name = "DeepSeek 官方",
            defaultBaseUrl = "https://api.deepseek.com",
            defaultModels = ModelCatalog.models,
            reasoningProtocol = ReasoningProtocol.DEEPSEEK_THINKING,
            supportsJsonMode = true,
            supportsStreaming = true,
            supportsStreamUsage = true,
            apiKeyPlaceholder = "sk-…",
            consoleUrl = "https://platform.deepseek.com/api_keys"
        ),
        ProviderPreset(
            id = PRESET_OPENAI,
            name = "OpenAI",
            defaultBaseUrl = "https://api.openai.com/v1",
            defaultModels = listOf(
                ModelSpec("gpt-4.1", "GPT-4.1", "旗舰通用与识图，指令遵循稳定", supportsImages = true),
                ModelSpec("gpt-4.1-mini", "GPT-4.1 mini", "高性价比快速识图与解析", supportsImages = true),
                ModelSpec("gpt-4o", "GPT-4o", "经典多模态主力模型", supportsImages = true),
                ModelSpec("o4-mini", "o4-mini", "轻量视觉推理模型", supportsImages = true),
                ModelSpec("gpt-5", "GPT-5", "新一代强推理多模态旗舰", supportsImages = true)
            ),
            reasoningProtocol = ReasoningProtocol.OPENAI_REASONING_EFFORT,
            supportsJsonMode = true,
            supportsStreaming = true,
            supportsStreamUsage = true,
            apiKeyPlaceholder = "sk-proj-…",
            consoleUrl = "https://platform.openai.com/api-keys"
        ),
        ProviderPreset(
            id = PRESET_GEMINI,
            name = "Google Gemini",
            defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            defaultModels = listOf(
                ModelSpec("gemini-2.5-flash", "Gemini 2.5 Flash", "速度快、强多模态识图", supportsImages = true),
                ModelSpec("gemini-2.5-pro", "Gemini 2.5 Pro", "高精度复杂医学推理与识图", supportsImages = true)
            ),
            reasoningProtocol = ReasoningProtocol.OPENAI_REASONING_EFFORT,
            supportsJsonMode = true,
            supportsStreaming = true,
            supportsStreamUsage = true,
            apiKeyPlaceholder = "AIza…",
            consoleUrl = "https://aistudio.google.com/apikey"
        ),
        ProviderPreset(
            id = PRESET_OPENROUTER,
            name = "OpenRouter",
            defaultBaseUrl = "https://openrouter.ai/api/v1",
            defaultModels = listOf(
                ModelSpec("google/gemini-2.5-flash", "Gemini 2.5 Flash (OR)", "高速多模态聚合路由", supportsImages = true),
                ModelSpec("openai/gpt-4.1-mini", "GPT-4.1 mini (OR)", "稳定高性价比图文模型", supportsImages = true),
                ModelSpec("anthropic/claude-sonnet-4", "Claude Sonnet 4 (OR)", "高质量推理与图像理解", supportsImages = true)
            ),
            reasoningProtocol = ReasoningProtocol.AUTO,
            supportsJsonMode = true,
            supportsStreaming = true,
            supportsStreamUsage = true,
            apiKeyPlaceholder = "sk-or-v1-…",
            consoleUrl = "https://openrouter.ai/keys"
        ),
        ProviderPreset(
            id = PRESET_DASHSCOPE,
            name = "阿里百炼 / 通义千问",
            defaultBaseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            defaultModels = listOf(
                ModelSpec("qwen-vl-max", "Qwen-VL-Max", "通义旗舰视觉模型，中文拍题强", supportsImages = true),
                ModelSpec("qwen2.5-vl-72b-instruct", "Qwen2.5-VL-72B", "高分辨率医学图像识别", supportsImages = true),
                ModelSpec("qwen-plus", "Qwen-Plus", "快速纯文字医学解题", supportsImages = false)
            ),
            reasoningProtocol = ReasoningProtocol.AUTO,
            supportsJsonMode = true,
            supportsStreaming = true,
            supportsStreamUsage = true,
            apiKeyPlaceholder = "sk-…",
            consoleUrl = "https://bailian.console.aliyun.com/"
        ),
        ProviderPreset(
            id = PRESET_SILICONFLOW,
            name = "硅基流动",
            defaultBaseUrl = "https://api.siliconflow.cn/v1",
            defaultModels = listOf(
                ModelSpec("Qwen/Qwen2.5-VL-72B-Instruct", "Qwen2.5-VL-72B", "开源高分多模态模型", supportsImages = true),
                ModelSpec("Pro/deepseek-ai/DeepSeek-V3", "DeepSeek-V3 (SF)", "快速纯文字模型", supportsImages = false),
                ModelSpec("deepseek-ai/DeepSeek-R1", "DeepSeek-R1 (SF)", "深度思考纯文字模型", supportsImages = false)
            ),
            reasoningProtocol = ReasoningProtocol.AUTO,
            supportsJsonMode = true,
            supportsStreaming = true,
            supportsStreamUsage = true,
            apiKeyPlaceholder = "sk-…",
            consoleUrl = "https://cloud.siliconflow.cn/account/ak"
        ),
        ProviderPreset(
            id = PRESET_ZHIPU,
            name = "智谱 BigModel",
            defaultBaseUrl = "https://open.bigmodel.cn/api/paas/v4",
            defaultModels = listOf(
                ModelSpec("glm-4.5v", "GLM-4.5V", "智谱最新视觉推理模型", supportsImages = true),
                ModelSpec("glm-4v-plus", "GLM-4V-Plus", "稳定图像理解模型", supportsImages = true),
                ModelSpec("glm-4-plus", "GLM-4-Plus", "纯文字长文本推理", supportsImages = false)
            ),
            reasoningProtocol = ReasoningProtocol.AUTO,
            supportsJsonMode = true,
            supportsStreaming = true,
            supportsStreamUsage = false,
            apiKeyPlaceholder = "apikey…",
            consoleUrl = "https://open.bigmodel.cn/usercenter/apikeys"
        ),
        ProviderPreset(
            id = PRESET_MOONSHOT,
            name = "月之暗面 Kimi",
            defaultBaseUrl = "https://api.moonshot.cn/v1",
            defaultModels = listOf(
                ModelSpec("kimi-latest", "Kimi Latest", "自动路由视觉与长上下文", supportsImages = true),
                ModelSpec("moonshot-v1-8k-vision-preview", "Moonshot Vision", "经典视觉识别模型", supportsImages = true)
            ),
            reasoningProtocol = ReasoningProtocol.AUTO,
            supportsJsonMode = true,
            supportsStreaming = true,
            supportsStreamUsage = false,
            apiKeyPlaceholder = "sk-…",
            consoleUrl = "https://platform.moonshot.cn/console/api-keys"
        ),
        ProviderPreset(
            id = PRESET_CUSTOM,
            name = "自定义 OpenAI 兼容",
            defaultBaseUrl = "https://",
            defaultModels = emptyList(),
            reasoningProtocol = ReasoningProtocol.AUTO,
            supportsJsonMode = false,
            supportsStreaming = true,
            supportsStreamUsage = false,
            apiKeyPlaceholder = "sk-…"
        )
    )

    fun findPreset(id: String?): ProviderPreset? =
        presets.firstOrNull { it.id == id?.trim()?.lowercase() }

    fun findModelSpec(modelId: String?): ModelSpec? {
        val id = modelId?.trim()?.takeIf { it.isNotBlank() } ?: return null
        ModelCatalog.find(id)?.let { return it }
        return presets.asSequence()
            .flatMap { it.defaultModels.asSequence() }
            .firstOrNull { it.id.equals(id, ignoreCase = true) }
    }

    fun defaultDeepSeekProfile(
        baseUrl: String = ModelCatalog.FLASH.let { "https://api.deepseek.com" },
        model: String = ModelCatalog.defaultModel,
        supportsImages: Boolean? = null,
        supportsStreaming: Boolean = true,
        supportsJsonMode: Boolean = true
    ): ServiceProfile {
        val official = ModelCatalog.isOfficialBaseUrl(baseUrl)
        val resolvedImages = supportsImages ?: if (official) {
            ModelCatalog.supportsImages(model, customModelSupportsImages = false)
        } else {
            inferModelSupportsImages(model) ?: false
        }
        val resolvedStreaming = if (official && ModelCatalog.capability(model) != ModelCapability.UNKNOWN) {
            true
        } else {
            supportsStreaming
        }
        val resolvedJson = if (official && ModelCatalog.capability(model) != ModelCapability.UNKNOWN) {
            true
        } else {
            supportsJsonMode
        }
        return ServiceProfile(
            id = PRESET_DEEPSEEK,
            presetId = if (official) PRESET_DEEPSEEK else PRESET_CUSTOM,
            name = if (official) "DeepSeek 官方" else "自定义兼容服务",
            baseUrl = baseUrl.ifBlank { "https://api.deepseek.com" },
            model = model.ifBlank { ModelCatalog.defaultModel },
            supportsImages = resolvedImages,
            supportsStreaming = resolvedStreaming,
            supportsJsonMode = resolvedJson,
            reasoningProtocol = if (official) ReasoningProtocol.DEEPSEEK_THINKING else ReasoningProtocol.AUTO
        )
    }

    fun createDraftFromPreset(preset: ProviderPreset, uniqueId: String = "${preset.id}_${UUID.randomUUID().toString().take(8)}"): ServiceProfile {
        val firstModel = preset.defaultModels.firstOrNull()
        return ServiceProfile(
            id = uniqueId,
            presetId = preset.id,
            name = preset.name,
            baseUrl = preset.defaultBaseUrl,
            model = firstModel?.id.orEmpty(),
            supportsImages = firstModel?.supportsImages ?: false,
            supportsStreaming = preset.supportsStreaming,
            supportsJsonMode = preset.supportsJsonMode,
            reasoningProtocol = preset.reasoningProtocol
        )
    }

    /**
     * 按常见模型命名规则推断是否支持图片；返回 null 表示无法确认。
     */
    fun inferModelSupportsImages(modelId: String?): Boolean? {
        val raw = modelId?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        findModelSpec(raw)?.let { return it.supportsImages }
        if (raw == "deepseek-v4-pro" || raw == "deepseek-chat" || raw == "deepseek-reasoner" ||
            raw.endsWith("/deepseek-v3") || raw.endsWith("/deepseek-r1") ||
            raw == "deepseek-v3" || raw == "deepseek-r1" ||
            raw == "qwen-plus" || raw == "qwen-turbo" || raw == "qwen-max" ||
            raw == "glm-4-plus" || raw == "glm-4-air"
        ) {
            return false
        }
        val imagePatterns = listOf(
            "deepseek-flash",
            "gpt-4o",
            "gpt-4.1",
            "gpt-4.5",
            "gpt-5",
            "o4",
            "o3",
            "gemini",
            "claude-3",
            "claude-sonnet-4",
            "claude-opus-4",
            "claude-haiku-4",
            "-vl",
            "vl-",
            "vision",
            "glm-4v",
            "glm-4.5v",
            "kimi-latest",
            "pixtral",
            "llama-4",
            "llama-3.2-11b-vision",
            "llama-3.2-90b-vision",
            "grok-2-vision",
            "grok-4"
        )
        return if (imagePatterns.any { raw.contains(it) }) true else null
    }

    private fun bareModelId(modelId: String): String =
        modelId.trim().substringAfterLast('/').lowercase()

    /**
     * OpenAI o1 / o3 / o4 / gpt-5 系列要求使用 max_completion_tokens 代替 max_tokens。
     * 仅对 OpenAI 直连或未带路由前缀的标准模型名默认启用；带 '/' 的聚合路由走兼容降级或标准参数。
     */
    fun usesMaxCompletionTokens(modelId: String?): Boolean {
        val raw = modelId?.trim()?.lowercase().orEmpty()
        if (raw.isBlank()) return false
        val bare = bareModelId(raw)
        val hasOpenAiReasoningPrefix =
            bare.startsWith("o1") ||
                bare.startsWith("o3") ||
                bare.startsWith("o4") ||
                bare.startsWith("gpt-5")
        return hasOpenAiReasoningPrefix && !raw.contains("/")
    }

    /**
     * OpenAI 推理系列（o1 / o3 / o4 / gpt-5）拒绝自定义 temperature（或只接受 1）。
     */
    fun rejectsTemperature(modelId: String?): Boolean {
        val raw = modelId?.trim()?.lowercase().orEmpty()
        if (raw.isBlank()) return false
        val bare = bareModelId(raw)
        return bare.startsWith("o1") ||
            bare.startsWith("o3") ||
            bare.startsWith("o4") ||
            bare.startsWith("gpt-5")
    }
}
