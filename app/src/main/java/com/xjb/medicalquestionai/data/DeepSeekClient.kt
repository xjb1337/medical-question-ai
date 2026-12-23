package com.xjb.medicalquestionai.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class ApiException(message: String, val code: Int? = null, val raw: String? = null) : Exception(message)

data class ChatMessage(val role: String, val content: String)

data class ChatResponse(
    val content: String,
    val usage: Usage = Usage(),
    val model: String = "",
    /** 非流式响应也必须保留服务端结束原因，不能由客户端伪造。 */
    val finishReason: String? = null
)

data class ThinkingConfig(
    val enabled: Boolean,
    val effort: String? = null
)

data class ChatRequest(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val messages: List<ChatMessage>,
    val imagesBase64: List<String> = emptyList(),
    val maxTokens: Int = 4096,
    val temperature: Double? = 0.15,
    val thinking: ThinkingConfig = ThinkingConfig(enabled = false),
    /**
     * 未知/自定义接口不能假设支持 DeepSeek 的 thinking 字段；为 false 时完全不发送该参数。
     * 已知官方模型才显式发送 disabled/enabled。
     */
    val sendThinkingParam: Boolean = true,
    val jsonMode: Boolean = false,
    val reasoningProtocol: ReasoningProtocol = if (sendThinkingParam) {
        ReasoningProtocol.DEEPSEEK_THINKING
    } else {
        ReasoningProtocol.NONE
    },
    val includeStreamUsage: Boolean = ModelCatalog.isOfficialBaseUrl(baseUrl),
    val providerName: String = if (ModelCatalog.isOfficialBaseUrl(baseUrl)) "DeepSeek" else "模型服务",
    val preferMaxCompletionTokens: Boolean = false
)

sealed interface ChatStreamEvent {
    /** OkHttp 已把请求体完整写入网络；用于区分“请求已构造”和“已发送完成”。 */
    data object RequestBodySent : ChatStreamEvent
    data object ResponseStarted : ChatStreamEvent
    data class ResponseModel(val model: String) : ChatStreamEvent
    data class ReasoningDelta(val text: String) : ChatStreamEvent
    data class ContentDelta(val text: String) : ChatStreamEvent
    data class UsageUpdate(val usage: Usage) : ChatStreamEvent
    data class Finished(val finishReason: String?) : ChatStreamEvent
    data object StreamDone : ChatStreamEvent
}

data class ConnectionCheckResult(
    val modelIds: List<String>,
    val selectedModelFound: Boolean,
    /** /models 是否真正返回了可用的模型列表；空列表时无法据此核对模型名。 */
    val modelListAvailable: Boolean = true,
    val latencyMs: Long = 0L
)

/**
 * 构造请求体。独立成顶层函数，供单元测试检查多协议兼容参数，不依赖网络。
 */
internal fun buildChatPayload(request: ChatRequest, stream: Boolean = true): JSONObject {
    val messageArray = JSONArray().apply {
        request.messages.forEachIndexed { index, message ->
            val isLastUser = index == request.messages.lastIndex && message.role == "user"
            val content: Any = if (isLastUser && request.imagesBase64.isNotEmpty()) {
                JSONArray().apply {
                    put(JSONObject().put("type", "text").put("text", message.content))
                    request.imagesBase64.forEach { base64 ->
                        put(
                            JSONObject()
                                .put("type", "image_url")
                                .put(
                                    "image_url",
                                    JSONObject().put("url", "data:image/jpeg;base64,$base64")
                                )
                        )
                    }
                }
            } else {
                message.content
            }
            put(JSONObject().put("role", message.role).put("content", content))
        }
    }
    val useMaxCompletionTokens = request.preferMaxCompletionTokens ||
        (request.reasoningProtocol == ReasoningProtocol.OPENAI_REASONING_EFFORT &&
            ProviderCatalog.usesMaxCompletionTokens(request.model))

    return JSONObject().apply {
        put("model", request.model)
        put("messages", messageArray)
        if (useMaxCompletionTokens) {
            put("max_completion_tokens", request.maxTokens)
        } else {
            put("max_tokens", request.maxTokens)
        }
        put("stream", stream)

        val effectiveProtocol = when {
            !request.sendThinkingParam && request.reasoningProtocol == ReasoningProtocol.DEEPSEEK_THINKING ->
                ReasoningProtocol.NONE
            else -> request.reasoningProtocol
        }
        when (effectiveProtocol) {
            ReasoningProtocol.DEEPSEEK_THINKING -> {
                if (request.thinking.enabled) {
                    put("thinking", JSONObject().put("type", "enabled"))
                    request.thinking.effort?.takeIf { it.isNotBlank() }?.let { put("reasoning_effort", it) }
                } else {
                    put("thinking", JSONObject().put("type", "disabled"))
                    request.temperature?.let { put("temperature", it) }
                }
            }
            ReasoningProtocol.OPENAI_REASONING_EFFORT -> {
                if (request.thinking.enabled) {
                    request.thinking.effort?.takeIf { it.isNotBlank() }?.let { put("reasoning_effort", it) }
                }
                if (!ProviderCatalog.rejectsTemperature(request.model)) {
                    request.temperature?.let { put("temperature", it) }
                }
            }
            ReasoningProtocol.NONE, ReasoningProtocol.AUTO -> {
                if (!ProviderCatalog.rejectsTemperature(request.model)) {
                    request.temperature?.let { put("temperature", it) }
                }
            }
        }
        if (request.jsonMode) {
            put("response_format", JSONObject().put("type", "json_object"))
        }
        if (stream && request.includeStreamUsage) {
            put("stream_options", JSONObject().put("include_usage", true))
        }
    }
}

/**
 * 第三方 OpenAI 兼容网关收到 400/422 时，根据服务端报错精准移除不兼容的可选参数。
 * 若无可降级字段返回 null。
 */
internal fun downgradeRequestForCompat(request: ChatRequest, errorBody: String): ChatRequest? {
    val msg = errorBody.lowercase()
    var next = request
    var changed = false

    if (next.jsonMode && (msg.contains("response_format") || msg.contains("json_object") || msg.contains("json_schema"))) {
        next = next.copy(jsonMode = false)
        changed = true
    }
    if (!next.preferMaxCompletionTokens && msg.contains("max_completion_tokens")) {
        next = next.copy(preferMaxCompletionTokens = true)
        changed = true
    }
    if ((next.sendThinkingParam || next.reasoningProtocol != ReasoningProtocol.NONE) &&
        (msg.contains("thinking") || msg.contains("reasoning_effort"))
    ) {
        next = next.copy(
            sendThinkingParam = false,
            reasoningProtocol = ReasoningProtocol.NONE,
            thinking = ThinkingConfig(enabled = false)
        )
        changed = true
    }
    if (next.includeStreamUsage && msg.contains("stream_options")) {
        next = next.copy(includeStreamUsage = false)
        changed = true
    }
    if (next.temperature != null && msg.contains("temperature")) {
        next = next.copy(temperature = null)
        changed = true
    }
    return if (changed) next else null
}

class DeepSeekClient internal constructor(private val client: OkHttpClient) {
    constructor() : this(buildDefaultClient())

    private val lastPrewarmByOrigin = ConcurrentHashMap<String, Long>()
    private val prewarmClient: OkHttpClient by lazy {
        client.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    /**
     * 非阻塞预热指定服务商域名的 DNS + TCP + TLS 连接，削减首次请求握手延迟。
     * 同一域名 60 秒内最多触发一次；不携带密钥，任何失败均静默忽略。
     */
    fun prewarm(baseUrl: String) {
        try {
            val endpoint = buildEndpoint(baseUrl, "") ?: return
            val httpUrl = endpoint.toHttpUrlOrNull() ?: return
            val originKey = "${httpUrl.scheme}://${httpUrl.host}:${httpUrl.port}"
            val nowNs = System.nanoTime()
            var shouldFire = false
            lastPrewarmByOrigin.compute(originKey) { _, prev ->
                if (prev == null || nowNs - prev >= PREWARM_THROTTLE_NS) {
                    shouldFire = true
                    nowNs
                } else {
                    prev
                }
            }
            if (!shouldFire) return
            val req = Request.Builder()
                .url(httpUrl)
                .head()
                .build()
            prewarmClient.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = Unit
                override fun onResponse(call: Call, response: Response) {
                    runCatching { response.close() }
                }
            })
        } catch (_: Throwable) {
            // 预热仅用于提速，绝不影响主流程。
        }
    }

    /**
     * 真正的流式请求：OkHttp enqueue + callbackFlow。
     * 支持 400/422 参数不兼容时自动降级重试一次，并自动拆分 `<think>...</think>`。
     */
    fun stream(request: ChatRequest): Flow<ChatStreamEvent> = streamInternal(request, allowCompatRetry = true)

    private fun streamInternal(request: ChatRequest, allowCompatRetry: Boolean): Flow<ChatStreamEvent> = callbackFlow {
        val httpRequest = buildHttpRequest(request, stream = true) {
            trySend(ChatStreamEvent.RequestBodySent)
        }
        val call = client.newCall(httpRequest)
        val closed = AtomicBoolean(false)
        val startedAtNs = System.nanoTime()
        val firstEventAtNs = AtomicLong(0L)
        val lastProgressAtNs = AtomicLong(startedAtNs)

        fun observe(events: List<ChatStreamEvent>) {
            if (events.isEmpty()) return
            val nowNs = System.nanoTime()
            firstEventAtNs.compareAndSet(0L, nowNs)
            if (events.any { it is ChatStreamEvent.ContentDelta || it is ChatStreamEvent.ReasoningDelta }) {
                lastProgressAtNs.set(nowNs)
            }
        }

        // 使用单调时钟避免系统校时/时区切换导致误判超时；45 秒无事件或无有效输出则主动取消。
        val watchdog = launch {
            while (isActive) {
                delay(1_000)
                val nowNs = System.nanoTime()
                if (firstEventAtNs.get() == 0L) {
                    if ((nowNs - startedAtNs) / 1_000_000L >= FIRST_EVENT_TIMEOUT_MS) {
                        close(ApiException("等待模型响应超时（超过 45 秒），请检查网络或稍后重试。"))
                        return@launch
                    }
                } else if ((nowNs - lastProgressAtNs.get()) / 1_000_000L >= NO_PROGRESS_TIMEOUT_MS) {
                    close(ApiException("模型输出中断（超过 45 秒没有有效内容），请重试。"))
                    return@launch
                }
            }
        }

        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (closed.get()) return
                close(
                    if (call.isCanceled()) CancellationException("请求已取消")
                    else ApiException("网络连接失败，请检查网络后重试。", raw = e.message)
                )
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    var compatRetryRequest: ChatRequest? = null
                    response.use { resp ->
                        if (!resp.isSuccessful) {
                            val text = readBoundedErrorBody(resp.body)
                            if (allowCompatRetry && (resp.code == 400 || resp.code == 422)) {
                                compatRetryRequest = downgradeRequestForCompat(request, text)
                            }
                            if (compatRetryRequest == null) {
                                close(mapHttpError(resp.code, text, request.providerName))
                            }
                            return@use
                        }
                        val body = resp.body
                        if (body == null) {
                            close(ApiException("接口没有返回内容。"))
                            return@use
                        }
                        trySend(ChatStreamEvent.ResponseStarted)
                        val parser = SseParser()
                        val thinkSplitter = ThinkTagSplitter()
                        val input = body.byteStream()
                        val buffer = ByteArray(8192)
                        var receivedDone = false
                        var validFinishSeen = false

                        fun emitParsedEvents(rawData: String) {
                            val parsed = parseStreamEvent(rawData, thinkSplitter)
                            observe(parsed)
                            for (ev in parsed) {
                                if (ev is ChatStreamEvent.Finished && isTerminalFinishReason(ev.finishReason)) {
                                    validFinishSeen = true
                                }
                                trySend(ev)
                            }
                        }

                        fun flushThinkSplitter() {
                            val tail = thinkSplitter.flush()
                            val extra = mutableListOf<ChatStreamEvent>()
                            if (tail.reasoning.isNotEmpty()) extra += ChatStreamEvent.ReasoningDelta(tail.reasoning)
                            if (tail.content.isNotEmpty()) extra += ChatStreamEvent.ContentDelta(tail.content)
                            observe(extra)
                            extra.forEach { trySend(it) }
                        }

                        while (!receivedDone) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            val events = parser.feed(buffer, 0, read)
                            for (event in events) {
                                if (event.data.trim() == "[DONE]") {
                                    flushThinkSplitter()
                                    receivedDone = true
                                    trySend(ChatStreamEvent.StreamDone)
                                    break
                                }
                                emitParsedEvents(event.data)
                            }
                        }
                        if (!receivedDone) {
                            parser.finish().forEach { event ->
                                if (event.data.trim() == "[DONE]") {
                                    flushThinkSplitter()
                                    receivedDone = true
                                    trySend(ChatStreamEvent.StreamDone)
                                    return@forEach
                                }
                                emitParsedEvents(event.data)
                            }
                        }
                        flushThinkSplitter()
                        // 部分 OpenAI 兼容网关在流式结束时不发字面 data: [DONE]，但已发出 finish_reason: stop 并正常 EOF。
                        if (!receivedDone && validFinishSeen) {
                            trySend(ChatStreamEvent.StreamDone)
                        }
                    }

                    val retry = compatRetryRequest
                    if (retry != null && !closed.get()) {
                        watchdog.cancel()
                        launch {
                            try {
                                streamInternal(retry, allowCompatRetry = false).collect { send(it) }
                                close()
                            } catch (e: CancellationException) {
                                close(e)
                            } catch (e: Exception) {
                                close(e)
                            }
                        }
                        return
                    }
                    if (!closed.get()) close()
                } catch (e: CancellationException) {
                    close(e)
                } catch (e: IOException) {
                    if (closed.get() || call.isCanceled()) close()
                    else close(ApiException("网络连接中断，请检查网络后重试。", raw = e.message))
                } catch (e: Exception) {
                    close(e)
                }
            }
        })

        awaitClose {
            closed.set(true)
            watchdog.cancel()
            call.cancel()
        }
    }.buffer(Channel.UNLIMITED)

    /** 非流式调用，支持 400/422 参数兼容降级自动重试一次；取消会真正中断底层连接。 */
    suspend fun chatOnce(request: ChatRequest, timeoutMs: Long = CHAT_ONCE_TIMEOUT_MS): ChatResponse =
        chatOnceInternal(request, timeoutMs, allowCompatRetry = true)

    private suspend fun chatOnceInternal(
        request: ChatRequest,
        timeoutMs: Long,
        allowCompatRetry: Boolean
    ): ChatResponse {
        val response = try {
            withTimeout(timeoutMs) { executeTextRequest(buildHttpRequest(request, stream = false)) }
        } catch (e: TimeoutCancellationException) {
            throw ApiException("请求超时（超过 ${timeoutMs / 1000} 秒），请稍后重试或改用快速档。")
        }
        if (response.code !in 200..299) {
            if (allowCompatRetry && (response.code == 400 || response.code == 422)) {
                val downgraded = downgradeRequestForCompat(request, response.body)
                if (downgraded != null) {
                    return chatOnceInternal(downgraded, timeoutMs, allowCompatRetry = false)
                }
            }
            throw mapHttpError(response.code, response.body, request.providerName)
        }
        val json = runCatching { JSONObject(response.body) }.getOrElse {
            throw ApiException("接口返回了无法识别的数据。", raw = response.body.take(500))
        }
        extractApiErrorMessage(json)?.let { errorMsg ->
            throw ApiException(errorMsg, raw = response.body.take(1000))
        }
        val choices = json.optJSONArray("choices")
        if (choices == null || choices.length() == 0) {
            throw ApiException("接口没有返回内容。", raw = response.body.take(1000))
        }
        val choice = choices.getJSONObject(0)
        val message = choice.optJSONObject("message")
            ?: throw ApiException("接口返回结构异常。", raw = response.body.take(1000))
        val rawContent = extractTextContent(message.opt("content"))
        val cleanContent = ThinkTagSplitter.stripThinkBlocks(rawContent)
        return ChatResponse(
            content = cleanContent,
            usage = json.optJSONObject("usage").toUsage(),
            model = (json.opt("model") as? String).orEmpty(),
            finishReason = (choice.opt("finish_reason") as? String)?.takeIf { it.isNotBlank() }
        )
    }

    /**
     * “检查连接”：只拉取 /models，证明接口可达、Key 可用、选中模型是否出现在列表中。
     * 不对模型做生成调用；网络失败不修改本地设置。
     */
    suspend fun checkConnection(
        baseUrl: String,
        apiKey: String,
        model: String,
        providerName: String = if (ModelCatalog.isOfficialBaseUrl(baseUrl)) "DeepSeek" else "模型服务"
    ): ConnectionCheckResult {
        val cleanedKey = SecureKeyStore.sanitizeApiKey(apiKey)
        SecureKeyStore.validateApiKey(cleanedKey)?.let { throw ApiException(it) }
        val endpoint = buildEndpoint(baseUrl, "/models")
            ?: throw ApiException("接口地址无效：Android 版仅允许 https:// 开头的完整地址。")
        val modelsRequest = Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer $cleanedKey")
            .get()
            .build()
        val startedNs = System.nanoTime()
        val response = try {
            withTimeout(CHECK_TIMEOUT_MS) { executeTextRequest(modelsRequest) }
        } catch (e: TimeoutCancellationException) {
            throw ApiException("连接检查超时，请检查网络后重试。")
        }
        val latencyMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(0L)
        if (response.code !in 200..299) throw mapHttpError(response.code, response.body, providerName)
        val modelIds = runCatching {
            val root = JSONObject(response.body)
            val data = root.optJSONArray("data") ?: root.optJSONArray("models") ?: JSONArray()
            (0 until data.length()).mapNotNull { idx ->
                val item = data.opt(idx)
                when (item) {
                    is JSONObject -> (item.optString("id").takeIf { it.isNotBlank() }
                        ?: item.optString("name").takeIf { it.isNotBlank() })
                    is String -> item.takeIf { it.isNotBlank() }
                    else -> null
                }
            }.distinct().sorted()
        }.getOrDefault(emptyList())
        return ConnectionCheckResult(
            modelIds = modelIds,
            selectedModelFound = modelIds.isNotEmpty() && modelIds.any { it.equals(model.trim(), ignoreCase = false) },
            modelListAvailable = modelIds.isNotEmpty(),
            latencyMs = latencyMs
        )
    }

    private data class HttpTextResponse(val code: Int, val body: String)

    /** 用 OkHttp enqueue 实现可取消的非流式请求，避免 execute() 阻塞协程导致超时失效。 */
    private suspend fun executeTextRequest(request: Request): HttpTextResponse =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    continuation.resumeWithException(
                        if (call.isCanceled()) CancellationException("请求已取消")
                        else ApiException("网络连接失败，请检查网络后重试。", raw = e.message)
                    )
                }

                override fun onResponse(call: Call, response: Response) {
                    if (!continuation.isActive) {
                        response.close()
                        return
                    }
                    try {
                        response.use {
                            continuation.resume(HttpTextResponse(it.code, it.body?.string().orEmpty()))
                        }
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            })
        }

    /**
     * “验证模型”：用户主动触发一次极短文字请求，输出预算 128 token。
     * 返回 null 表示拿到可读回答；只验证文字链路，不能声明图片解析已验证。
     */
    suspend fun verifyModel(
        baseUrl: String,
        apiKey: String,
        model: String,
        reasoningProtocol: ReasoningProtocol = if (ModelCatalog.isOfficialBaseUrl(baseUrl) &&
            ModelCatalog.capability(model) != ModelCapability.UNKNOWN
        ) ReasoningProtocol.DEEPSEEK_THINKING else ReasoningProtocol.NONE,
        providerName: String = if (ModelCatalog.isOfficialBaseUrl(baseUrl)) "DeepSeek" else "模型服务"
    ): String? =
        withContext(Dispatchers.IO) {
            val cleanedKey = SecureKeyStore.sanitizeApiKey(apiKey)
            SecureKeyStore.validateApiKey(cleanedKey)?.let { return@withContext it }
            try {
                val officialKnown = ModelCatalog.isOfficialBaseUrl(baseUrl) &&
                    ModelCatalog.capability(model) != ModelCapability.UNKNOWN
                val response = chatOnce(
                    ChatRequest(
                        baseUrl = baseUrl,
                        apiKey = cleanedKey,
                        model = model,
                        messages = listOf(
                            ChatMessage("system", "你是连通性检测助手，只回复 OK。"),
                            ChatMessage("user", "ping")
                        ),
                        maxTokens = 128,
                        temperature = if (ProviderCatalog.rejectsTemperature(model)) null else 0.0,
                        thinking = ThinkingConfig(enabled = false),
                        sendThinkingParam = officialKnown,
                        reasoningProtocol = reasoningProtocol,
                        providerName = providerName
                    )
                )
                when {
                    response.content.isBlank() -> "模型返回空内容，请检查模型是否可用。"
                    response.finishReason == null -> "模型响应缺少 finish_reason，无法确认结果完整。"
                    !isTerminalFinishReason(response.finishReason) ->
                        "模型返回未正常结束（${response.finishReason}）。"
                    else -> null
                }
            } catch (e: ApiException) {
                e.message
            }
        }

    private fun buildHttpRequest(
        request: ChatRequest,
        stream: Boolean,
        onBodySent: (() -> Unit)? = null
    ): Request {
        val cleanedKey = SecureKeyStore.sanitizeApiKey(request.apiKey)
        SecureKeyStore.validateApiKey(cleanedKey)?.let { throw ApiException(it) }
        val endpoint = buildEndpoint(request.baseUrl, "/chat/completions")
            ?: throw ApiException("接口地址无效：Android 版仅允许 https:// 开头的完整地址。")
        val payload = buildChatPayload(request, stream = stream)
        val payloadBytes = payload.toString().toByteArray(Charsets.UTF_8)
        if (payloadBytes.size > MAX_REQUEST_BYTES) {
            throw ApiException("题目图片总量过大（超过 28MB），请减少图片数量或重新裁剪后再试。")
        }
        return Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer $cleanedKey")
            .addHeader("Content-Type", "application/json")
            .apply {
                if (onBodySent != null) {
                    tag(RequestBodySentCallback::class.java, RequestBodySentCallback(onBodySent))
                }
            }
            .post(payloadBytes.toRequestBody(JSON_TYPE))
            .build()
    }

    /**
     * 一个 SSE data 块可能同时携带 usage、正文增量和 finish_reason，必须按列表返回，
     * 不能因为先读到 usage 就丢掉同一块的结束原因。
     */
    private fun parseStreamEvent(
        data: String,
        thinkSplitter: ThinkTagSplitter
    ): List<ChatStreamEvent> {
        if (data.isBlank()) return emptyList()
        val json = runCatching { JSONObject(data) }.getOrElse {
            throw ApiException("流式接口返回了无法识别的数据。", raw = data.take(500))
        }
        extractApiErrorMessage(json)?.let { errorMsg ->
            throw ApiException(errorMsg, raw = data.take(1000))
        }
        val events = mutableListOf<ChatStreamEvent>()
        (json.opt("model") as? String)?.takeIf { it.isNotBlank() }
            ?.let { events += ChatStreamEvent.ResponseModel(it) }
        val usage = json.optJSONObject("usage").toUsage()
        if (usage.isAvailable) events += ChatStreamEvent.UsageUpdate(usage)
        val choices = json.optJSONArray("choices") ?: return events
        if (choices.length() == 0) return events
        val choice = choices.optJSONObject(0) ?: return events
        val delta = choice.optJSONObject("delta") ?: choice.optJSONObject("message")
        val reasoning = ((delta?.opt("reasoning_content") as? String)?.takeIf { it.isNotBlank() }
            ?: (delta?.opt("reasoning") as? String).orEmpty())
        val rawContent = extractTextContent(delta?.opt("content"))
        if (reasoning.isNotBlank()) events += ChatStreamEvent.ReasoningDelta(reasoning)
        if (rawContent.isNotEmpty()) {
            val split = thinkSplitter.feed(rawContent)
            if (split.reasoning.isNotEmpty()) events += ChatStreamEvent.ReasoningDelta(split.reasoning)
            if (split.content.isNotEmpty()) events += ChatStreamEvent.ContentDelta(split.content)
        }
        val finishReason = (choice.opt("finish_reason") as? String)?.takeIf { it.isNotBlank() }
        if (finishReason != null) events += ChatStreamEvent.Finished(finishReason)
        return events
    }

    private fun extractTextContent(raw: Any?): String = when (raw) {
        is String -> raw
        is JSONArray -> buildString {
            for (i in 0 until raw.length()) {
                when (val part = raw.opt(i)) {
                    is String -> append(part)
                    is JSONObject -> {
                        val text = part.opt("text") as? String
                        if (!text.isNullOrEmpty()) append(text)
                    }
                }
            }
        }
        else -> ""
    }

    private fun extractApiErrorMessage(json: JSONObject): String? {
        val errorObj = json.optJSONObject("error")
        if (errorObj != null) {
            return (errorObj.opt("message") as? String)?.takeIf { it.isNotBlank() }
                ?: (errorObj.opt("code") as? String)?.takeIf { it.isNotBlank() }
                ?: "接口返回错误"
        }
        val errorStr = json.opt("error") as? String
        if (!errorStr.isNullOrBlank()) return errorStr
        return null
    }

    private fun buildEndpoint(baseUrl: String, path: String): String? {
        val base = SettingsRepository.normalizeBaseUrl(baseUrl)
        val uri = runCatching { java.net.URI(base) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https") return null
        if (uri.host.isNullOrBlank()) return null
        val full = base + path
        return full.toHttpUrlOrNull()?.toString()
    }

    private fun mapHttpError(code: Int, body: String, providerName: String): ApiException {
        val apiMessage = runCatching {
            val json = JSONObject(body)
            json.optJSONObject("error")?.opt("message") as? String
                ?: (json.opt("error") as? String)
                ?: (json.opt("message") as? String)
        }.getOrNull().orEmpty()
        val message = when (code) {
            400 -> "请求格式被接口拒绝。${apiMessage.takeIf { it.isNotBlank() }?.let { "（$it）" } ?: ""}"
            401 -> "API 密钥无效或已失效，请到设置中重新填写。"
            402 -> "账户余额不足，请检查当前服务商账户余额后重试。"
            403 -> "没有权限访问当前模型或接口。${apiMessage.takeIf { it.isNotBlank() }?.let { "（$it）" } ?: ""}"
            404 -> "接口地址或模型名称不正确。${apiMessage.take(160)}"
            422 -> "请求内容不符合接口要求，请检查图片或文字。${apiMessage.takeIf { it.isNotBlank() }?.let { "（$it）" } ?: ""}"
            429 -> "请求过于频繁或额度已用尽，请稍等片刻再试。"
            in 500..599 -> "$providerName 服务暂时不可用，请稍后重试。"
            else -> "接口请求失败（HTTP $code）。${apiMessage.take(160)}"
        }
        return ApiException(message, code, body.take(1000))
    }

    private fun JSONObject?.toUsage(): Usage {
        if (this == null) return Usage()
        return Usage(
            promptTokens = optInt("prompt_tokens", 0),
            completionTokens = optInt("completion_tokens", 0),
            totalTokens = optInt("total_tokens", 0)
        )
    }

    private fun readBoundedErrorBody(body: okhttp3.ResponseBody?, maxBytes: Int = 64 * 1024): String {
        if (body == null) return ""
        val buffer = ByteArray(4096)
        val out = java.io.ByteArrayOutputStream()
        body.byteStream().use { input ->
            var remaining = maxBytes
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size, remaining))
                if (read <= 0) break
                out.write(buffer, 0, read)
                remaining -= read
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private class RequestBodySentCallback(val onSent: () -> Unit)

    companion object {
        private const val CHAT_ONCE_TIMEOUT_MS = 120_000L
        private const val CHECK_TIMEOUT_MS = 30_000L
        private const val FIRST_EVENT_TIMEOUT_MS = 45_000L
        private const val NO_PROGRESS_TIMEOUT_MS = 45_000L
        private const val MAX_REQUEST_BYTES = 28 * 1024 * 1024
        private const val PREWARM_THROTTLE_NS = 60_000_000_000L
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private val BODY_SENT_EVENT_LISTENER = object : EventListener() {
            override fun requestBodyEnd(call: Call, byteCount: Long) {
                call.request().tag(RequestBodySentCallback::class.java)?.onSent?.invoke()
            }
        }

        private fun buildDefaultClient(): OkHttpClient {
            val dispatcher = Dispatcher().apply {
                maxRequests = 16
                maxRequestsPerHost = 6
            }
            return OkHttpClient.Builder()
                .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
                .dispatcher(dispatcher)
                .retryOnConnectionFailure(true)
                .eventListenerFactory { BODY_SENT_EVENT_LISTENER }
                .connectTimeout(15, TimeUnit.SECONDS)
                // 流式回答的耗时由调用侧 withTimeout 按快速/标准/详细档位控制；
                // 这里不能设 45s 固定读超时，否则长答案会在模式超时前被 OkHttp 截断。
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build()
        }

        internal fun isTerminalFinishReason(reason: String?): Boolean =
            reason?.trim()?.lowercase() in setOf("stop", "normal", "end_turn")
    }
}
