package com.xjb.medicalquestionai.data

import android.os.SystemClock
import com.xjb.medicalquestionai.hasRepeatedJsonNullPrefix
import com.xjb.medicalquestionai.isJsonNullLiteral
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

sealed interface AnalysisEvent {
    data object WaitingForModel : AnalysisEvent
    data class Stage(val index: Int, val total: Int, val label: String) : AnalysisEvent
    data class Preview(val preview: AnalysisPreview) : AnalysisEvent
    data class Reasoning(val text: String) : AnalysisEvent
    data class Completed(val result: AnalysisResult) : AnalysisEvent
    data class Failed(val message: String) : AnalysisEvent
}

class QuestionAnalyzer(
    private val client: DeepSeekClient,
    private val imageStore: ImageStore
) {
    /**
     * 流式分析：边收边发预览，最后统一做一次严格校验。
     * 返回的 Flow 只会抛 CancellationException，其余错误以 Failed 事件返回，避免调用方漏捕。
     */
    fun analyzeStream(
        draft: QuestionDraft,
        apiKey: String,
        model: String,
        baseUrl: String,
        mode: AnswerMode,
        customModelSupportsImages: Boolean = false,
        customModelStreaming: Boolean = false,
        clickedAtElapsedRealtime: Long = SystemClock.elapsedRealtime(),
        supportsJsonMode: Boolean? = null,
        reasoningProtocol: ReasoningProtocol? = null,
        includeStreamUsage: Boolean? = null,
        providerName: String? = null
    ): Flow<AnalysisEvent> = flow {
        val totalStages = 4
        val clickAt = clickedAtElapsedRealtime
        var imageReadyAt: Long?
        var requestReadyAt: Long?
        var requestBodySentAt: Long? = null
        var headersAt: Long? = null
        var firstEventAt: Long? = null
        var firstContentAt: Long? = null
        var firstAnswerAt: Long? = null
        emit(AnalysisEvent.Stage(0, totalStages, "正在读取并压缩图片"))
        try {
            withTimeout(mode.timeoutMs) {
            val isOfficialDeepSeek = ModelCatalog.isOfficialBaseUrl(baseUrl)
            val capability = ModelCatalog.capability(model)
            val allowsImages = if (isOfficialDeepSeek) {
                ModelCatalog.supportsImages(model, customModelSupportsImages)
            } else {
                customModelSupportsImages
            }
            if (draft.images.isNotEmpty() && !allowsImages) {
                val message = when {
                    isOfficialDeepSeek && capability == ModelCapability.UNSUPPORTED ->
                        "当前模型 ${ModelCatalog.displayName(model)} 不支持图片，请切换到支持图片的模型后再试。"
                    else ->
                        "当前模型未开启图片识别。请在设置中切换支持图片的模型或开启图片支持。"
                }
                throw ApiException(message)
            }
            if (draft.images.isNotEmpty() &&
                imageStore.totalBytes(draft.images.map { it.path }) > MAX_TOTAL_IMAGE_BYTES
            ) {
                throw ApiException("图片总大小过大，请减少图片数量或先裁剪。")
            }
            val images = draft.images.map { imageStore.readBase64(it.path) }
            imageReadyAt = SystemClock.elapsedRealtime()
            emit(AnalysisEvent.Stage(1, totalStages, "正在上传题目"))

            val knownDeepSeek = isOfficialDeepSeek && capability != ModelCapability.UNKNOWN
            val resolvedProtocol = reasoningProtocol ?: if (knownDeepSeek) {
                ReasoningProtocol.DEEPSEEK_THINKING
            } else {
                ReasoningProtocol.NONE
            }
            val thinkingEnabled = mode.thinkingEnabled && (
                resolvedProtocol == ReasoningProtocol.DEEPSEEK_THINKING ||
                    resolvedProtocol == ReasoningProtocol.OPENAI_REASONING_EFFORT
                )
            val resolvedJsonMode = supportsJsonMode ?: knownDeepSeek
            val resolvedStreamUsage = includeStreamUsage ?: isOfficialDeepSeek
            val resolvedProviderName = providerName ?: if (isOfficialDeepSeek) "DeepSeek" else "模型服务"
            val temperature = when {
                ProviderCatalog.rejectsTemperature(model) -> null
                resolvedProtocol == ReasoningProtocol.DEEPSEEK_THINKING && thinkingEnabled -> null
                else -> 0.1
            }

            val request = ChatRequest(
                baseUrl = baseUrl,
                apiKey = apiKey,
                model = model,
                messages = listOf(
                    ChatMessage("system", buildSystemPrompt(mode)),
                    ChatMessage("user", buildUserPrompt(draft))
                ),
                imagesBase64 = images,
                maxTokens = mode.maxTokens,
                temperature = temperature,
                thinking = ThinkingConfig(thinkingEnabled, if (thinkingEnabled) mode.reasoningEffort else null),
                sendThinkingParam = resolvedProtocol == ReasoningProtocol.DEEPSEEK_THINKING,
                jsonMode = resolvedJsonMode,
                reasoningProtocol = resolvedProtocol,
                includeStreamUsage = resolvedStreamUsage,
                providerName = resolvedProviderName
            )
            requestReadyAt = SystemClock.elapsedRealtime()
            val content = StringBuilder()
            val previewParser = PreviewJsonParser()
            var usage = Usage()
            var responseModel = ""
            var lastPreviewLength = 0
            var lastPreviewAt = 0L
            var sawAnswerBoundary = false
            var emittedAnswerStage = false
            var finishReason: String? = null
            var sawDone = false
            // 未知/自定义接口默认按设置中的流式支持开关决定，官方模型始终走流式。
            val usedStream = knownDeepSeek || customModelStreaming
            if (!usedStream) {
                emit(AnalysisEvent.WaitingForModel)
                val response = client.chatOnce(request, mode.timeoutMs)
                if (!emittedAnswerStage) {
                    emittedAnswerStage = true
                    emit(AnalysisEvent.Stage(2, totalStages, "正在接收答案"))
                }
                content.append(response.content)
                usage = response.usage
                responseModel = response.model
                finishReason = response.finishReason
                if (response.content.isNotBlank()) firstAnswerAt = SystemClock.elapsedRealtime()
                sawDone = true
            } else {
                client.stream(request).collect { event ->
                    val now = SystemClock.elapsedRealtime()
                    if (event !is ChatStreamEvent.ResponseStarted &&
                        event !is ChatStreamEvent.RequestBodySent &&
                        firstEventAt == null
                    ) {
                        firstEventAt = now
                    }
                    when (event) {
                        is ChatStreamEvent.RequestBodySent -> requestBodySentAt = now
                        is ChatStreamEvent.ResponseStarted -> {
                            headersAt = now
                            emit(AnalysisEvent.WaitingForModel)
                        }
                        is ChatStreamEvent.ResponseModel -> responseModel = event.model
                        is ChatStreamEvent.ReasoningDelta -> {
                            emit(AnalysisEvent.Reasoning(event.text))
                            if (!emittedAnswerStage && mode == AnswerMode.DETAILED) {
                                emittedAnswerStage = true
                                emit(AnalysisEvent.Stage(2, totalStages, "正在逐项分析选项"))
                            }
                        }
                        is ChatStreamEvent.ContentDelta -> {
                            if (firstContentAt == null) firstContentAt = now
                            if (!emittedAnswerStage) {
                                emittedAnswerStage = true
                                emit(AnalysisEvent.Stage(2, totalStages, "正在接收答案"))
                            }
                            content.append(event.text)
                            val deltaLen = content.length - lastPreviewLength
                            val elapsed = now - lastPreviewAt
                            val shouldParsePreview = if (firstAnswerAt == null) {
                                val answerBoundary = !sawAnswerBoundary &&
                                    content.length <= 512 &&
                                    content.indexOf("\"answer\"") >= 0 &&
                                    event.text.indexOf(']') >= 0
                                val answerTextBoundary = content.length <= 512 &&
                                    content.indexOf("\"answer_text\"") >= 0 &&
                                    event.text.indexOf('"') >= 0 &&
                                    elapsed >= 24L
                                if (answerBoundary) sawAnswerBoundary = true
                                answerBoundary || answerTextBoundary ||
                                    (deltaLen >= 24 && (elapsed >= 60L || deltaLen >= 96))
                            } else {
                                deltaLen >= 48 && (elapsed >= 120L || deltaLen >= 256)
                            }
                            if (shouldParsePreview) {
                                lastPreviewLength = content.length
                                lastPreviewAt = now
                                previewParser.feed(
                                    content.toString(),
                                    draft.questionType,
                                    draft.images.size
                                )?.let {
                                    if (firstAnswerAt == null && !it.answerInvalid &&
                                        (it.answer.isNotEmpty() || it.answerText.isNotBlank())
                                    ) {
                                        firstAnswerAt = now
                                    }
                                    emit(AnalysisEvent.Preview(it))
                                }
                            }
                        }
                        is ChatStreamEvent.UsageUpdate -> usage = event.usage
                        is ChatStreamEvent.Finished -> finishReason = event.finishReason
                        is ChatStreamEvent.StreamDone -> sawDone = true
                    }
                }
            }
            val normalizedFinishReason = validateFinishReason(finishReason, "回答")
            if (!sawDone) {
                throw ApiException("连接提前中断，未收到完整结束标记，请重试。")
            }
            previewParser.feed(content.toString(), draft.questionType, draft.images.size)?.let {
                if (firstAnswerAt == null && !it.answerInvalid &&
                    (it.answer.isNotEmpty() || it.answerText.isNotBlank())
                ) {
                    firstAnswerAt = SystemClock.elapsedRealtime()
                }
                emit(AnalysisEvent.Preview(it))
            }
            emit(AnalysisEvent.Stage(totalStages - 1, totalStages, "正在核对答案"))
            val validationStartAt = SystemClock.elapsedRealtime()
            val parsedResult = parseResult(content.toString(), draft)
            val validationEndAt = SystemClock.elapsedRealtime()
            val result = parsedResult.copy(
                usage = usage,
                metrics = AnalysisMetrics(
                    requestModel = model,
                    responseModel = responseModel,
                    thinkingEnabled = thinkingEnabled,
                    streamed = usedStream,
                    finishReason = normalizedFinishReason,
                    transportClosed = sawDone,
                    saveStatus = "pending",
                    totalMs = 0,
                    answerMode = mode.storageValue,
                    clickToImageReadyMs = imageReadyAt?.minus(clickAt),
                    clickToRequestReadyMs = requestReadyAt?.minus(clickAt),
                    clickToRequestBodySentMs = requestBodySentAt?.minus(clickAt),
                    clickToHeadersMs = headersAt?.minus(clickAt),
                    clickToFirstEventMs = firstEventAt?.minus(clickAt),
                    clickToFirstContentMs = firstContentAt?.minus(clickAt),
                    clickToFirstAnswerMs = firstAnswerAt?.minus(clickAt),
                    validationMs = (validationEndAt - validationStartAt).coerceAtLeast(0)
                )
            )
            emit(AnalysisEvent.Completed(result))
            }
        } catch (e: TimeoutCancellationException) {
            emit(AnalysisEvent.Failed("分析超时（超过 ${mode.timeoutMs / 1000} 秒），请改用快速档或稍后重试。"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(AnalysisEvent.Failed(e.message ?: "分析失败，请稍后重试"))
        }
    }.flowOn(Dispatchers.IO)

    suspend fun followUp(
        question: Question,
        previous: List<FollowUp>,
        followUpText: String,
        attachImages: Boolean,
        apiKey: String,
        model: String,
        baseUrl: String,
        mode: AnswerMode = AnswerMode.STANDARD,
        customModelSupportsImages: Boolean = false,
        reasoningProtocol: ReasoningProtocol? = null,
        includeStreamUsage: Boolean? = null,
        providerName: String? = null
    ): FollowUpAnswer = withContext(Dispatchers.IO) {
        val request = buildFollowUpRequest(
            question, previous, followUpText, attachImages, apiKey, model, baseUrl, mode,
            customModelSupportsImages, reasoningProtocol, includeStreamUsage, providerName
        )
        val response = client.chatOnce(request, mode.timeoutMs)
        validateFinishReason(response.finishReason, "追问回答")
        FollowUpAnswer(content = response.content.trim(), usage = response.usage)
    }

    /** 流式追问：正文边收边显示，取消时由调用方保留已收到的部分。 */
    fun followUpStream(
        question: Question,
        previous: List<FollowUp>,
        followUpText: String,
        attachImages: Boolean,
        apiKey: String,
        model: String,
        baseUrl: String,
        mode: AnswerMode = AnswerMode.STANDARD,
        customModelSupportsImages: Boolean = false,
        customModelStreaming: Boolean = false,
        reasoningProtocol: ReasoningProtocol? = null,
        includeStreamUsage: Boolean? = null,
        providerName: String? = null
    ): Flow<ChatStreamEvent> = flow {
        try {
            withTimeout(mode.timeoutMs) {
                val request = buildFollowUpRequest(
                    question, previous, followUpText, attachImages, apiKey, model, baseUrl, mode,
                    customModelSupportsImages, reasoningProtocol, includeStreamUsage, providerName
                )
                val knownDeepSeek = ModelCatalog.isOfficialBaseUrl(baseUrl) &&
                    ModelCatalog.capability(model) != ModelCapability.UNKNOWN
                if (!knownDeepSeek && !customModelStreaming) {
                    emit(ChatStreamEvent.ResponseStarted)
                    val response = client.chatOnce(request, mode.timeoutMs)
                    emit(ChatStreamEvent.ContentDelta(response.content))
                    emit(ChatStreamEvent.UsageUpdate(response.usage))
                    emit(ChatStreamEvent.Finished(response.finishReason))
                    emit(ChatStreamEvent.StreamDone)
                } else {
                    emitAll(client.stream(request))
                }
            }
        } catch (e: TimeoutCancellationException) {
            throw ApiException("追问超时（超过 ${mode.timeoutMs / 1000} 秒），请稍后重试或改用快速档。")
        }
    }.flowOn(Dispatchers.IO)

    private fun buildFollowUpRequest(
        question: Question,
        previous: List<FollowUp>,
        followUpText: String,
        attachImages: Boolean,
        apiKey: String,
        model: String,
        baseUrl: String,
        mode: AnswerMode,
        customModelSupportsImages: Boolean = false,
        reasoningProtocol: ReasoningProtocol? = null,
        includeStreamUsage: Boolean? = null,
        providerName: String? = null
    ): ChatRequest {
        val result = question.result ?: throw ApiException("这道题还没有可追问的解析。")
        val isOfficialDeepSeek = ModelCatalog.isOfficialBaseUrl(baseUrl)
        val allowsImages = if (isOfficialDeepSeek) {
            ModelCatalog.supportsImages(model, customModelSupportsImages)
        } else {
            customModelSupportsImages
        }
        if (attachImages && question.imagePaths.isNotEmpty() && !allowsImages) {
            val message = when {
                isOfficialDeepSeek && ModelCatalog.capability(model) == ModelCapability.UNSUPPORTED ->
                    "当前模型 ${ModelCatalog.displayName(model)} 不支持图片，请关闭“附带原图”或切换支持图片的模型。"
                else ->
                    "当前模型未开启图片识别，请关闭“附带原图”，或在设置中开启图片支持。"
            }
            throw ApiException(message)
        }
        if (question.imagePaths.isNotEmpty() && attachImages &&
            imageStore.totalBytes(question.imagePaths) > MAX_TOTAL_IMAGE_BYTES
        ) {
            throw ApiException("原图总大小过大，请关闭“附带原图”后再追问。")
        }
        val messages = mutableListOf(
            ChatMessage("system", FOLLOW_UP_SYSTEM_PROMPT),
            ChatMessage("user", trimQuestionContext(buildQuestionContext(question, result))),
            ChatMessage("assistant", result.answerDisplay.ifBlank { "（上一次解析没有给出答案）" })
        )
        val questionContextChars = messages[1].content.length
        trimFollowUpHistory(
            previous,
            maxChars = (MAX_FOLLOW_UP_HISTORY_CHARS - questionContextChars).coerceAtLeast(0)
        ).forEach { item ->
            messages += ChatMessage(item.role, item.content)
        }
        messages += ChatMessage("user", followUpText)
        val images = if (attachImages) question.imagePaths.map { imageStore.readBase64(it) } else emptyList()
        val knownDeepSeek = isOfficialDeepSeek && ModelCatalog.capability(model) != ModelCapability.UNKNOWN
        val resolvedProtocol = reasoningProtocol ?: if (knownDeepSeek) {
            ReasoningProtocol.DEEPSEEK_THINKING
        } else {
            ReasoningProtocol.NONE
        }
        val thinkingEnabled = mode.thinkingEnabled && (
            resolvedProtocol == ReasoningProtocol.DEEPSEEK_THINKING ||
                resolvedProtocol == ReasoningProtocol.OPENAI_REASONING_EFFORT
            )
        val temperature = when {
            ProviderCatalog.rejectsTemperature(model) -> null
            resolvedProtocol == ReasoningProtocol.DEEPSEEK_THINKING && thinkingEnabled -> null
            else -> 0.1
        }
        return ChatRequest(
            baseUrl = baseUrl,
            apiKey = apiKey,
            model = model,
            messages = messages,
            imagesBase64 = images,
            maxTokens = mode.maxTokens,
            temperature = temperature,
            thinking = ThinkingConfig(thinkingEnabled, if (thinkingEnabled) mode.reasoningEffort else null),
            sendThinkingParam = resolvedProtocol == ReasoningProtocol.DEEPSEEK_THINKING,
            jsonMode = false,
            reasoningProtocol = resolvedProtocol,
            includeStreamUsage = includeStreamUsage ?: isOfficialDeepSeek,
            providerName = providerName ?: if (isOfficialDeepSeek) "DeepSeek" else "模型服务"
        )
    }

    /** 供单元测试直接调用：严格解析由 [AnalysisResultParser] 负责。 */
    internal fun parseResult(raw: String, draft: QuestionDraft): AnalysisResult =
        AnalysisResultParser.parse(raw, draft)

    private fun buildQuestionContext(question: Question, result: AnalysisResult): String = buildString {
        appendLine("这是一次围绕同一道医学题的追问。下面是原题和上次解析，请以此为基础回答。")
        appendLine("【用户输入的题目文字】")
        appendLine(question.questionText.ifBlank { "（无文字输入）" })
        appendLine("【识别出的完整题干】")
        appendLine(result.recognizedQuestion.ifBlank { "（未识别出完整题干）" })
        appendLine("【上次答案】")
        appendLine(result.answerDisplay.ifBlank { "（无）" })
        if (result.reasoningSteps.isNotEmpty()) {
            appendLine("【上次推理要点】")
            result.reasoningSteps.forEachIndexed { index, step ->
                appendLine("${index + 1}. ${step.title}：${step.detail}")
            }
        }
        if (result.imageObservations.isNotEmpty()) {
            appendLine("【上次的图片观察】")
            result.imageObservations.forEach { observation ->
                appendLine("- 图 ${observation.imageIndex}：${observation.observation}")
                if (observation.uncertainty.isNotBlank()) appendLine("  不确定：${observation.uncertainty}")
            }
        }
        if (result.optionAnalyses.isNotEmpty()) {
            appendLine("【上次的选项分析】")
            result.optionAnalyses.forEach { option ->
                appendLine("- ${option.option}：${option.verdict}；${option.reason}")
            }
        }
        if (result.keyPoints.isNotEmpty()) {
            appendLine("【关键知识点】")
            result.keyPoints.forEach { appendLine("- $it") }
        }
        appendLine("【图片】原题共有 ${question.imagePaths.size} 张图片。")
        if (question.imagePaths.isNotEmpty()) {
            appendLine("如果本轮消息附带原图，请结合图片回答；如果没有附带，请不要假装看到了图片细节。")
        }
    }

    private fun buildUserPrompt(draft: QuestionDraft): String = buildString {
        append("题型：").append(draft.questionType.label)
        if (draft.questionType == QuestionType.AUTO) append("（自行判断）")
        appendLine()
        appendLine("文字：${draft.text.ifBlank { "（无）" }}")
        if (draft.images.isNotEmpty()) {
            appendLine("图片：${draft.images.size} 张（逐张核对题干、选项与单位；图文冲突请指出并以清晰者为准）。")
        } else {
            appendLine("图片：0 张")
        }
    }

    private fun buildSystemPrompt(mode: AnswerMode): String = buildString {
        append(SYSTEM_PROMPT)
        append("\n\n模式【${mode.label}】：")
        append(
            when (mode) {
                AnswerMode.FAST ->
                    "先结论后精简解释；reasoning_steps≤3步，option_analysis仅写正确项+1-2干扰项，key_points≤2条，pitfalls≤1条。"
                AnswerMode.STANDARD ->
                    "先结论后清晰解释；reasoning_steps 3-6步，option_analysis逐项说明，key_points与pitfalls各1-3条。"
                AnswerMode.DETAILED ->
                    "完整讲题；reasoning_steps 6-10步，option_analysis逐项说明并补易混鉴别，key_points与pitfalls各3-5条。"
            }
        )
        append(" 仅输出上述合法JSON，禁用Markdown。")
    }

    companion object {
        const val PROMPT_VERSION = "device-feedback-v4"
        internal const val MAX_FOLLOW_UP_HISTORY_CHARS = 12_000
        internal const val MAX_QUESTION_CONTEXT_CHARS = 8_000
        private const val MAX_TOTAL_IMAGE_BYTES = 18L * 1024 * 1024

        /**
         * 流式结束原因必须显式存在且只能为 stop/normal/end_turn；
         * length、content_filter、缺失或未知值都说明答案不完整，不能写入数据库冒充成功。
         */
        internal fun validateFinishReason(raw: String?, label: String = "回答"): String {
            val normalized = raw?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
                ?: throw ApiException("接口未返回结束原因，无法确认${label}是否完整，请重试。")
            return when (normalized) {
                "length" -> throw ApiException("${label}未完成（达到长度上限）。请切换到更高档位后重试。")
                "content_filter" -> throw ApiException("${label}被模型安全策略截断，请调整题目图片或描述后重试。")
                "stop", "normal", "end_turn" -> normalized
                else -> throw ApiException("模型输出未正常完成（结束原因：$normalized），请重试。")
            }
        }

        /** 题干上下文也受预算限制，避免原题/上次解析很长时挤掉追问历史。 */
        internal fun trimQuestionContext(
            context: String,
            maxChars: Int = MAX_QUESTION_CONTEXT_CHARS
        ): String {
            if (maxChars <= 0) return ""
            if (context.length <= maxChars) return context
            val marker = "\n（原题上下文过长，已截断）"
            if (maxChars <= marker.length) return context.take(maxChars)
            return context.take(maxChars - marker.length).trimEnd() + marker
        }

        private fun FollowUp.isUsableForHistory(): Boolean =
            !failed &&
                content.isNotBlank() &&
                !content.isJsonNullLiteral() &&
                !content.hasRepeatedJsonNullPrefix() &&
                !content.contains("已停止生成") &&
                !content.startsWith("（追问失败：")

        /** 按整轮裁剪追问历史：从最新一轮往前保留，绝不留下只有半轮的消息。 */
        internal fun trimFollowUpHistory(
            previous: List<FollowUp>,
            maxChars: Int = MAX_FOLLOW_UP_HISTORY_CHARS
        ): List<FollowUp> {
            if (maxChars <= 0) return emptyList()
            val turns = mutableListOf<MutableList<FollowUp>>()
            var current: MutableList<FollowUp>? = null
            previous.forEach { item ->
                if (item.role != "user" && item.role != "assistant") return@forEach
                if (!item.isUsableForHistory()) return@forEach
                if (item.role == "user") {
                    current = mutableListOf(item)
                    turns += current!!
                } else {
                    // 没有对应提问的孤立回答无法构成完整轮次，直接丢弃。
                    current?.add(item)
                }
            }
            val kept = ArrayDeque<MutableList<FollowUp>>()
            var used = 0
            for (turn in turns.asReversed()) {
                // 只保留同时包含用户问题和助手回答的完整轮次。
                if (turn.none { it.role == "user" } || turn.none { it.role == "assistant" }) continue
                val cost = turn.sumOf { it.content.length }
                if (used + cost > maxChars) break
                kept.addFirst(turn)
                used += cost
            }
            return kept.flatten()
        }

        private val FOLLOW_UP_SYSTEM_PROMPT = """
你是“医学拍题助手”的解题老师，正在回答学生围绕上一道医学题提出的追问。请结合原题、上次解析和本轮问题，用严谨、好懂的中文讲解。

要求：
1. 只依据原题、图片中可见信息和对话内容回答；信息不足时明确指出缺少什么，不要编造。
2. 如果学生的问题指向选项辨析，请逐项说明为什么对、为什么错。
3. 如果学生要求换一种说法，请用更基础的语言重新解释，并给出记忆抓手。
4. 可以分点、分段，但不要输出 JSON，也不要使用 Markdown 表格。不要写临床诊疗建议。
5. 回答控制在 600 字以内，除非学生明确要求展开。
        """.trimIndent()

        private val SYSTEM_PROMPT = """
你是医学拍题助手解题老师，仅作学习辅助，不作临床诊疗建议。
原则：
1. 仅据题干、选项和图片可见信息作答；不清、残缺或存疑时禁猜禁编，降confidence并在warnings说明核对项。
2. 抓准限定词：否定词、最可能、首选、禁忌、年龄、性别、病程、单位及剂量。
3. question_count填可见题数(正整数)；>1题时禁只答一题标answered，须needs_confirmation并在warnings注明需裁剪。
4. page_complete仅当题干与选项完整无截断时为true；否则false、needs_confirmation并说明缺失。
5. 单选(single)1项；多选(multiple)全部正确项；填空(fill)按序写answer_text(第1空：…；第2空：…)；简答(short)先结论后要点。
6. 推理先考点后鉴别，禁空话及虚构指南/文献/剂量/标准。
7. 非医学题：status="out_of_scope"，answer_text礼貌说明仅答医学题。

仅输出一个合法JSON，禁Markdown/注释/多余文字；字段顺序如下：
{"status":"answered","question_type":"single","answer":["A"],"answer_text":"答案文字(填空/简答填此)","recognized_question":"完整题干与选项","question_count":1,"page_complete":true,"options_seen":[{"letter":"A","text":"逐字抄录选项"}],"image_observations":[{"image_index":1,"observation":"本图可见内容","uncertainty":""}],"option_analysis":[{"option":"A","verdict":"正确","reason":"依据"}],"reasoning_steps":[{"title":"步骤","detail":"推理鉴别"}],"key_points":["考点"],"pitfalls":["易错点"],"confidence":"high","warnings":[]}

枚举与校验：
- status：answered|needs_confirmation|out_of_scope
- question_type：single|multiple|fill|short|unknown
- verdict：正确|错误|无法判断；confidence：high|medium|low
- 有图时image_observations每图1条(image_index从1递增，observation非空，不臆断模糊处)。
- 选择题必填options_seen(逐字抄录禁改写脑补)与option_analysis(逐项)，answer须取自options_seen字母；非选择题options_seen可[]。
- reasoning_steps常3-8步，key_points/pitfalls各1-5条；多题/截断/信息不足时answer可[]且status=needs_confirmation。
        """.trimIndent()
    }
}

data class FollowUpAnswer(
    val content: String,
    val usage: Usage = Usage()
)
