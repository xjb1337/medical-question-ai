package com.xjb.medicalquestionai.background

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.room.withTransaction
import com.xjb.medicalquestionai.AnalysisStage
import com.xjb.medicalquestionai.AnalysisStageStatus
import com.xjb.medicalquestionai.AnalysisTaskState
import com.xjb.medicalquestionai.AnalysisTaskStatus
import com.xjb.medicalquestionai.FollowUpStreamState
import com.xjb.medicalquestionai.StopOutcome
import com.xjb.medicalquestionai.StopPolicy
import com.xjb.medicalquestionai.StopReason
import com.xjb.medicalquestionai.TaskBannerKind
import com.xjb.medicalquestionai.TaskBannerState
import com.xjb.medicalquestionai.WorkIdentity
import com.xjb.medicalquestionai.data.AnalysisEvent
import com.xjb.medicalquestionai.data.AnalysisPreview
import com.xjb.medicalquestionai.data.AnswerMode
import com.xjb.medicalquestionai.data.ApiException
import com.xjb.medicalquestionai.data.AppDatabase
import com.xjb.medicalquestionai.data.AppSettings
import com.xjb.medicalquestionai.data.ChatStreamEvent
import com.xjb.medicalquestionai.data.DeepSeekClient
import com.xjb.medicalquestionai.data.DraftImage
import com.xjb.medicalquestionai.data.FollowUp
import com.xjb.medicalquestionai.data.FollowUpRepository
import com.xjb.medicalquestionai.data.ImageStore
import com.xjb.medicalquestionai.data.ModelCapability
import com.xjb.medicalquestionai.data.ModelCatalog
import com.xjb.medicalquestionai.data.ProviderCatalog
import com.xjb.medicalquestionai.data.Question
import com.xjb.medicalquestionai.data.QuestionAnalyzer
import com.xjb.medicalquestionai.data.QuestionDraft
import com.xjb.medicalquestionai.data.QuestionRepository
import com.xjb.medicalquestionai.data.QuestionType
import com.xjb.medicalquestionai.data.ReasoningProtocol
import com.xjb.medicalquestionai.data.SecureKeyStore
import com.xjb.medicalquestionai.data.ServiceProfile
import com.xjb.medicalquestionai.data.SettingsRepository
import com.xjb.medicalquestionai.data.Usage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Application-scoped runtime owning active analysis, retry, and follow-up coroutines,
 * shared network/repository instances, foreground service lifecycle, notifications, and task banner state.
 */
class AnalysisRuntime(
    private val application: Application,
    internal val database: AppDatabase
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    internal val repository = QuestionRepository(database.questionDao())
    internal val followUpRepository = FollowUpRepository(database.followUpDao())
    internal val imageStore = ImageStore(application)
    internal val keyStore = SecureKeyStore(application)
    internal val settingsRepository = SettingsRepository(application, keyStore)
    internal val client = DeepSeekClient()
    internal val analyzer = QuestionAnalyzer(client, imageStore)

    val settings: StateFlow<AppSettings> = settingsRepository.settings

    private val _isAnalyzing = MutableStateFlow(false)
    val isAnalyzing: StateFlow<Boolean> = _isAnalyzing.asStateFlow()

    private val _isCancelling = MutableStateFlow(false)
    val isCancelling: StateFlow<Boolean> = _isCancelling.asStateFlow()

    private val _analysisError = MutableStateFlow<String?>(null)
    val analysisError: StateFlow<String?> = _analysisError.asStateFlow()

    private val _analysisTask = MutableStateFlow<AnalysisTaskState?>(null)
    val analysisTask: StateFlow<AnalysisTaskState?> = _analysisTask.asStateFlow()

    private val _analysisElapsedMs = MutableStateFlow(0L)
    val analysisElapsedMs: StateFlow<Long> = _analysisElapsedMs.asStateFlow()

    private val _retryingIds = MutableStateFlow<Set<String>>(emptySet())
    val retryingIds: StateFlow<Set<String>> = _retryingIds.asStateFlow()

    private val _questionInputEdits = MutableStateFlow<Set<String>>(emptySet())
    val questionInputEdits: StateFlow<Set<String>> = _questionInputEdits.asStateFlow()

    private val _isClearingHistory = MutableStateFlow(false)
    val isClearingHistory: StateFlow<Boolean> = _isClearingHistory.asStateFlow()
    private val deletingQuestionIds = ConcurrentHashMap.newKeySet<String>()

    private val _followUpStreams = MutableStateFlow<Map<String, FollowUpStreamState>>(emptyMap())
    val followUpStreams: StateFlow<Map<String, FollowUpStreamState>> = _followUpStreams.asStateFlow()

    val followUpSendingIds: StateFlow<Set<String>> = _followUpStreams
        .map { streams -> streams.filterValues { it.sending }.keys }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val _followUpError = MutableStateFlow<String?>(null)
    val followUpError: StateFlow<String?> = _followUpError.asStateFlow()

    private val _taskBanner = MutableStateFlow<TaskBannerState?>(null)
    val taskBanner: StateFlow<TaskBannerState?> = _taskBanner.asStateFlow()

    private val _appInForeground = MutableStateFlow(false)
    private val _visibleResultQuestionId = MutableStateFlow<String?>(null)

    private val followUpJobs = ConcurrentHashMap<String, Job>()
    private val followUpRequestIds = ConcurrentHashMap<String, String>()
    private val followUpTimedOutIds = ConcurrentHashMap.newKeySet<String>()
    private val interruptedCleanupAttempted = AtomicBoolean(false)

    @Volatile
    private var analysisJob: Job? = null
    private var elapsedJob: Job? = null

    @Volatile
    private var activeRequestId: String? = null

    @Volatile
    private var activeQuestionId: String? = null

    @Volatile
    private var pendingStopReason: StopReason? = null

    @Volatile
    private var analysisTimedOutByService = false

    @Volatile
    private var lastStopSaveFailure: String? = null

    @Volatile
    private var foregroundServiceRequested = false

    @Volatile
    private var lastNotificationUpdateAt = 0L

    @Volatile
    private var lastNotifiedSnippet: String? = null

    val hasActiveWork: Boolean
        get() = _isAnalyzing.value ||
            _retryingIds.value.isNotEmpty() ||
            followUpJobs.values.any { it.isActive }

    init {
        // 仅在进程冷启动且运行时没有活跃任务时，把数据库遗留的 analyzing/receiving/validating 标为 interrupted。
        // Activity/ViewModel 重建复用同一个 AnalysisRuntime，不会误标正在进行的任务。
        if (interruptedCleanupAttempted.compareAndSet(false, true)) {
            scope.launch {
                if (hasActiveWork || activeRequestId != null) return@launch
                try {
                    repository.markInterrupted()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "markInterrupted failed", e)
                }
            }
        }
        scope.launch(Dispatchers.IO) {
            combine(_appInForeground, settings) { inForeground, config ->
                Triple(inForeground, config.baseUrl.trim(), config.activeProfile.id)
            }
                .distinctUntilChanged()
                .collect { (inForeground, baseUrl, profileId) ->
                    if (inForeground &&
                        baseUrl.isNotBlank() &&
                        !settingsRepository.apiKey(profileId).isNullOrBlank()
                    ) {
                        client.prewarm(baseUrl)
                    }
                }
        }
    }

    fun setAppInForeground(inForeground: Boolean) {
        _appInForeground.value = inForeground
        if (inForeground) {
            val visibleId = _visibleResultQuestionId.value
            if (visibleId != null) {
                clearTerminalBannerForQuestion(visibleId)
                AnalysisNotifications.cancelResultNotification(application, visibleId)
            }
        }
    }

    fun setVisibleResultQuestionId(questionId: String?) {
        _visibleResultQuestionId.value = questionId
        if (questionId != null) {
            clearTerminalBannerForQuestion(questionId)
            AnalysisNotifications.cancelResultNotification(application, questionId)
        }
    }

    fun dismissTaskBanner() {
        _taskBanner.update { current ->
            if (current?.isActive == true) current else null
        }
    }

    fun stopTaskBanner() {
        val banner = _taskBanner.value ?: return
        if (!banner.isActive) {
            _taskBanner.value = null
            return
        }
        when (banner.kind) {
            TaskBannerKind.ANALYZING -> {
                if (StopPolicy.matchesRequest(activeRequestId, banner.requestId)) {
                    cancelAnalysis()
                }
            }
            TaskBannerKind.FOLLOW_UP -> {
                if (StopPolicy.matchesRequest(followUpRequestIds[banner.questionId], banner.requestId)) {
                    cancelFollowUp(banner.questionId)
                }
            }
            else -> Unit
        }
    }

    fun consumeAnalysisError() {
        _analysisError.value = null
    }

    fun setAnalysisError(message: String?) {
        _analysisError.value = message
    }

    fun consumeFollowUpError() {
        _followUpError.value = null
    }

    internal fun onForegroundServiceDestroyed() {
        foregroundServiceRequested = false
    }

    internal fun buildActiveNotificationState(): ActiveNotificationState? {
        val currentActiveQuestionId = activeQuestionId
        val currentActiveRequestId = activeRequestId
        if (_isAnalyzing.value && currentActiveQuestionId != null && currentActiveRequestId != null) {
            val task = _analysisTask.value
            val title = if (_isCancelling.value) {
                "正在停止解析…"
            } else {
                val statusLabel = task?.status?.label
                if (statusLabel.isNullOrBlank()) "正在解析题目" else "正在解析题目 · $statusLabel"
            }
            val snippet = AnswerNotificationFormatter.formatPreviewSnippet(task?.preview)
            val content = if (_isCancelling.value) {
                "正在安全停止当前请求"
            } else {
                AnswerNotificationFormatter.formatProgressContent(_analysisElapsedMs.value, snippet)
            }
            return ActiveNotificationState(
                questionId = currentActiveQuestionId,
                requestId = currentActiveRequestId,
                title = title,
                content = content,
                isCancelling = _isCancelling.value
            )
        }
        val activeFollowUp = _followUpStreams.value.values.firstOrNull { it.sending } ?: return null
        val elapsed = (SystemClock.elapsedRealtime() - activeFollowUp.startedAtElapsedRealtime)
            .coerceAtLeast(0L)
        return ActiveNotificationState(
            questionId = activeFollowUp.questionId,
            requestId = activeFollowUp.requestId,
            title = "正在生成追问",
            content = AnswerNotificationFormatter.formatFollowUpProgressContent(
                elapsedMs = elapsed,
                contentPreview = activeFollowUp.content.takeIf { it.isNotBlank() }
            ),
            isCancelling = false
        )
    }

    internal fun stopFromNotification(questionId: String?, requestId: String?) {
        val activeReq = activeRequestId
        val activeQ = activeQuestionId
        if (activeReq != null &&
            StopPolicy.matchesRequest(activeReq, requestId) &&
            (questionId == null || questionId == activeQ)
        ) {
            cancelAnalysis()
            return
        }
        if (!questionId.isNullOrBlank()) {
            val followUpReq = followUpRequestIds[questionId]
            if (followUpReq != null && StopPolicy.matchesRequest(followUpReq, requestId)) {
                cancelFollowUp(questionId)
                return
            }
        }
        if (questionId.isNullOrBlank() && requestId.isNullOrBlank()) {
            if (_isAnalyzing.value) cancelAnalysis()
            followUpJobs.values.toList().forEach { it.cancel() }
        }
    }

    internal fun onForegroundServiceTimeout() {
        foregroundServiceRequested = false
        if (_isAnalyzing.value && analysisJob?.isActive == true) {
            analysisTimedOutByService = true
            pendingStopReason = null
            _isCancelling.value = true
            analysisJob?.cancel()
        }
        followUpJobs.forEach { (qId, job) ->
            if (job.isActive) {
                followUpTimedOutIds.add(qId)
                job.cancel()
            }
        }
    }

    private fun isViewingQuestionInForeground(questionId: String): Boolean =
        !AnswerNotificationFormatter.shouldShowResultNotification(
            appInForeground = _appInForeground.value,
            visibleResultQuestionId = _visibleResultQuestionId.value,
            questionId = questionId
        )

    private fun clearTerminalBannerForQuestion(questionId: String) {
        _taskBanner.update { banner ->
            if (banner != null && !banner.isActive && banner.questionId == questionId) null else banner
        }
    }

    private fun clearBannerForRequest(requestId: String) {
        _taskBanner.update { banner ->
            if (banner != null && banner.requestId == requestId) null else banner
        }
    }

    private fun syncForegroundService(forceNotificationUpdate: Boolean = false) {
        val shouldRun = hasActiveWork
        if (shouldRun) {
            if (!foregroundServiceRequested) {
                val started = AnalysisForegroundService.start(application)
                foregroundServiceRequested = started
                lastNotificationUpdateAt = SystemClock.elapsedRealtime()
                lastNotifiedSnippet = AnswerNotificationFormatter.formatPreviewSnippet(_analysisTask.value?.preview)
            } else if (forceNotificationUpdate) {
                updateProgressNotificationIfRunning(force = true)
            }
            ensureElapsedTickerRunning()
        } else {
            stopElapsedTicker()
            if (foregroundServiceRequested) {
                foregroundServiceRequested = false
                AnalysisForegroundService.stop(application)
            } else {
                AnalysisNotifications.cancelProgressNotification(application)
            }
        }
    }

    private fun updateProgressNotificationIfRunning(force: Boolean = false) {
        if (!hasActiveWork) return
        val state = buildActiveNotificationState() ?: return
        val now = SystemClock.elapsedRealtime()
        val currentSnippet = AnswerNotificationFormatter.formatPreviewSnippet(_analysisTask.value?.preview)
        val firstSnippetArrived = lastNotifiedSnippet == null && currentSnippet != null
        if (!force && !firstSnippetArrived && now - lastNotificationUpdateAt < NOTIFICATION_UPDATE_INTERVAL_MS) {
            return
        }
        lastNotificationUpdateAt = now
        lastNotifiedSnippet = currentSnippet
        if (foregroundServiceRequested) {
            AnalysisNotifications.updateProgress(application, state)
        }
    }

    private fun ensureElapsedTickerRunning() {
        if (elapsedJob?.isActive == true) return
        elapsedJob = scope.launch {
            while (hasActiveWork) {
                val task = _analysisTask.value
                if (_isAnalyzing.value && task != null && task.isActive && task.startedAtElapsedRealtime > 0L) {
                    _analysisElapsedMs.value = (SystemClock.elapsedRealtime() - task.startedAtElapsedRealtime)
                        .coerceAtLeast(0L)
                }
                updateProgressNotificationIfRunning(force = true)
                delay(1_000L)
            }
            elapsedJob = null
        }
    }

    private fun stopElapsedTicker() {
        elapsedJob?.cancel()
        elapsedJob = null
    }

    suspend fun stopQuestionWork(
        questionId: String,
        reason: StopReason,
        identity: WorkIdentity = WorkIdentity(),
        timeoutMs: Long = STOP_TIMEOUT_MS
    ): StopOutcome {
        val activeAnalysis = if (activeQuestionId == questionId) analysisJob else null
        val activeFollowUp = followUpJobs[questionId]
        val ownsAnalysis = identity.ownsAnalysis(activeRequestId) && activeAnalysis != null
        val ownsFollowUp = identity.ownsFollowUp(followUpRequestIds[questionId]) && activeFollowUp != null
        if (!ownsAnalysis && !ownsFollowUp) {
            val hasOtherWork = activeAnalysis?.isActive == true || activeFollowUp?.isActive == true
            return StopOutcome(true, ignored = hasOtherWork)
        }
        lastStopSaveFailure = null
        if (ownsAnalysis && activeAnalysis?.isActive == true) {
            if (pendingStopReason == null) pendingStopReason = reason
            _isCancelling.value = true
            activeAnalysis.cancel()
        }
        if (ownsFollowUp && activeFollowUp?.isActive == true) {
            activeFollowUp.cancel()
        }
        val finished = withTimeoutOrNull(timeoutMs) {
            if (ownsAnalysis) activeAnalysis?.join()
            if (ownsFollowUp) activeFollowUp?.join()
            true
        } ?: false
        if (!finished) {
            return StopOutcome(
                stopped = false,
                timedOut = true,
                message = "旧任务仍在停止，请重试"
            )
        }
        lastStopSaveFailure?.let { failure ->
            return StopOutcome(
                stopped = false,
                message = "解析已停止，但未完成状态保存失败：$failure。请检查存储空间后重试"
            )
        }
        if (!_isAnalyzing.value && activeQuestionId == null) {
            pendingStopReason = null
            _isCancelling.value = false
        }
        return StopOutcome(true)
    }


    fun startAnalysis(
        snapshot: QuestionDraft,
        isImporting: Boolean,
        hasImageEditsInFlight: Boolean,
        onDraftAccepted: () -> Unit,
        onNavigate: (String) -> Unit
    ) {
        val clickedAt = SystemClock.elapsedRealtime()
        if (_isClearingHistory.value) {
            _analysisError.value = "正在清空历史，请稍候再解析"
            return
        }
        if (_isAnalyzing.value || _retryingIds.value.isNotEmpty()) {
            _analysisError.value = "已有解析任务正在进行，请先取消或等待完成"
            return
        }
        if (isImporting || hasImageEditsInFlight) {
            _analysisError.value = "图片仍在处理中，请稍候再解析"
            return
        }
        if (snapshot.text.isBlank() && snapshot.images.isEmpty()) {
            _analysisError.value = "请先输入题干或添加题目图片"
            return
        }
        val currentSettings = settings.value
        val activeProfile = currentSettings.activeProfile
        if (snapshot.images.isNotEmpty()) {
            imageCapabilityError(currentSettings.model, currentSettings)?.let {
                _analysisError.value = it
                return
            }
        }
        val apiKey = settingsRepository.apiKey(activeProfile.id)
        if (apiKey.isNullOrBlank()) {
            _analysisError.value = "尚未配置 API 密钥，请先到设置中填写"
            return
        }
        val mode = currentSettings.answerMode
        val questionId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val question = Question(
            id = questionId,
            createdAt = now,
            questionType = snapshot.questionType.storageValue,
            source = when {
                snapshot.images.isEmpty() -> "text"
                snapshot.text.isBlank() -> snapshot.imageSource ?: "gallery"
                else -> "mixed"
            },
            questionText = snapshot.text,
            imagePaths = snapshot.images.map { it.path },
            status = "analyzing",
            result = null,
            model = currentSettings.model,
            baseUrl = currentSettings.baseUrl,
            errorMessage = null,
            isFavorite = false,
            isEphemeral = !currentSettings.saveHistory,
            mode = mode.storageValue,
            promptVersion = QuestionAnalyzer.PROMPT_VERSION,
            inputRevision = now,
            answerInputRevision = 0
        )
        _analysisError.value = null
        _isAnalyzing.value = true
        _isCancelling.value = false
        _analysisElapsedMs.value = 0L
        analysisTimedOutByService = false
        analysisJob = scope.launch {
            try {
                try {
                    repository.insert(question)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _analysisError.value = "无法创建解析任务：${e.message ?: "请重试"}"
                    return@launch
                }
                runCatching { onDraftAccepted() }
                    .onFailure { Log.w(TAG, "onDraftAccepted skipped", it) }
                runCatching { onNavigate(questionId) }
                    .onFailure { Log.w(TAG, "onNavigate skipped", it) }
                runAnalysis(question, mode, profile = activeProfile, clickedAt = clickedAt)
            } finally {
                if (activeRequestId == null) {
                    _isAnalyzing.value = false
                    _isCancelling.value = false
                    pendingStopReason = null
                    analysisTimedOutByService = false
                }
                syncForegroundService()
            }
        }
        syncForegroundService(forceNotificationUpdate = true)
    }

    private suspend fun runAnalysis(
        question: Question,
        mode: AnswerMode,
        previous: Question? = null,
        profile: ServiceProfile = settings.value.activeProfile,
        clickedAt: Long = SystemClock.elapsedRealtime()
    ): Boolean {
        val apiKey = settingsRepository.apiKey(profile.id)
        if (apiKey.isNullOrBlank()) {
            _analysisError.value = "当前服务「${profile.name}」尚未配置 API 密钥，请先到设置中填写"
            _isAnalyzing.value = false
            syncForegroundService()
            return false
        }
        val requestId = UUID.randomUUID().toString()
        activeRequestId = requestId
        activeQuestionId = question.id
        pendingStopReason = null
        analysisTimedOutByService = false
        var completedSuccessfully = false
        val startedAt = clickedAt
        val titles = stageTitles(mode)
        val requestModel = question.model.ifBlank { settings.value.model }
        val requestBaseUrl = question.baseUrl.ifBlank { settings.value.baseUrl }
        lastNotifiedSnippet = null
        updateTask(
            AnalysisTaskState(
                requestId = requestId,
                questionId = question.id,
                status = AnalysisTaskStatus.PREPARING,
                stages = titles.mapIndexed { index, title ->
                    AnalysisStage(title, if (index == 0) AnalysisStageStatus.RUNNING else AnalysisStageStatus.PENDING)
                },
                startedAtElapsedRealtime = startedAt,
                mode = mode
            )
        )
        _taskBanner.value = TaskBannerState(
            questionId = question.id,
            requestId = requestId,
            kind = TaskBannerKind.ANALYZING,
            title = "正在解析题目",
            detail = AnalysisTaskStatus.PREPARING.label,
            startedAtElapsedRealtime = startedAt,
            answerSnippet = null,
            isActive = true
        )
        syncForegroundService(forceNotificationUpdate = true)

        // 重答时必须保留旧结果和旧元数据，直到新结果真正完成；请求本身使用新的目标模型/地址/模式。
        var current = previous?.copy() ?: question.copy(
            status = "analyzing",
            model = requestModel,
            baseUrl = requestBaseUrl,
            mode = mode.storageValue,
            promptVersion = QuestionAnalyzer.PROMPT_VERSION,
            errorMessage = null,
            durationMs = 0
        )
        var lastCheckpointAt = 0L
        var latestCheckpoint = current.checkpoint
        suspend fun moveToDbStatus(status: String) {
            if (previous != null) return
            if (current.status == status) return
            current = current.copy(
                status = status,
                checkpoint = latestCheckpoint ?: current.checkpoint
            )
            runCatching { repository.updateAnalysisStatus(current.id, status) }
        }

        suspend fun persistFailure(message: String, durationMs: Long) {
            if (previous != null) {
                current = previous.copy()
                return
            }
            val checkpoint = latestCheckpoint ?: current.checkpoint
            current = current.copy(
                status = "failed",
                errorMessage = message,
                durationMs = durationMs,
                checkpoint = checkpoint
            )
            runCatching {
                repository.updateAnalysisFailure(
                    id = current.id,
                    status = "failed",
                    errorMessage = message,
                    durationMs = durationMs,
                    checkpointJson = checkpoint?.toJson()
                )
            }
        }

        fun publishAnalysisFailure(message: String) {
            if (isViewingQuestionInForeground(current.id)) {
                clearBannerForRequest(requestId)
            } else {
                val formatted = AnswerNotificationFormatter.formatFailureContent(message)
                _taskBanner.value = TaskBannerState(
                    questionId = current.id,
                    requestId = requestId,
                    kind = TaskBannerKind.FAILED,
                    title = "解析失败",
                    detail = formatted,
                    startedAtElapsedRealtime = startedAt,
                    answerSnippet = null,
                    isActive = false
                )
                AnalysisNotifications.notifyResult(
                    context = application,
                    questionId = current.id,
                    title = "解析失败",
                    content = formatted,
                    isError = true
                )
            }
        }

        fun publishAnalysisCompleted(savedQuestion: Question) {
            if (isViewingQuestionInForeground(savedQuestion.id)) {
                clearBannerForRequest(requestId)
            } else {
                val snippet = AnswerNotificationFormatter.formatAnswerPreview(savedQuestion.result)
                val body = AnswerNotificationFormatter.formatCompletedBody(savedQuestion.result)
                _taskBanner.value = TaskBannerState(
                    questionId = savedQuestion.id,
                    requestId = requestId,
                    kind = TaskBannerKind.COMPLETED,
                    title = "解析已完成",
                    detail = "点击查看解析",
                    startedAtElapsedRealtime = startedAt,
                    answerSnippet = snippet,
                    isActive = false
                )
                AnalysisNotifications.notifyResult(
                    context = application,
                    questionId = savedQuestion.id,
                    title = "解析已完成",
                    content = body,
                    isError = false
                )
            }
        }

        try {
            val draft = QuestionDraft(
                questionType = QuestionType.fromStorage(current.questionType),
                text = current.questionText,
                images = current.imagePaths.map { path ->
                    DraftImage(id = path, path = path, width = 0, height = 0, sizeBytes = 0)
                },
                privacyConfirmed = true
            )
            val isOfficial = ModelCatalog.isOfficialBaseUrl(requestBaseUrl)
            val knownDeepSeek = isOfficial && ModelCatalog.capability(requestModel) != ModelCapability.UNKNOWN
            val supportsImagesForRun = if (isOfficial) {
                ModelCatalog.supportsImages(requestModel, profile.supportsImages || settings.value.customModelSupportsImages)
            } else {
                profile.supportsImages
            }
            val streamingForRun = if (knownDeepSeek) true else profile.supportsStreaming
            val jsonModeForRun = if (knownDeepSeek) true else profile.supportsJsonMode
            val reasoningForRun = if (knownDeepSeek) {
                ReasoningProtocol.DEEPSEEK_THINKING
            } else if (isOfficial) {
                ReasoningProtocol.NONE
            } else {
                profile.reasoningProtocol
            }
            val streamUsageForRun = isOfficial || (ProviderCatalog.findPreset(profile.presetId)?.supportsStreamUsage ?: false)
            analyzer.analyzeStream(
                draft = draft,
                apiKey = apiKey,
                model = requestModel,
                baseUrl = requestBaseUrl,
                mode = mode,
                customModelSupportsImages = supportsImagesForRun,
                customModelStreaming = streamingForRun,
                clickedAtElapsedRealtime = clickedAt,
                supportsJsonMode = jsonModeForRun,
                reasoningProtocol = reasoningForRun,
                includeStreamUsage = streamUsageForRun,
                providerName = profile.name
            ).collect { event ->
                if (activeRequestId != requestId) return@collect
                when (event) {
                    is AnalysisEvent.WaitingForModel -> {
                        updateTaskStatus(AnalysisTaskStatus.WAITING, runningIndex = 2, titles = titles)
                        updateActiveAnalysisBanner(question.id, requestId, AnalysisTaskStatus.WAITING.label, startedAt)
                        updateProgressNotificationIfRunning(force = true)
                        moveToDbStatus("receiving")
                    }
                    is AnalysisEvent.Stage -> {
                        val mapped = when (event.index) {
                            0 -> AnalysisTaskStatus.PREPARING
                            1 -> AnalysisTaskStatus.UPLOADING
                            2 -> AnalysisTaskStatus.RECEIVING
                            else -> AnalysisTaskStatus.VALIDATING
                        }
                        updateTaskStages(mapped, event.index, titles)
                        updateActiveAnalysisBanner(question.id, requestId, mapped.label, startedAt)
                        updateProgressNotificationIfRunning(force = true)
                        moveToDbStatus(
                            when (event.index) {
                                0, 1 -> "analyzing"
                                2 -> "receiving"
                                else -> "validating"
                            }
                        )
                    }
                    is AnalysisEvent.Preview -> {
                        val hasPreviewContent = event.preview.answer.isNotEmpty() ||
                            event.preview.answerText.isNotBlank() ||
                            event.preview.recognizedQuestion.isNotBlank()
                        _analysisTask.update {
                            it?.copy(
                                preview = event.preview,
                                isThinking = if (hasPreviewContent) false else it.isThinking
                            )
                        }
                        val snippet = AnswerNotificationFormatter.formatPreviewSnippet(event.preview)
                        updateActiveAnalysisBanner(
                            questionId = question.id,
                            requestId = requestId,
                            detail = _analysisTask.value?.status?.label ?: AnalysisTaskStatus.RECEIVING.label,
                            startedAt = startedAt,
                            snippet = snippet
                        )
                        updateProgressNotificationIfRunning(force = false)
                        val checkpoint = event.preview.toResult()
                        val checkpointAt = SystemClock.elapsedRealtime()
                        val hasCheckpointContent = checkpoint.answer.isNotEmpty() ||
                            checkpoint.answerText.isNotBlank() ||
                            checkpoint.recognizedQuestion.isNotBlank() ||
                            checkpoint.optionsSeen.isNotEmpty()
                        if (hasCheckpointContent) {
                            latestCheckpoint = checkpoint
                            current = current.copy(checkpoint = checkpoint)
                        }
                        if (previous == null &&
                            hasCheckpointContent &&
                            checkpointAt - lastCheckpointAt >= CHECKPOINT_INTERVAL_MS
                        ) {
                            lastCheckpointAt = checkpointAt
                            try {
                                val json = withContext(Dispatchers.Default) { checkpoint.toJson() }
                                repository.updateCheckpoint(question.id, json)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w(TAG, "updateCheckpoint failed", e)
                            }
                        }
                    }
                    is AnalysisEvent.Reasoning -> {
                        if (_analysisTask.value?.isThinking != true) {
                            _analysisTask.update { currentTask -> currentTask?.copy(isThinking = true) }
                        }
                    }
                    is AnalysisEvent.Completed -> {
                        val completionAt = SystemClock.elapsedRealtime()
                        val duration = completionAt - clickedAt
                        val resultForSave = event.result.copy(
                            metrics = event.result.metrics?.copy(
                                saveStatus = "saving",
                                totalMs = 0
                            )
                        )
                        val base = previous ?: current
                        val completed = base.copy(
                            status = "completed",
                            result = resultForSave,
                            checkpoint = null,
                            errorMessage = null,
                            model = requestModel,
                            baseUrl = requestBaseUrl,
                            mode = mode.storageValue,
                            durationMs = duration,
                            promptVersion = QuestionAnalyzer.PROMPT_VERSION,
                            answerInputRevision = current.inputRevision,
                            answerRevision = maxOf(base.answerRevision, current.answerRevision) + 1
                        )
                        val saveStart = SystemClock.elapsedRealtime()
                        val provisional = completed.copy(
                            durationMs = saveStart - clickedAt,
                            result = completed.result?.copy(
                                metrics = completed.result.metrics?.copy(
                                    saveStatus = "saving",
                                    totalMs = saveStart - clickedAt,
                                    saveMs = null
                                )
                            )
                        )
                        val saveFailure = try {
                            withContext(NonCancellable) { repository.updateAnalysis(provisional) }
                            null
                        } catch (e: Exception) {
                            e
                        }
                        if (saveFailure != null) {
                            val message = "结果已生成，但保存到本地数据库失败：${saveFailure.message ?: "存储空间可能不足"}。请检查存储空间后重试。"
                            persistFailure(message, duration)
                            _analysisElapsedMs.value = duration
                            updateTaskStatus(
                                AnalysisTaskStatus.FAILED,
                                titles = titles,
                                error = message,
                                failedIndex = currentStageIndex()
                            )
                            _analysisError.value = message
                            _isAnalyzing.value = false
                            _isCancelling.value = false
                            pendingStopReason = null
                            analysisTimedOutByService = false
                            activeRequestId = null
                            activeQuestionId = null
                            publishAnalysisFailure(message)
                            syncForegroundService()
                        } else {
                            val firstSaveEnd = SystemClock.elapsedRealtime()
                            val baseMetrics = provisional.result?.metrics
                            val finalQuestion = provisional.copy(
                                durationMs = firstSaveEnd - clickedAt,
                                result = provisional.result?.copy(
                                    metrics = baseMetrics?.copy(
                                        saveStatus = "saved",
                                        saveMs = firstSaveEnd - saveStart,
                                        totalMs = firstSaveEnd - clickedAt
                                    )
                                )
                            )
                            val finalSaveFailure = try {
                                withContext(NonCancellable) { repository.updateAnalysis(finalQuestion) }
                                null
                            } catch (e: Exception) {
                                e
                            }
                            val savedQuestion = if (finalSaveFailure == null) {
                                finalQuestion
                            } else {
                                val failed = finalQuestion.copy(
                                    result = finalQuestion.result?.copy(
                                        metrics = baseMetrics?.copy(
                                            saveStatus = "failed",
                                            saveMs = firstSaveEnd - saveStart,
                                            totalMs = firstSaveEnd - clickedAt
                                        )
                                    )
                                )
                                runCatching { repository.updateAnalysis(failed) }
                                _analysisError.value =
                                    "答案已生成，但最终保存失败：${finalSaveFailure.message ?: "本地存储不可用"}。请检查存储空间后重试。"
                                failed
                            }
                            current = savedQuestion
                            if (previous != null) {
                                try {
                                    followUpRepository.deleteForQuestion(current.id)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    Log.w(TAG, "deleteForQuestion failed", e)
                                }
                            }
                            _analysisElapsedMs.value = current.durationMs
                            val saveFailed = savedQuestion.result?.metrics?.saveStatus == "failed"
                            if (saveFailed) {
                                val msg = _analysisError.value ?: "答案保存失败，请重试"
                                updateTaskStatus(
                                    AnalysisTaskStatus.FAILED,
                                    titles = titles,
                                    error = msg,
                                    failedIndex = currentStageIndex()
                                )
                                _isAnalyzing.value = false
                                _isCancelling.value = false
                                pendingStopReason = null
                                analysisTimedOutByService = false
                                activeRequestId = null
                                activeQuestionId = null
                                publishAnalysisFailure(msg)
                            } else {
                                updateTaskStatus(AnalysisTaskStatus.COMPLETED, titles = titles, allDone = true, preview = null)
                                completedSuccessfully = true
                                _isAnalyzing.value = false
                                _isCancelling.value = false
                                pendingStopReason = null
                                analysisTimedOutByService = false
                                activeRequestId = null
                                activeQuestionId = null
                                publishAnalysisCompleted(savedQuestion)
                            }
                            syncForegroundService()
                        }
                    }
                    is AnalysisEvent.Failed -> {
                        val duration = SystemClock.elapsedRealtime() - startedAt
                        persistFailure(event.message, duration)
                        _analysisElapsedMs.value = duration
                        updateTaskStatus(
                            AnalysisTaskStatus.FAILED,
                            titles = titles,
                            error = event.message,
                            failedIndex = currentStageIndex()
                        )
                        _analysisError.value = event.message
                        _isAnalyzing.value = false
                        _isCancelling.value = false
                        pendingStopReason = null
                        analysisTimedOutByService = false
                        activeRequestId = null
                        activeQuestionId = null
                        publishAnalysisFailure(event.message)
                        syncForegroundService()
                    }
                }
            }
        } catch (e: CancellationException) {
            if (activeRequestId == requestId) {
                val reason = pendingStopReason
                val timedOutByService = analysisTimedOutByService
                val cancelledByUser = reason == StopReason.USER
                val cancelledByExit = reason != null && !cancelledByUser
                val duration = SystemClock.elapsedRealtime() - startedAt
                val stopMessage = when {
                    timedOutByService -> "后台解析超时已中断，请回到原题重新解析。"
                    reason == StopReason.PAGE_EXIT -> "已离开页面，解析已停止。返回后不会自动继续，可重新解析。"
                    reason == StopReason.BACKGROUND -> "应用已进入后台，解析已停止。返回后可重新解析。"
                    reason == StopReason.NEXT_QUESTION -> "已停止旧题解析，准备拍摄下一题。"
                    cancelledByUser -> "已取消解析，可回到原题重新解析"
                    else -> "解析被中断，请重新解析"
                }
                val checkpoint = latestCheckpoint ?: _analysisTask.value?.preview
                    ?.takeIf { it.hasUsefulContent }
                    ?.toResult()
                    ?: current.checkpoint
                withContext(NonCancellable) {
                    if (previous == null) {
                        try {
                            repository.updateAnalysis(
                                current.copy(
                                    status = if (cancelledByUser || cancelledByExit) "cancelled" else "interrupted",
                                    errorMessage = stopMessage,
                                    durationMs = duration,
                                    checkpoint = checkpoint
                                )
                            )
                        } catch (saveError: Exception) {
                            lastStopSaveFailure = saveError.message ?: "本地存储不可用"
                        }
                    } else {
                        current = previous.copy()
                    }
                }
                updateTaskStatus(
                    if (cancelledByUser || cancelledByExit) AnalysisTaskStatus.CANCELLED else AnalysisTaskStatus.INTERRUPTED,
                    titles = titles,
                    error = when {
                        timedOutByService -> "后台超时，已中断"
                        reason == StopReason.PAGE_EXIT -> "已离开页面，已停止"
                        reason == StopReason.BACKGROUND -> "已进入后台，已停止"
                        reason == StopReason.NEXT_QUESTION -> "已停止旧题，准备下一题"
                        reason == StopReason.USER -> "已取消"
                        else -> "已中断"
                    },
                    failedIndex = currentStageIndex()
                )
                _analysisError.value = if (cancelledByUser || timedOutByService) stopMessage else null
                _isAnalyzing.value = false
                _isCancelling.value = false
                activeRequestId = null
                activeQuestionId = null
                pendingStopReason = null
                analysisTimedOutByService = false
                if (timedOutByService && !isViewingQuestionInForeground(current.id)) {
                    _taskBanner.value = TaskBannerState(
                        questionId = current.id,
                        requestId = requestId,
                        kind = TaskBannerKind.CANCELLED,
                        title = "解析已中断",
                        detail = "后台解析超时，点击返回原题重试",
                        startedAtElapsedRealtime = startedAt,
                        answerSnippet = null,
                        isActive = false
                    )
                    AnalysisNotifications.notifyResult(
                        context = application,
                        questionId = current.id,
                        title = "解析已中断",
                        content = "后台解析超时已中断，点击返回原题重试",
                        isError = true
                    )
                } else {
                    clearBannerForRequest(requestId)
                }
                syncForegroundService()
            }
            throw e
        } catch (e: Exception) {
            if (activeRequestId == requestId) {
                val message = e.message ?: "分析失败，请稍后重试"
                val duration = SystemClock.elapsedRealtime() - startedAt
                withContext(NonCancellable) {
                    persistFailure(message, duration)
                }
                updateTaskStatus(AnalysisTaskStatus.FAILED, titles = titles, error = message, failedIndex = currentStageIndex())
                _analysisError.value = message
                _isAnalyzing.value = false
                _isCancelling.value = false
                activeRequestId = null
                activeQuestionId = null
                pendingStopReason = null
                analysisTimedOutByService = false
                publishAnalysisFailure(message)
                syncForegroundService()
            }
        }
        return completedSuccessfully
    }

    fun cancelAnalysis() {
        if (!_isAnalyzing.value) return
        if (pendingStopReason == null) pendingStopReason = StopReason.USER
        _isCancelling.value = true
        updateProgressNotificationIfRunning(force = true)
        analysisJob?.cancel()
    }

    fun retryAnalysis(
        id: String,
        overrideMode: AnswerMode? = null,
        overrideProfileId: String? = null,
        overrideModel: String? = null,
        onSuccess: (() -> Unit)? = null
    ) {
        val clickedAt = SystemClock.elapsedRealtime()
        questionEditConflict(id)?.let {
            _analysisError.value = it
            return
        }
        if (id in _retryingIds.value) return
        if (_isAnalyzing.value || _retryingIds.value.isNotEmpty()) {
            _analysisError.value = "已有解析任务正在进行，请先取消或等待完成"
            return
        }
        if (followUpJobs[id]?.isCompleted == false) {
            _analysisError.value = "这道题的追问仍在生成，请先停止追问再重答"
            return
        }
        val currentSettings = settings.value
        val targetProfileBase = overrideProfileId?.let { pid ->
            currentSettings.serviceProfiles.firstOrNull { it.id == pid }
        } ?: currentSettings.activeProfile
        val targetModel = overrideModel?.trim()?.takeIf { it.isNotBlank() }
            ?: targetProfileBase.model.ifBlank { currentSettings.model }
        val targetProfile = targetProfileBase.copy(
            model = targetModel,
            supportsImages = if (ModelCatalog.isOfficialBaseUrl(targetProfileBase.baseUrl)) {
                ModelCatalog.supportsImages(targetModel, currentSettings.customModelSupportsImages)
            } else if (overrideModel != null) {
                ProviderCatalog.inferModelSupportsImages(targetModel) ?: targetProfileBase.supportsImages
            } else {
                targetProfileBase.supportsImages
            }
        )
        _isAnalyzing.value = true
        val apiKey = settingsRepository.apiKey(targetProfile.id)
        if (apiKey.isNullOrBlank()) {
            _isAnalyzing.value = false
            _analysisError.value = "尚未配置 API 密钥，请先到设置中填写"
            return
        }
        val mode = overrideMode ?: currentSettings.answerMode
        _retryingIds.update { it + id }
        _analysisError.value = null
        _isCancelling.value = false
        _analysisElapsedMs.value = 0L
        analysisTimedOutByService = false
        analysisJob = scope.launch {
            try {
                val previous = repository.getById(id) ?: run {
                    _analysisError.value = "题目不存在或已被删除"
                    return@launch
                }
                if (previous.imagePaths.isNotEmpty()) {
                    val supportsImg = if (ModelCatalog.isOfficialBaseUrl(targetProfile.baseUrl)) {
                        ModelCatalog.supportsImages(targetModel, currentSettings.customModelSupportsImages)
                    } else {
                        targetProfile.supportsImages
                    }
                    if (!supportsImg) {
                        _analysisError.value = imageCapabilityError(targetModel, currentSettings)
                            ?: "当前模型不支持图片，请切换支持图片的模型后重试"
                        return@launch
                    }
                }
                val succeeded = runAnalysis(
                    previous.copy(
                        model = targetModel,
                        baseUrl = targetProfile.baseUrl,
                        mode = mode.storageValue
                    ),
                    mode,
                    previous = previous,
                    profile = targetProfile,
                    clickedAt = clickedAt
                )
                if (succeeded) {
                    runCatching { onSuccess?.invoke() }
                        .onFailure { Log.w(TAG, "onSuccess skipped", it) }
                }
            } finally {
                _retryingIds.update { it - id }
                if (activeRequestId == null) {
                    _isAnalyzing.value = false
                    _isCancelling.value = false
                    analysisTimedOutByService = false
                }
                syncForegroundService()
            }
        }
        syncForegroundService(forceNotificationUpdate = true)
    }

    internal fun questionEditConflict(id: String): String? = when {
        _isClearingHistory.value || id in deletingQuestionIds -> "正在删除题目，请稍候"
        id in _questionInputEdits.value -> "题目修改仍在保存，请稍候"
        else -> null
    }

    internal fun canEditQuestion(id: String): String? = questionEditConflict(id) ?: when {
        activeQuestionId == id || id in _retryingIds.value ->
            "解析进行中，请先取消或等待完成"
        followUpJobs[id]?.isCompleted == false ->
            "追问正在处理，请先停止追问或等待完成"
        else -> null
    }

    fun updateQuestionTextAndRetry(
        id: String,
        newText: String,
        newType: QuestionType? = null,
        onSaved: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val trimmed = newText.trim()
        canEditQuestion(id)?.let { message ->
            _analysisError.value = message
            onError(message)
            return
        }
        _questionInputEdits.update { it + id }
        scope.launch {
            val error = try {
                val existing = repository.getById(id)
                when {
                    existing == null -> "题目不存在或已被删除"
                    trimmed.isBlank() && existing.imagePaths.isEmpty() ->
                        "题目文字不能为空，如需保留图片请至少添加一张图片"
                    repository.updateText(id, trimmed, newType?.storageValue) -> null
                    else -> "题目不存在或已被删除"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "题目修改保存失败，请检查存储空间后重试"
            } finally {
                _questionInputEdits.update { it - id }
            }
            if (error != null) {
                _analysisError.value = error
                runCatching { onError(error) }
                return@launch
            }
            runCatching { onSaved() }
            retryAnalysis(id)
        }
    }

    fun addImagesToQuestion(id: String, uris: List<Uri>, onDone: (String) -> Unit) {
        if (uris.isEmpty()) {
            onDone("没有选择图片")
            return
        }
        canEditQuestion(id)?.let {
            onDone(it)
            return
        }
        _questionInputEdits.update { it + id }
        scope.launch {
            val message = try {
                appendQuestionImages(id, uris)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "题目图片保存失败，请检查存储空间后重试"
            } finally {
                _questionInputEdits.update { it - id }
            }
            runCatching { onDone(message) }
        }
    }

    private suspend fun appendQuestionImages(id: String, uris: List<Uri>): String {
        val question = repository.getById(id) ?: return "题目不存在或已被删除"
        val remaining = ImageStore.MAX_IMAGES - question.imagePaths.size
        if (remaining <= 0) return "这道题已经有 ${ImageStore.MAX_IMAGES} 张图片"

        val added = mutableListOf<String>()
        var saved = false
        try {
            var failed = 0
            for (uri in uris.take(remaining)) {
                try {
                    withContext(NonCancellable) { added += imageStore.importImage(uri).path }
                    currentCoroutineContext().ensureActive()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                }
            }
            if (added.isEmpty()) return "图片读取失败，请换一张或重新拍摄"
            withContext(NonCancellable) {
                saved = repository.updateImages(id, question.imagePaths + added, question.inputRevision)
            }
            if (!saved) return "题目已修改或删除，图片未添加"
            return buildString {
                append("已添加 ${added.size} 张图片")
                if (failed > 0) append("，${failed} 张读取失败")
                if (uris.size > remaining) append("，已忽略超出上限的 ${uris.size - remaining} 张")
                append("。可点击“重新解析”。")
            }
        } finally {
            if (!saved && added.isNotEmpty()) {
                withContext(NonCancellable + Dispatchers.IO) { imageStore.deleteAll(added) }
            }
        }
    }

    fun sendFollowUp(questionId: String, text: String, attachImages: Boolean, onAccepted: (() -> Unit)? = null) {
        val trimmed = text.trim()
        if (trimmed.isBlank()) {
            _followUpError.value = "请输入追问内容"
            return
        }
        questionEditConflict(questionId)?.let {
            _followUpError.value = it
            return
        }
        if (followUpJobs[questionId]?.isCompleted == false) return
        if (_isAnalyzing.value || _retryingIds.value.isNotEmpty()) {
            _followUpError.value = "解析正在生成，请等当前任务完成或先取消后再追问"
            return
        }
        val currentSettings = settings.value
        val activeProfile = currentSettings.activeProfile
        val apiKey = settingsRepository.apiKey(activeProfile.id)
        if (apiKey.isNullOrBlank()) {
            _followUpError.value = "尚未配置 API 密钥，请先到设置中填写"
            return
        }
        val startedAt = SystemClock.elapsedRealtime()
        val followUpRequestId = UUID.randomUUID().toString()
        followUpRequestIds[questionId] = followUpRequestId
        followUpTimedOutIds.remove(questionId)
        _followUpStreams.update {
            it + (questionId to FollowUpStreamState(
                questionId = questionId,
                requestId = followUpRequestId,
                sending = true,
                startedAtElapsedRealtime = startedAt
            ))
        }
        _followUpError.value = null
        if (!_isAnalyzing.value) {
            _taskBanner.value = TaskBannerState(
                questionId = questionId,
                requestId = followUpRequestId,
                kind = TaskBannerKind.FOLLOW_UP,
                title = "正在生成追问",
                detail = "正在思考并生成回复",
                startedAtElapsedRealtime = startedAt,
                answerSnippet = null,
                isActive = true
            )
        }
        val job = scope.launch {
            val content = StringBuilder()
            var usage = Usage()
            var sawDone = false
            var finishReason: String? = null
            var answerRevision = 0L
            var lastFollowUpEmitAt = 0L
            try {
                val question = repository.getById(questionId)
                    ?: throw ApiException("题目不存在或已被删除")
                if (question.isAnswerStale) {
                    throw ApiException("题目已修改，旧答案的追问不会继续。请先重新解析。")
                }
                if (question.result == null) {
                    throw ApiException("当前只有未完成预览，不能作为追问上下文。请先重新解析。")
                }
                answerRevision = question.answerRevision
                val userItem = FollowUp(
                    id = UUID.randomUUID().toString(),
                    questionId = questionId,
                    role = "user",
                    content = trimmed,
                    createdAt = System.currentTimeMillis(),
                    answerRevision = answerRevision
                )
                followUpRepository.insert(userItem)
                runCatching { onAccepted?.invoke() }
                    .onFailure { Log.w(TAG, "onAccepted skipped", it) }
                val previous = followUpRepository.getForQuestion(questionId, answerRevision)
                    .filterNot { it.id == userItem.id }
                analyzer.followUpStream(
                    question = question,
                    previous = previous,
                    followUpText = trimmed,
                    attachImages = attachImages,
                    apiKey = apiKey,
                    model = currentSettings.model,
                    baseUrl = currentSettings.baseUrl,
                    mode = currentSettings.answerMode,
                    customModelSupportsImages = currentSettings.modelSupportsImages,
                    customModelStreaming = currentSettings.effectiveStreaming,
                    reasoningProtocol = currentSettings.effectiveReasoningProtocol,
                    includeStreamUsage = currentSettings.isDeepSeekOfficial ||
                        (ProviderCatalog.findPreset(activeProfile.presetId)?.supportsStreamUsage ?: false),
                    providerName = activeProfile.name
                ).collect { event ->
                    when (event) {
                        is ChatStreamEvent.ContentDelta -> {
                            content.append(event.text)
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastFollowUpEmitAt >= STREAM_UI_THROTTLE_MS) {
                                lastFollowUpEmitAt = now
                                val snapshot = content.toString()
                                _followUpStreams.update {
                                    it[questionId]?.copy(content = snapshot, isThinking = false)?.let { stream ->
                                        it + (questionId to stream)
                                    } ?: it
                                }
                                _taskBanner.update { banner ->
                                    if (banner != null && banner.requestId == followUpRequestId && banner.isActive) {
                                        banner.copy(answerSnippet = AnswerNotificationFormatter.truncateText(snapshot, 28))
                                    } else {
                                        banner
                                    }
                                }
                            }
                        }
                        is ChatStreamEvent.ReasoningDelta -> {
                            if (_followUpStreams.value[questionId]?.isThinking != true) {
                                _followUpStreams.update {
                                    it[questionId]?.copy(isThinking = true)
                                        ?.let { stream -> it + (questionId to stream) } ?: it
                                }
                            }
                        }
                        is ChatStreamEvent.UsageUpdate -> usage = event.usage
                        is ChatStreamEvent.Finished -> finishReason =
                            event.finishReason?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
                        is ChatStreamEvent.StreamDone -> sawDone = true
                        is ChatStreamEvent.RequestBodySent,
                        is ChatStreamEvent.ResponseStarted,
                        is ChatStreamEvent.ResponseModel -> Unit
                    }
                }
                val answer = content.toString().trim()
                QuestionAnalyzer.validateFinishReason(finishReason, "追问")
                if (!sawDone) {
                    throw ApiException("追问连接提前中断，未收到完整结束标记，请重试。")
                }
                if (answer.isBlank()) throw ApiException("模型没有返回内容，请重试")
                followUpRepository.insert(
                    FollowUp(
                        id = UUID.randomUUID().toString(),
                        questionId = questionId,
                        role = "assistant",
                        content = answer,
                        createdAt = System.currentTimeMillis(),
                        usage = usage,
                        answerRevision = answerRevision
                    )
                )
                if (isViewingQuestionInForeground(questionId)) {
                    clearBannerForRequest(followUpRequestId)
                } else {
                    val body = AnswerNotificationFormatter.formatFollowUpCompletedContent(answer)
                    val snippet = AnswerNotificationFormatter.truncateText(answer, 28)
                    _taskBanner.update { banner ->
                        if (banner == null || !banner.isActive || banner.requestId == followUpRequestId) {
                            TaskBannerState(
                                questionId = questionId,
                                requestId = followUpRequestId,
                                kind = TaskBannerKind.COMPLETED,
                                title = "追问已回复",
                                detail = "点击查看回复",
                                startedAtElapsedRealtime = startedAt,
                                answerSnippet = snippet,
                                isActive = false
                            )
                        } else {
                            banner
                        }
                    }
                    AnalysisNotifications.notifyResult(
                        context = application,
                        questionId = questionId,
                        title = "追问已回复",
                        content = body,
                        isError = false
                    )
                }
            } catch (e: CancellationException) {
                val timedOutByService = followUpTimedOutIds.remove(questionId)
                val partial = content.toString().trim()
                if (partial.isNotBlank()) {
                    withContext(NonCancellable) {
                        runCatching {
                            followUpRepository.insert(
                                FollowUp(
                                    id = UUID.randomUUID().toString(),
                                    questionId = questionId,
                                    role = "assistant",
                                    content = if (timedOutByService) {
                                        "$partial\n\n（后台超时已中断，内容未完成）"
                                    } else {
                                        "$partial\n\n（已停止生成，内容未完成）"
                                    },
                                    createdAt = System.currentTimeMillis(),
                                    usage = usage,
                                    failed = true,
                                    answerRevision = answerRevision
                                )
                            )
                        }
                    }
                }
                if (timedOutByService && !isViewingQuestionInForeground(questionId)) {
                    _taskBanner.update { banner ->
                        if (banner == null || !banner.isActive || banner.requestId == followUpRequestId) {
                            TaskBannerState(
                                questionId = questionId,
                                requestId = followUpRequestId,
                                kind = TaskBannerKind.CANCELLED,
                                title = "追问已中断",
                                detail = "后台超时已中断，点击返回原题重试",
                                startedAtElapsedRealtime = startedAt,
                                answerSnippet = null,
                                isActive = false
                            )
                        } else {
                            banner
                        }
                    }
                    AnalysisNotifications.notifyResult(
                        context = application,
                        questionId = questionId,
                        title = "追问已中断",
                        content = "后台超时已中断，点击返回原题重试",
                        isError = true
                    )
                } else {
                    clearBannerForRequest(followUpRequestId)
                }
                throw e
            } catch (e: Exception) {
                val message = e.message ?: "追问失败，请稍后重试"
                try {
                    followUpRepository.insert(
                        FollowUp(
                            id = UUID.randomUUID().toString(),
                            questionId = questionId,
                            role = "assistant",
                            content = "（追问失败：$message）",
                            createdAt = System.currentTimeMillis(),
                            failed = true,
                            answerRevision = answerRevision
                        )
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (dbErr: Exception) {
                    Log.w(TAG, "insert failed follow-up error", dbErr)
                }
                _followUpError.value = message
                if (isViewingQuestionInForeground(questionId)) {
                    clearBannerForRequest(followUpRequestId)
                } else {
                    val formatted = AnswerNotificationFormatter.formatFailureContent(message)
                    _taskBanner.update { banner ->
                        if (banner == null || !banner.isActive || banner.requestId == followUpRequestId) {
                            TaskBannerState(
                                questionId = questionId,
                                requestId = followUpRequestId,
                                kind = TaskBannerKind.FAILED,
                                title = "追问失败",
                                detail = formatted,
                                startedAtElapsedRealtime = startedAt,
                                answerSnippet = null,
                                isActive = false
                            )
                        } else {
                            banner
                        }
                    }
                    AnalysisNotifications.notifyResult(
                        context = application,
                        questionId = questionId,
                        title = "追问失败",
                        content = formatted,
                        isError = true
                    )
                }
            } finally {
                _followUpStreams.update { it - questionId }
                followUpRequestIds.remove(questionId, followUpRequestId)
                followUpTimedOutIds.remove(questionId)
            }
        }
        followUpJobs[questionId] = job
        job.invokeOnCompletion {
            followUpJobs.remove(questionId, job)
            followUpRequestIds.remove(questionId, followUpRequestId)
            followUpTimedOutIds.remove(questionId)
            syncForegroundService()
        }
        syncForegroundService(forceNotificationUpdate = true)
    }

    fun cancelFollowUp(questionId: String) {
        followUpJobs[questionId]?.cancel()
    }

    fun deleteQuestion(id: String, onNotice: (String) -> Unit) {
        if (_isClearingHistory.value || !deletingQuestionIds.add(id)) return
        val runningAnalysis = analysisJob.takeIf { activeQuestionId == id || id in _retryingIds.value }
        val runningFollowUp = followUpJobs[id]
        if (runningAnalysis != null) cancelAnalysis()
        runningFollowUp?.cancel()
        scope.launch {
            try {
                val stopped = withTimeoutOrNull(HISTORY_STOP_TIMEOUT_MS) {
                    runningAnalysis?.join()
                    runningFollowUp?.join()
                    true
                } ?: false
                if (!stopped) {
                    onNotice("题目任务仍在停止，请稍后重试删除")
                    return@launch
                }
                withContext(NonCancellable + Dispatchers.IO) {
                    val paths = database.withTransaction {
                        val images = repository.getImagePaths(id)
                        followUpRepository.deleteForQuestion(id)
                        repository.delete(id)
                        images
                    }
                    imageStore.deleteAll(paths)
                }
                clearTerminalBannerForQuestion(id)
                AnalysisNotifications.cancelResultNotification(application, id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onNotice("题目删除失败，请稍后重试")
            } finally {
                deletingQuestionIds.remove(id)
            }
        }
    }

    fun clearHistory(onNotice: (String) -> Unit) {
        if (_isClearingHistory.value) return
        if (_isAnalyzing.value && activeQuestionId == null && _retryingIds.value.isEmpty()) {
            onNotice("新题正在保存，请稍候再清空历史")
            return
        }
        _isClearingHistory.value = true
        scope.launch {
            try {
                val runningAnalysis = analysisJob
                val runningFollowUps = followUpJobs.values.toList()
                cancelAnalysis()
                runningFollowUps.forEach { it.cancel() }
                val stopped = withTimeoutOrNull(HISTORY_STOP_TIMEOUT_MS) {
                    runningAnalysis?.join()
                    runningFollowUps.forEach { it.join() }
                    true
                } ?: false
                if (!stopped) {
                    onNotice("题目任务仍在停止，请稍后重试清空历史")
                    return@launch
                }
                withContext(NonCancellable + Dispatchers.IO) {
                    val paths = database.withTransaction {
                        val images = repository.getAllImagePaths()
                        followUpRepository.clearAll()
                        repository.clearAll()
                        images
                    }
                    imageStore.deleteAll(paths)
                }
                _taskBanner.value = null
                onNotice("历史记录已清空")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onNotice("历史记录清空失败，请稍后重试")
            } finally {
                _isClearingHistory.value = false
            }
        }
    }

    fun toggleFavorite(id: String, onNotice: (String) -> Unit) {
        if (_isClearingHistory.value || id in deletingQuestionIds) return
        scope.launch {
            try {
                repository.toggleFavorite(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onNotice("收藏状态保存失败，请重试")
            }
        }
    }

    private fun imageCapabilityError(model: String, config: AppSettings = settings.value): String? =
        if (config.modelSupportsImages) null
        else when (ModelCatalog.capability(model)) {
            ModelCapability.SUPPORTED -> null
            ModelCapability.UNSUPPORTED ->
                "当前模型 ${ModelCatalog.displayName(model)} 不支持图片，请切换到支持图片的模型（如 DeepSeek Flash / GPT-4o / Gemini）后解析"
            ModelCapability.UNKNOWN ->
                "当前模型未开启图片识别。请关闭图片，或在设置中开启“图片识别”或切换到支持图片的模型。"
        }

    private fun stageTitles(mode: AnswerMode): List<String> = listOf(
        "准备图片",
        "上传题目",
        if (mode == AnswerMode.DETAILED) "逐项分析" else "接收答案",
        "核对答案"
    )

    private fun updateTask(task: AnalysisTaskState) {
        _analysisTask.value = task
    }

    private fun updateActiveAnalysisBanner(
        questionId: String,
        requestId: String,
        detail: String,
        startedAt: Long,
        snippet: String? = _taskBanner.value?.takeIf { it.requestId == requestId }?.answerSnippet
    ) {
        _taskBanner.value = TaskBannerState(
            questionId = questionId,
            requestId = requestId,
            kind = TaskBannerKind.ANALYZING,
            title = "正在解析题目",
            detail = detail,
            startedAtElapsedRealtime = startedAt,
            answerSnippet = snippet,
            isActive = true
        )
    }

    private fun updateTaskStatus(
        status: AnalysisTaskStatus,
        runningIndex: Int? = null,
        titles: List<String>,
        allDone: Boolean = false,
        preview: AnalysisPreview? = _analysisTask.value?.preview,
        error: String? = null,
        failedIndex: Int? = null
    ) {
        _analysisTask.update { current ->
            val base = current ?: return@update null
            val stages = titles.mapIndexed { index, title ->
                val stageStatus = when {
                    allDone -> AnalysisStageStatus.DONE
                    failedIndex != null && index == failedIndex -> AnalysisStageStatus.FAILED
                    runningIndex != null && index < runningIndex -> AnalysisStageStatus.DONE
                    runningIndex != null && index == runningIndex -> AnalysisStageStatus.RUNNING
                    else -> base.stages.getOrNull(index)?.status ?: AnalysisStageStatus.PENDING
                }
                AnalysisStage(title, stageStatus)
            }
            base.copy(
                status = status,
                stages = stages,
                preview = preview,
                isThinking = if (status.isActive) base.isThinking else false,
                errorMessage = error
            )
        }
    }

    private fun updateTaskStages(status: AnalysisTaskStatus, runningIndex: Int, titles: List<String>) {
        _analysisTask.update { current ->
            val base = current ?: return@update null
            val stages = titles.mapIndexed { index, title ->
                AnalysisStage(
                    title,
                    when {
                        index < runningIndex -> AnalysisStageStatus.DONE
                        index == runningIndex -> AnalysisStageStatus.RUNNING
                        else -> AnalysisStageStatus.PENDING
                    }
                )
            }
            base.copy(status = status, stages = stages)
        }
    }

    private fun currentStageIndex(): Int =
        _analysisTask.value?.stages?.indexOfFirst { it.status == AnalysisStageStatus.RUNNING }?.takeIf { it >= 0 } ?: 0

    companion object {
        private const val TAG = "AnalysisRuntime"
        private const val STREAM_UI_THROTTLE_MS = 60L
        private const val NOTIFICATION_UPDATE_INTERVAL_MS = 1_000L
        private const val CHECKPOINT_INTERVAL_MS = 500L
        private const val HISTORY_STOP_TIMEOUT_MS = 5_000L
        private const val STOP_TIMEOUT_MS = 4_000L
    }
}
