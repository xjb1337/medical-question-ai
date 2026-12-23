package com.xjb.medicalquestionai

import com.xjb.medicalquestionai.data.QuestionDraft

/** 离开解析页、进入后台、拍下一题和用户主动取消必须使用不同原因。 */
enum class StopReason {
    PAGE_EXIT,
    BACKGROUND,
    NEXT_QUESTION,
    USER
}

data class StopOutcome(
    val stopped: Boolean,
    val timedOut: Boolean = false,
    val ignored: Boolean = false,
    val message: String? = null
)

data class NextQuestionResult(
    val success: Boolean,
    val sessionId: String? = null,
    val message: String? = null
)

/**
 * 页面在一次退出事件中实际拥有的任务快照。
 * null 表示“当时没有这类任务”，不是“匹配任意任务”；旧事件不能取消后来启动的新任务。
 */
data class WorkIdentity(
    val analysisRequestId: String? = null,
    val followUpRequestId: String? = null
) {
    fun ownsAnalysis(currentRequestId: String?): Boolean =
        analysisRequestId != null && analysisRequestId == currentRequestId

    fun ownsFollowUp(currentRequestId: String?): Boolean =
        followUpRequestId != null && followUpRequestId == currentRequestId
}

internal fun QuestionDraft?.hasContent(): Boolean =
    this != null && (text.isNotBlank() || images.isNotEmpty())

/** 只允许保留一份既有草稿；已有暂存且当前草稿也有内容时必须显式提示。 */
internal fun canParkDraft(current: QuestionDraft?, parked: QuestionDraft?): Boolean =
    !current.hasContent() || !parked.hasContent()

/** 生命周期退出判定：切后台、锁屏、离开解析页或旋转都不自动停止，仅用户显式停止或「拍摄下一题」才停止。 */
enum class LifecycleStopEvent { DESTROY, STOP, OTHER }

object StopPolicy {
    @Suppress("UNUSED_PARAMETER")
    fun shouldStopOnLifecycle(event: LifecycleStopEvent, changingConfigurations: Boolean): Boolean =
        false

    fun matchesRequest(activeRequestId: String?, expectedRequestId: String?): Boolean =
        expectedRequestId == null || activeRequestId == expectedRequestId
}
