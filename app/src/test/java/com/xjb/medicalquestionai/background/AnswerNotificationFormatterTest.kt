package com.xjb.medicalquestionai.background

import com.xjb.medicalquestionai.data.AnalysisPreview
import com.xjb.medicalquestionai.data.AnalysisResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerNotificationFormatterTest {

    @Test
    fun formatsShortSingleAndMultipleChoiceAnswers() {
        val single = AnalysisResult(status = "answered", questionType = "single", answer = listOf("B"))
        assertEquals("B", AnswerNotificationFormatter.formatAnswerPreview(single))
        assertEquals("参考答案：B · 点击查看解析", AnswerNotificationFormatter.formatCompletedBody(single))

        val multiple = AnalysisResult(status = "answered", questionType = "multiple", answer = listOf("A", "C", "D"))
        assertEquals("A、C、D", AnswerNotificationFormatter.formatAnswerPreview(multiple))
        assertEquals("参考答案：A、C、D · 点击查看解析", AnswerNotificationFormatter.formatCompletedBody(multiple))
    }

    @Test
    fun marksNeedsConfirmationWhenPreviewingAnswer() {
        val uncertain = AnalysisResult(
            status = "needs_confirmation",
            questionType = "single",
            answer = listOf("B")
        )
        assertEquals("参考答案：B（待确认）· 点击查看解析", AnswerNotificationFormatter.formatCompletedBody(uncertain))
    }

    @Test
    fun fallsBackWhenAnswerIsMissingOutOfScopeOrTooLong() {
        assertEquals(
            AnswerNotificationFormatter.COMPLETED_FALLBACK,
            AnswerNotificationFormatter.formatCompletedBody(null)
        )
        assertEquals(
            AnswerNotificationFormatter.COMPLETED_FALLBACK,
            AnswerNotificationFormatter.formatCompletedBody(
                AnalysisResult(status = "answered", answer = emptyList(), answerText = "")
            )
        )
        assertEquals(
            AnswerNotificationFormatter.COMPLETED_FALLBACK,
            AnswerNotificationFormatter.formatCompletedBody(
                AnalysisResult(status = "out_of_scope", answerText = "只解答医学问题")
            )
        )
        val longText = "这是一段非常非常长的简答题标准答案内容，明显超过了通知预览的简短长度限制"
        assertNull(
            AnswerNotificationFormatter.formatAnswerPreview(
                AnalysisResult(status = "answered", questionType = "short", answerText = longText)
            )
        )
        assertEquals(
            AnswerNotificationFormatter.COMPLETED_FALLBACK,
            AnswerNotificationFormatter.formatCompletedBody(
                AnalysisResult(status = "answered", questionType = "short", answerText = longText)
            )
        )
    }

    @Test
    fun previewSnippetCleansMarkdownAndHidesInvalidOrSuppressedAnswers() {
        val markdownPreview = AnalysisPreview(
            status = "answered",
            answerText = "**左心室肥大**\n  伴有劳损"
        )
        assertEquals("左心室肥大 伴有劳损", AnswerNotificationFormatter.formatPreviewSnippet(markdownPreview))

        val invalidPreview = AnalysisPreview(
            status = "answered",
            answer = listOf("A"),
            answerInvalid = true
        )
        assertNull(AnswerNotificationFormatter.formatPreviewSnippet(invalidPreview))

        val suppressedPreview = AnalysisPreview(
            status = "answered",
            answer = listOf("A"),
            suppressAnswer = true
        )
        assertNull(AnswerNotificationFormatter.formatPreviewSnippet(suppressedPreview))
    }

    @Test
    fun formatsElapsedTimeAndProgressContent() {
        assertEquals("0 秒", AnswerNotificationFormatter.formatElapsedShort(-500))
        assertEquals("0 秒", AnswerNotificationFormatter.formatElapsedShort(999))
        assertEquals("12 秒", AnswerNotificationFormatter.formatElapsedShort(12_400))
        assertEquals("1 分 05 秒", AnswerNotificationFormatter.formatElapsedShort(65_000))

        assertEquals(
            "已用 12 秒 · 预览：B",
            AnswerNotificationFormatter.formatProgressContent(12_000, "B")
        )
        assertEquals(
            "已用 12 秒 · 点击返回查看进度",
            AnswerNotificationFormatter.formatProgressContent(12_000, null)
        )
    }

    @Test
    fun formatsFailureAndFollowUpContent() {
        assertEquals(
            AnswerNotificationFormatter.FAILURE_FALLBACK,
            AnswerNotificationFormatter.formatFailureContent("   ")
        )
        val longError = "网络请求失败：" + "超".repeat(80)
        val formattedError = AnswerNotificationFormatter.formatFailureContent(longError, maxLength = 20)
        assertTrue(formattedError.endsWith("…"))
        assertTrue(formattedError.length <= 21)

        assertEquals(
            AnswerNotificationFormatter.FOLLOW_UP_COMPLETED_FALLBACK,
            AnswerNotificationFormatter.formatFollowUpCompletedContent("")
        )
        assertEquals(
            "心电图表现为 ST 段抬高 · 点击查看",
            AnswerNotificationFormatter.formatFollowUpCompletedContent("**心电图表现为** ST 段抬高")
        )
    }

    @Test
    fun suppressesResultNotificationOnlyWhenViewingSameQuestionInForeground() {
        assertFalse(
            AnswerNotificationFormatter.shouldShowResultNotification(
                appInForeground = true,
                visibleResultQuestionId = "q-1",
                questionId = "q-1"
            )
        )
        assertTrue(
            AnswerNotificationFormatter.shouldShowResultNotification(
                appInForeground = true,
                visibleResultQuestionId = "q-2",
                questionId = "q-1"
            )
        )
        assertTrue(
            AnswerNotificationFormatter.shouldShowResultNotification(
                appInForeground = true,
                visibleResultQuestionId = null,
                questionId = "q-1"
            )
        )
        assertTrue(
            AnswerNotificationFormatter.shouldShowResultNotification(
                appInForeground = false,
                visibleResultQuestionId = "q-1",
                questionId = "q-1"
            )
        )
    }

    @Test
    fun notificationIdsDoNotCollideWithProgressId() {
        val ids = listOf("q-1", "q-2", "abc-123", "", "very-long-question-id-00001")
            .map { AnalysisNotifications.resultNotificationId(it) }
        assertTrue(ids.all { it != AnalysisNotifications.PROGRESS_NOTIFICATION_ID && it > 0 })
    }
}
