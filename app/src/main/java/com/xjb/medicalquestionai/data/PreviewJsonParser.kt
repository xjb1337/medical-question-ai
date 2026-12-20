package com.xjb.medicalquestionai.data

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

data class AnalysisPreview(
    val status: String = "",
    val questionType: String = "unknown",
    val recognizedQuestion: String = "",
    val questionCount: Int? = null,
    val pageComplete: Boolean? = null,
    val optionsSeen: List<SeenOption> = emptyList(),
    val answer: List<String> = emptyList(),
    val answerText: String = "",
    val confidence: String = "",
    val warnings: List<String> = emptyList(),
    val statusFieldPresent: Boolean = true,
    val questionTypeFieldPresent: Boolean = true,
    val warningsFieldPresent: Boolean = true,
    val warningsFieldValid: Boolean = true,
    val rootClosed: Boolean = false,
    val semanticIssue: String? = null,
    val selectedType: QuestionType = QuestionType.AUTO,
    /** 已经确定语义非法（题型/答案/选项冲突）；此类预览不能展示为确定答案。 */
    val answerInvalid: Boolean = false,
    /** 语义非法到必须隐藏答案；选项原文缺失时只降级，仍保留答案供用户核对。 */
    val suppressAnswer: Boolean = false
) {
    val hasUsefulContent: Boolean
        get() = recognizedQuestion.isNotBlank() ||
            optionsSeen.isNotEmpty() ||
            answer.any(String::isNotBlank) ||
            answerText.isNotBlank()

    /**
     * 预览必须等 status、question_type、answer/answer_text、warnings 都完整到达，
     * 并且通过与最终解析相同的语义校验。缺字段、字段类型错误、题型冲突、
     * 单选多答案、填空/简答无 answer_text 或 needs_confirmation/out_of_scope
     * 都不能提前伪装成确定答案。
     */
    val isComplete: Boolean
        get() = statusFieldPresent &&
            (questionTypeFieldPresent || selectedType != QuestionType.AUTO) &&
            warningsFieldPresent &&
            warningsFieldValid &&
            rootClosed &&
            semanticIssue == null &&
            status == "answered" &&
            (answer.any(String::isNotBlank) || answerText.isNotBlank())

    fun toResult(): AnalysisResult = AnalysisResult(
        // 已知非法（题型/单选多答案/选项冲突等）时不能进入确定答案卡；
        // 保留题干用于核对，但状态降级为待确认并隐藏无效答案。
        status = if (answerInvalid) "needs_confirmation" else status,
        questionType = questionType,
        recognizedQuestion = recognizedQuestion,
        questionCount = questionCount,
        pageComplete = pageComplete,
        optionsSeen = optionsSeen,
        answer = if (suppressAnswer) emptyList() else answer,
        answerText = if (suppressAnswer) "" else answerText,
        confidence = confidence.ifBlank { "medium" },
        warnings = if (answerInvalid && semanticIssue != null && semanticIssue !in warnings) {
            warnings + semanticIssue
        } else {
            warnings
        }
    )
}

/**
 * 从流式累积的 JSON 文本中提取“已经完整写完”的顶层字段。
 * 不要求整个 JSON 合法，也不依赖字段顺序；用于答案先到先显示。
 */
class PreviewJsonParser {
    fun feed(
        accumulatedText: String,
        selectedType: QuestionType = QuestionType.AUTO,
        imageCount: Int = 0
    ): AnalysisPreview? {
        val strippedText = ThinkTagSplitter.stripThinkBlocks(accumulatedText)
        val fields = scanCompletedTopLevelFieldsStripped(strippedText)
        if (fields.isEmpty()) return null
        val rootStart = strippedText.indexOf('{')
        val rootClosed = rootStart >= 0 && findCompositeEnd(strippedText, rootStart) >= 0
        val status = fields.stringValue("status")
        val type = fields.stringValue("question_type").ifBlank { "unknown" }
        val question = fields.stringValue("recognized_question")
        val answer = fields.arrayValue("answer")
        val answerText = fields.stringValue("answer_text")
        val confidence = fields.stringValue("confidence")
        val warnings = fields.arrayValue("warnings")
        val optionAnalysisOptions = fields.optionAnalysisOptions()
        val optionsSeen = AnswerSemantics.SeenOptions.from(
            if (fields.containsKey("options_seen")) fields["options_seen"] else null
        )
        val pageCompleteness = AnswerSemantics.PageCompleteness.from(
            questionCountPresent = fields.containsKey("question_count"),
            questionCountRaw = fields.valueOrNull("question_count"),
            pageCompletePresent = fields.containsKey("page_complete"),
            pageCompleteRaw = fields.valueOrNull("page_complete")
        )
        val imageObservations = AnswerSemantics.ImageObservationEvidence.from(
            raw = fields["image_observations"],
            fieldPresent = fields.containsKey("image_observations")
        )
        val warningsFieldPresent = fields.containsKey("warnings")
        val warningsFieldValid = fields["warnings"]?.let { raw ->
            runCatching { JSONArray(raw) }.isSuccess
        } ?: false
        val evaluation = AnswerSemantics.evaluate(
            status = status,
            questionType = type,
            answer = answer,
            answerText = answerText,
            warningsFieldPresent = warningsFieldPresent,
            warningsFieldValid = warningsFieldValid,
            selectedType = selectedType,
            optionAnalysisOptions = optionAnalysisOptions,
            optionsSeen = optionsSeen,
            requireChoiceEvidence = rootClosed,
            pageCompleteness = pageCompleteness,
            imageObservationEvidence = imageObservations,
            expectedImageCount = imageCount,
            requireCompletenessEvidence = rootClosed
        )
        val preview = AnalysisPreview(
            status = status,
            questionType = evaluation.normalizedType,
            recognizedQuestion = question,
            questionCount = evaluation.questionCount,
            pageComplete = evaluation.pageComplete,
            optionsSeen = optionsSeen.values,
            answer = evaluation.normalizedAnswer,
            answerText = answerText,
            confidence = confidence,
            warnings = warnings,
            statusFieldPresent = fields.containsKey("status"),
            questionTypeFieldPresent = fields.containsKey("question_type"),
            warningsFieldPresent = warningsFieldPresent,
            warningsFieldValid = warningsFieldValid,
            rootClosed = rootClosed,
            semanticIssue = evaluation.previewIssue,
            selectedType = selectedType,
            answerInvalid = evaluation.isAnswerInvalid,
            suppressAnswer = evaluation.suppressesAnswer
        )
        // 运行中先展示“预览”，完整性与语义问题由 isComplete/semanticIssue 标记；
        // 不能等到根对象闭合才显示答案，否则答案卡会永远停在占位状态。
        return preview.takeIf { it.hasUsefulContent }
    }

    /**
     * 扫描顶层对象，返回 key -> 已完成值的原始 JSON 文本。
     * 字符串/对象/数组未闭合时停止，避免把半个值解析成错误结果。
     */
    fun scanCompletedTopLevelFields(text: String): Map<String, String> =
        scanCompletedTopLevelFieldsStripped(ThinkTagSplitter.stripThinkBlocks(text))

    private fun scanCompletedTopLevelFieldsStripped(source: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val start = source.indexOf('{')
        if (start < 0) return result
        var index = start + 1
        while (index < source.length) {
            index = skipWhitespaceAndCommas(source, index)
            if (index >= source.length || source[index] == '}') break
            if (source[index] != '"') break
            val keyEnd = findStringEnd(source, index)
            if (keyEnd < 0) break
            val key = decodeJsonString(source.substring(index, keyEnd + 1)) ?: break
            index = skipWhitespace(source, keyEnd + 1)
            if (index >= source.length || source[index] != ':') break
            index = skipWhitespace(source, index + 1)
            val valueEnd = findValueEnd(source, index)
            if (valueEnd < 0) break
            result[key] = source.substring(index, valueEnd + 1).trim()
            index = valueEnd + 1
        }
        return result
    }

    private fun skipWhitespace(text: String, start: Int): Int {
        var i = start
        while (i < text.length && text[i].isWhitespace()) i++
        return i
    }

    private fun skipWhitespaceAndCommas(text: String, start: Int): Int {
        var i = start
        while (i < text.length && (text[i].isWhitespace() || text[i] == ',')) i++
        return i
    }

    /** 返回结束引号的下标；未闭合返回 -1。 */
    private fun findStringEnd(text: String, startQuote: Int): Int {
        var escaped = false
        var i = startQuote + 1
        while (i < text.length) {
            val c = text[i]
            if (escaped) {
                escaped = false
            } else if (c == '\\') {
                escaped = true
            } else if (c == '"') {
                return i
            }
            i++
        }
        return -1
    }

    /** 返回顶层值的最后一个字符下标；未闭合返回 -1。 */
    private fun findValueEnd(text: String, start: Int): Int {
        if (start >= text.length) return -1
        return when (text[start]) {
            '"' -> findStringEnd(text, start)
            '{', '[' -> findCompositeEnd(text, start)
            else -> {
                var i = start
                while (i < text.length && text[i] != ',' && text[i] != '}' && !text[i].isWhitespace()) i++
                if (i == start) {
                    -1
                } else if (i >= text.length) {
                    val token = text.substring(start, i)
                    val isCompleteLiteral = token == "true" || token == "false" || token == "null" ||
                        token.toDoubleOrNull() != null
                    if (isCompleteLiteral) i - 1 else -1
                } else {
                    i - 1
                }
            }
        }
    }

    private fun findCompositeEnd(text: String, start: Int): Int {
        var depth = 0
        var inString = false
        var escaped = false
        var i = start
        while (i < text.length) {
            val c = text[i]
            if (inString) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inString = false
            } else {
                when (c) {
                    '"' -> inString = true
                    '{', '[' -> depth++
                    '}', ']' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
            i++
        }
        return -1
    }

    private fun decodeJsonString(raw: String): String? {
        return runCatching {
            JSONTokener(raw).nextValue() as? String
        }.getOrNull()
    }

    private fun Map<String, String>.stringValue(key: String): String {
        val raw = this[key] ?: return ""
        return runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull().orEmpty()
    }

    private fun Map<String, String>.valueOrNull(key: String): Any? {
        val raw = this[key] ?: return null
        return runCatching { JSONTokener(raw).nextValue() }.getOrNull()
    }

    private fun Map<String, String>.optionAnalysisOptions(): List<String> {
        val raw = this["option_analysis"] ?: return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val letter = item.opt("option") as? String
            if (letter.isNullOrBlank()) null else letter.trim()
        }
    }

    private fun Map<String, String>.arrayValue(key: String): List<String> {
        val raw = this[key] ?: return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            array.opt(index).let { value ->
                when (value) {
                    is String -> value.trim().takeIf(String::isNotBlank)
                    is Number -> value.toString()
                    is JSONObject -> ((value.opt("value") as? String)?.takeIf(String::isNotBlank)
                        ?: (value.opt("option") as? String)?.takeIf(String::isNotBlank))
                    else -> null
                }
            }
        }
    }
}
