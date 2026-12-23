package com.xjb.medicalquestionai.background

import com.xjb.medicalquestionai.data.AnalysisPreview
import com.xjb.medicalquestionai.data.AnalysisResult
import com.xjb.medicalquestionai.toReadablePlainText

/**
 * Pure JVM formatting and suppression helpers for background analysis notifications and task banners.
 */
object AnswerNotificationFormatter {
    const val DEFAULT_ANSWER_MAX_LENGTH = 24
    const val DEFAULT_FOLLOW_UP_MAX_LENGTH = 36
    const val DEFAULT_ERROR_MAX_LENGTH = 60
    const val COMPLETED_FALLBACK = "解析已完成，点击查看"
    const val FOLLOW_UP_COMPLETED_FALLBACK = "追问已生成，点击查看"
    const val FAILURE_FALLBACK = "解析失败，点击查看详情"

    private val whitespaceRegex = Regex("\\s+")

    fun formatElapsedShort(elapsedMs: Long): String {
        val totalSeconds = (elapsedMs.coerceAtLeast(0L)) / 1_000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return if (minutes > 0L) {
            "${minutes} 分 ${seconds.toString().padStart(2, '0')} 秒"
        } else {
            "${seconds} 秒"
        }
    }

    /**
     * Extracts a compact reference answer string when short enough to preview safely.
     * Returns null when missing, out of scope, indeterminate, or exceeding [maxLength].
     */
    fun formatAnswerPreview(
        result: AnalysisResult?,
        maxLength: Int = DEFAULT_ANSWER_MAX_LENGTH
    ): String? {
        if (result == null || result.status == "out_of_scope") return null
        val raw = when {
            result.answer.any(String::isNotBlank) ->
                result.answer.filter(String::isNotBlank).joinToString("、")
            result.answerText.isNotBlank() ->
                result.answerText.toReadablePlainText()
            else -> return null
        }
        val compact = collapseWhitespace(raw)
        if (compact.isBlank() || compact == "未能确定答案") return null
        return compact.takeIf { it.length <= maxLength }
    }

    /**
     * Extracts a safe live preview snippet for in-progress notification or floating capsule.
     * Never exposes answers marked invalid or suppressed by semantic checks.
     */
    fun formatPreviewSnippet(
        preview: AnalysisPreview?,
        maxLength: Int = DEFAULT_ANSWER_MAX_LENGTH
    ): String? {
        if (preview == null || preview.answerInvalid || preview.suppressAnswer) return null
        if (preview.status == "out_of_scope") return null
        val raw = when {
            preview.answer.any(String::isNotBlank) ->
                preview.answer.filter(String::isNotBlank).joinToString("、")
            preview.answerText.isNotBlank() ->
                preview.answerText.toReadablePlainText()
            else -> return null
        }
        val compact = collapseWhitespace(raw)
        if (compact.isBlank() || compact == "未能确定答案") return null
        return if (compact.length <= maxLength) compact else compact.take(maxLength) + "…"
    }

    fun formatCompletedBody(
        result: AnalysisResult?,
        maxLength: Int = DEFAULT_ANSWER_MAX_LENGTH
    ): String {
        val preview = formatAnswerPreview(result, maxLength) ?: return COMPLETED_FALLBACK
        return if (result?.needsConfirmation == true) {
            "参考答案：$preview（待确认）· 点击查看解析"
        } else {
            "参考答案：$preview · 点击查看解析"
        }
    }

    fun formatProgressContent(
        elapsedMs: Long,
        answerSnippet: String? = null
    ): String {
        val elapsed = "已用 ${formatElapsedShort(elapsedMs)}"
        val snippet = answerSnippet?.let(::collapseWhitespace)?.takeIf(String::isNotBlank)
        return if (snippet != null) {
            "$elapsed · 预览：$snippet"
        } else {
            "$elapsed · 点击返回查看进度"
        }
    }

    fun formatFollowUpProgressContent(
        elapsedMs: Long,
        contentPreview: String? = null
    ): String {
        val elapsed = "已用 ${formatElapsedShort(elapsedMs)}"
        val snippet = contentPreview?.let(::truncateText)?.takeIf(String::isNotBlank)
        return if (snippet != null) {
            "$elapsed · $snippet"
        } else {
            "$elapsed · 正在生成回复"
        }
    }

    fun formatFollowUpCompletedContent(
        content: String?,
        maxLength: Int = DEFAULT_FOLLOW_UP_MAX_LENGTH
    ): String {
        val cleaned = content
            ?.toReadablePlainText()
            ?.let(::collapseWhitespace)
            ?.takeIf(String::isNotBlank)
            ?: return FOLLOW_UP_COMPLETED_FALLBACK
        val snippet = if (cleaned.length <= maxLength) {
            cleaned
        } else {
            cleaned.take(maxLength).trimEnd() + "…"
        }
        return "$snippet · 点击查看"
    }

    fun formatFailureContent(
        errorMessage: String?,
        maxLength: Int = DEFAULT_ERROR_MAX_LENGTH
    ): String {
        val cleaned = errorMessage
            ?.let(::collapseWhitespace)
            ?.takeIf(String::isNotBlank)
            ?: return FAILURE_FALLBACK
        return if (cleaned.length <= maxLength) {
            cleaned
        } else {
            cleaned.take(maxLength).trimEnd() + "…"
        }
    }

    fun truncateText(text: String, maxLength: Int = DEFAULT_ANSWER_MAX_LENGTH): String {
        val compact = collapseWhitespace(text)
        return if (compact.length <= maxLength) compact else compact.take(maxLength).trimEnd() + "…"
    }

    /**
     * Suppresses completion/failure notifications only when the app is in the foreground
     * AND the user is currently viewing the exact same question.
     */
    fun shouldShowResultNotification(
        appInForeground: Boolean,
        visibleResultQuestionId: String?,
        questionId: String
    ): Boolean = !(appInForeground && visibleResultQuestionId == questionId)

    private fun collapseWhitespace(text: String): String =
        text.trim().replace(whitespaceRegex, " ")
}
