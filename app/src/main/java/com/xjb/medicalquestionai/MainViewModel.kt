package com.xjb.medicalquestionai

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.xjb.medicalquestionai.data.AnalysisMetrics
import com.xjb.medicalquestionai.data.AnalysisPreview
import com.xjb.medicalquestionai.data.AnalysisResult
import com.xjb.medicalquestionai.data.AnswerMode
import com.xjb.medicalquestionai.data.ApiException
import com.xjb.medicalquestionai.data.AppDatabase
import com.xjb.medicalquestionai.data.AppSettings
import com.xjb.medicalquestionai.data.CaptureTarget
import com.xjb.medicalquestionai.data.ChatStreamEvent
import com.xjb.medicalquestionai.data.DeepSeekClient
import com.xjb.medicalquestionai.data.DraftImage
import com.xjb.medicalquestionai.data.FollowUp
import com.xjb.medicalquestionai.data.FollowUpRepository
import com.xjb.medicalquestionai.data.ImageEditPolicy
import com.xjb.medicalquestionai.data.ImageCropResult
import com.xjb.medicalquestionai.data.ImageReviewSource
import com.xjb.medicalquestionai.data.ImageStore
import com.xjb.medicalquestionai.data.ModelCapability
import com.xjb.medicalquestionai.data.ModelCatalog
import com.xjb.medicalquestionai.data.PendingImageReview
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
import com.xjb.medicalquestionai.data.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.get(application)
    private val repository = QuestionRepository(database.questionDao())
    private val followUpRepository = FollowUpRepository(database.followUpDao())
    private val imageStore = ImageStore(application)
    private val keyStore = SecureKeyStore(application)
    private val settingsRepository = SettingsRepository(application, keyStore)
    private val client = DeepSeekClient()
    private val analyzer = QuestionAnalyzer(client, imageStore)

    val settings: StateFlow<AppSettings> = settingsRepository.settings

    private val _draft = MutableStateFlow(QuestionDraft(sessionId = UUID.randomUUID().toString()))
    val draft: StateFlow<QuestionDraft> = _draft.asStateFlow()

    private val _parkedDraft = MutableStateFlow<QuestionDraft?>(null)
    val parkedDraft: StateFlow<QuestionDraft?> = _parkedDraft.asStateFlow()

    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    private val _isAnalyzing = MutableStateFlow(false)
    val isAnalyzing: StateFlow<Boolean> = _isAnalyzing.asStateFlow()

    private val _isCancelling = MutableStateFlow(false)
    val isCancelling: StateFlow<Boolean> = _isCancelling.asStateFlow()

    private val _analysisError = MutableStateFlow<String?>(null)
    val analysisError: StateFlow<String?> = _analysisError.asStateFlow()

    private val _analysisTask = MutableStateFlow<AnalysisTaskState?>(null)
    val analysisTask: StateFlow<AnalysisTaskState?> = _analysisTask.asStateFlow()

    val analysisStages: StateFlow<List<AnalysisStage>> = _analysisTask
        .map { it?.stages.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val answerPreview: StateFlow<AnalysisPreview?> = _analysisTask
        .map { it?.preview }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _analysisElapsedMs = MutableStateFlow(0L)
    val analysisElapsedMs: StateFlow<Long> = _analysisElapsedMs.asStateFlow()

    private val _draftNotice = MutableStateFlow<String?>(null)
    val draftNotice: StateFlow<String?> = _draftNotice.asStateFlow()

    private val _pendingImageReview = MutableStateFlow<PendingImageReview?>(null)
    val pendingImageReview: StateFlow<PendingImageReview?> = _pendingImageReview.asStateFlow()

    private val settingsCoordinator = SettingsCoordinator(
        settingsRepository = settingsRepository,
        client = client,
        settings = settingsRepository.settings,
        scope = viewModelScope
    )

    val isCheckingConnection: StateFlow<Boolean> = settingsCoordinator.isCheckingConnection
    val isVerifyingModel: StateFlow<Boolean> = settingsCoordinator.isVerifyingModel

    private val _retryingIds = MutableStateFlow<Set<String>>(emptySet())
    val retryingIds: StateFlow<Set<String>> = _retryingIds.asStateFlow()

    private val _questionInputEdits = MutableStateFlow<Set<String>>(emptySet())
    val questionInputEdits: StateFlow<Set<String>> = _questionInputEdits.asStateFlow()

    private val _isClearingHistory = MutableStateFlow(false)
    val isClearingHistory: StateFlow<Boolean> = _isClearingHistory.asStateFlow()
    private val deletingQuestionIds = ConcurrentHashMap.newKeySet<String>()

    private val _followUpStreams = MutableStateFlow<Map<String, FollowUpStreamState>>(emptyMap())
    val followUpStreams: StateFlow<Map<String, FollowUpStreamState>> = _followUpStreams.asStateFlow()

    private val followUpJobs = ConcurrentHashMap<String, Job>()
    private val followUpRequestIds = ConcurrentHashMap<String, String>()
    private val nextQuestionPreparing = AtomicBoolean(false)

    val followUpSendingIds: StateFlow<Set<String>> = _followUpStreams
        .map { streams -> streams.filterValues { it.sending }.keys }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val _followUpError = MutableStateFlow<String?>(null)
    val followUpError: StateFlow<String?> = _followUpError.asStateFlow()

    private val historyCoordinator = HistoryCoordinator(repository, settingsRepository.settings, viewModelScope)

    val historyQuery: StateFlow<String> = historyCoordinator.query
    val history: StateFlow<HistoryResults?> = historyCoordinator.history
    val hasStoredQuestions: StateFlow<Boolean> = historyCoordinator.hasStoredQuestions

    suspend fun exportHistoryText(): String? = historyCoordinator.exportText()

    private var analysisJob: Job? = null
    private var elapsedJob: Job? = null
    private var activeRequestId: String? = null
    private var activeQuestionId: String? = null
    private var cancelRequested = false
    private var pendingStopReason: StopReason? = null
    private var lastStopSaveFailure: String? = null
    private val _imageEditsInFlight = MutableStateFlow<Set<String>>(emptySet())
    val imageEditsInFlightIds: StateFlow<Set<String>> = _imageEditsInFlight.asStateFlow()

    private fun tryBeginImageEdit(id: String): Boolean {
        val previous = _imageEditsInFlight.getAndUpdate { if (id in it) it else it + id }
        return id !in previous
    }

    private fun finishImageEdit(id: String) {
        _imageEditsInFlight.update { it - id }
    }

    init {
        // 进程被杀后，数据库里遗留的 analyzing/receiving/validating 不能继续显示为“正在解析”。
        viewModelScope.launch {
            try {
                repository.markInterrupted()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("MainViewModel", "markInterrupted failed", e)
            }
        }
    }

    fun questionFlow(id: String): Flow<Question?> =
        repository.observeById(id).distinctUntilChanged()

    fun followUps(questionId: String, answerRevision: Long): Flow<List<FollowUp>> =
        followUpRepository.observeForQuestion(questionId, answerRevision)

    /**
     * 只停止当前题目的分析与追问。重复调用幂等；等待有界，超时不会假装已经停止。
     */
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
            cancelRequested = true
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
            cancelRequested = false
            _isCancelling.value = false
        }
        return StopOutcome(true)
    }

    fun stopQuestionWorkAsync(questionId: String, reason: StopReason, identity: WorkIdentity = WorkIdentity()) {
        viewModelScope.launch {
            val outcome = stopQuestionWork(questionId, reason, identity)
            if (!outcome.stopped) {
                _analysisError.value = outcome.message ?: "停止解析失败，请重试"
            }
        }
    }

    /**
     * 停止旧题并准备一份全新的草稿；旧首页草稿有内容时暂存，不覆盖图片。
     */
    suspend fun prepareNextQuestion(questionId: String, identity: WorkIdentity = WorkIdentity()): NextQuestionResult {
        if (!nextQuestionPreparing.compareAndSet(false, true)) {
            return NextQuestionResult(false, message = "正在准备下一题，请稍候")
        }
        try {
            if (_isImporting.value || _imageEditsInFlight.value.isNotEmpty()) {
                return NextQuestionResult(false, message = "图片仍在处理中，请稍后再试")
            }
            val current = _draft.value
            if (!canParkDraft(current, _parkedDraft.value)) {
                return NextQuestionResult(
                    false,
                    message = "首页已有暂存草稿，请先恢复或清空后再拍下一题"
                )
            }
            val outcome = stopQuestionWork(questionId, StopReason.NEXT_QUESTION, identity)
            if (!outcome.stopped) {
                return NextQuestionResult(false, message = outcome.message ?: "旧任务仍在停止，请重试")
            }
            if (outcome.ignored) {
                return NextQuestionResult(false, message = "任务身份已变化，请返回结果页后重试")
            }
            if (current.hasContent()) {
                _parkedDraft.value = current
            }
            val sessionId = UUID.randomUUID().toString()
            _draft.value = QuestionDraft(sessionId = sessionId)
            _pendingImageReview.value = null
            _analysisError.value = null
            _draftNotice.value = null
            return NextQuestionResult(true, sessionId = sessionId)
        } finally {
            nextQuestionPreparing.set(false)
        }
    }

    /** 恢复被“拍摄下一题”暂存的草稿；当前草稿会互换保存，避免丢图片。 */
    fun restoreParkedDraft(): Boolean {
        if (_isImporting.value || _imageEditsInFlight.value.isNotEmpty()) return false
        val parked = _parkedDraft.value ?: return false
        val current = _draft.value
        _parkedDraft.value = current.takeIf { it.text.isNotBlank() || it.images.isNotEmpty() }
        _draft.value = parked
        _pendingImageReview.value = null
        return true
    }

    fun clearParkedDraft() {
        val paths = _parkedDraft.value?.images?.map { it.path }.orEmpty()
        _parkedDraft.value = null
        if (paths.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) { imageStore.deleteAll(paths) }
        }
    }

    fun updateQuestionType(type: QuestionType) {
        _draft.value = _draft.value.copy(questionType = type)
    }

    fun updateDraftText(text: String) {
        _draft.value = _draft.value.copy(text = text)
    }

    fun addImages(uris: List<Uri>) {
        if (uris.isEmpty() || _isImporting.value) return
        _analysisError.value = null
        val remaining = ImageStore.MAX_IMAGES - _draft.value.images.size
        if (remaining <= 0) {
            _draftNotice.value = "最多添加 ${ImageStore.MAX_IMAGES} 张图片"
            return
        }
        val sessionId = _draft.value.sessionId
        _isImporting.value = true
        viewModelScope.launch {
            try {
                var failed = 0
                val imported = mutableListOf<DraftImage>()
                for (uri in uris.take(remaining)) {
                    try {
                        imported += imageStore.importImage(uri)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failed++
                    }
                }
                if (_draft.value.sessionId != sessionId) {
                    withContext(Dispatchers.IO) { imported.forEach { imageStore.delete(it.path) } }
                    return@launch
                }
                _draft.value = _draft.value.copy(
                    images = _draft.value.images + imported,
                    imageSource = if (imported.isNotEmpty()) (_draft.value.imageSource ?: "gallery") else _draft.value.imageSource
                )
                if (uris.size > remaining) {
                    _draftNotice.value = "最多添加 ${ImageStore.MAX_IMAGES} 张图片，已忽略多余图片"
                } else if (failed > 0) {
                    _draftNotice.value = "$failed 张图片读取失败，请换一张或重新拍摄"
                }
            } finally {
                _isImporting.value = false
            }
        }
    }

    private val activeCameraTokens = mutableSetOf<String>()

    fun beginCameraCapture(): String =
        UUID.randomUUID().toString().also { activeCameraTokens += it }

    fun invalidateCameraCapture(token: String?) {
        if (token != null) activeCameraTokens.remove(token)
    }

    private fun isCameraCaptureActive(token: String): Boolean = token in activeCameraTokens

    fun addCameraImage(
        uri: Uri,
        captureFile: java.io.File,
        sessionId: String,
        captureToken: String,
        onComplete: () -> Unit
    ) {
        if (!isCameraCaptureActive(captureToken)) {
            deleteCapture(captureFile)
            return
        }
        if (_isImporting.value) {
            activeCameraTokens.remove(captureToken)
            deleteCapture(captureFile)
            return
        }
        if (_draft.value.sessionId != sessionId) {
            activeCameraTokens.remove(captureToken)
            deleteCapture(captureFile)
            _draftNotice.value = "这份拍摄结果属于已离开的草稿，已丢弃"
            return
        }
        if (_draft.value.images.size >= ImageStore.MAX_IMAGES) {
            activeCameraTokens.remove(captureToken)
            deleteCapture(captureFile)
            _draftNotice.value = "最多添加 ${ImageStore.MAX_IMAGES} 张图片"
            return
        }
        _isImporting.value = true
        viewModelScope.launch {
            var completed = false
            try {
                val image = imageStore.importImage(uri)
                if (!isCameraCaptureActive(captureToken) || _draft.value.sessionId != sessionId) {
                    withContext(Dispatchers.IO) { imageStore.delete(image.path) }
                    if (_draft.value.sessionId != sessionId) {
                        _draftNotice.value = "这份拍摄结果属于已离开的草稿，已丢弃"
                    }
                    return@launch
                }
                _draft.value = _draft.value.copy(
                    images = _draft.value.images + image,
                    imageSource = "camera"
                )
                activeCameraTokens.remove(captureToken)
                completed = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _draftNotice.value = "照片读取失败：${e.message ?: "请重新拍摄"}"
            } finally {
                activeCameraTokens.remove(captureToken)
                withContext(NonCancellable + Dispatchers.IO) { imageStore.deleteCapture(captureFile) }
                _isImporting.value = false
            }
            // onComplete 中的“拍完直接解析”会立即调用 startAnalysis，需在导入标记释放之后执行。
            if (completed) onComplete()
        }
    }

    fun createCaptureTarget(): CaptureTarget = imageStore.createCaptureTarget()

    fun deleteCapture(file: java.io.File) {
        viewModelScope.launch(Dispatchers.IO) { imageStore.deleteCapture(file) }
    }

    /** Keeps every reviewed image and closes the optional crop prompt. */
    fun useOriginalPendingImageReview() {
        _pendingImageReview.value = null
    }

    /** A reviewed image was cropped successfully; keep prompting for any remaining new images. */
    fun markPendingImageReviewHandled(imageId: String) {
        val current = _pendingImageReview.value ?: return
        val remaining = current.imageIds.filterNot { it == imageId }
        _pendingImageReview.value = remaining.takeIf { it.isNotEmpty() }
            ?.let { current.copy(imageIds = it) }
    }

    /**
     * Removes only images imported by the reviewed camera shot or picker result.
     * Earlier draft images are deliberately left untouched.
     */
    fun discardPendingImageReviewImages() {
        val review = _pendingImageReview.value ?: return
        val ids = review.imageIds.toSet()
        val draft = _draft.value
        val removedPaths = draft.images.filter { it.id in ids }.map { it.path }
        _draft.value = draft.copy(images = ImageEditPolicy.removeByIds(draft.images, ids))
        _pendingImageReview.value = null
        if (removedPaths.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) { imageStore.deleteAll(removedPaths) }
        }
    }

    fun removeImage(id: String): Boolean {
        if (_isAnalyzing.value) {
            _draftNotice.value = "解析过程中不能修改题目图片"
            return false
        }
        if (id in _imageEditsInFlight.value) {
            _draftNotice.value = "图片正在保存编辑结果，请稍后再删除"
            return false
        }
        val image = _draft.value.images.firstOrNull { it.id == id } ?: return false
        _draft.value = _draft.value.copy(images = _draft.value.images.filterNot { it.id == id })
        markPendingImageReviewHandled(id)
        viewModelScope.launch(Dispatchers.IO) { imageStore.delete(image.path) }
        return true
    }

    fun moveImage(id: String, delta: Int) {
        if (_isAnalyzing.value || id in _imageEditsInFlight.value) return
        val images = _draft.value.images.toMutableList()
        val index = images.indexOfFirst { it.id == id }
        if (index < 0) return
        val target = (index + delta).coerceIn(0, images.lastIndex)
        if (target == index) return
        val item = images.removeAt(index)
        images.add(target, item)
        _draft.value = _draft.value.copy(images = images)
    }

    fun rotateImage(id: String, degrees: Int) {
        if (_isAnalyzing.value) {
            _draftNotice.value = "解析过程中不能修改题目图片"
            return
        }
        if (!tryBeginImageEdit(id)) {
            _draftNotice.value = "图片正在处理中，请稍候"
            return
        }
        val image = _draft.value.images.firstOrNull { it.id == id }
        if (image == null) {
            finishImageEdit(id)
            return
        }
        viewModelScope.launch {
            try {
                val meta = imageStore.rotate(image.path, degrees)
                _draft.value = _draft.value.copy(images = _draft.value.images.map {
                    if (it.id == id) {
                        it.copy(
                            width = meta.width,
                            height = meta.height,
                            sizeBytes = meta.sizeBytes,
                            revision = it.revision + 1,
                            sourcePath = meta.sourcePath ?: it.sourcePath
                        )
                    } else {
                        it
                    }
                })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _draftNotice.value = "旋转失败：${e.message ?: "请重试"}"
            } finally {
                finishImageEdit(id)
            }
        }
    }

    suspend fun cropImage(
        id: String,
        rect: android.graphics.RectF,
        keepOriginal: Boolean = false
    ): ImageCropResult {
        if (_isAnalyzing.value) {
            return ImageCropResult.Failure("解析过程中不能修改题目图片")
        }
        if (!tryBeginImageEdit(id)) {
            return ImageCropResult.Failure("图片正在处理中，请稍候")
        }
        val image = _draft.value.images.firstOrNull { it.id == id }
        if (image == null) {
            finishImageEdit(id)
            return ImageCropResult.Failure("这张图片已不存在，请重新选择")
        }
        if (keepOriginal && !ImageEditPolicy.canAddImage(_draft.value.images, ImageStore.MAX_IMAGES)) {
            finishImageEdit(id)
            return ImageCropResult.Failure(
                "最多添加 ${ImageStore.MAX_IMAGES} 张图片，请先删除一张再裁剪"
            )
        }
        return try {
            when {
                keepOriginal -> {
                    val cropped = imageStore.cropCopy(image.path, rect)
                    if (!ImageEditPolicy.canAddImage(_draft.value.images, ImageStore.MAX_IMAGES)) {
                        imageStore.delete(cropped.path)
                        return ImageCropResult.Failure(
                            "最多添加 ${ImageStore.MAX_IMAGES} 张图片，请先删除一张再裁剪"
                        )
                    }
                    val images = ImageEditPolicy.insertAfter(_draft.value.images, id, cropped)
                    if (images == null) {
                        imageStore.delete(cropped.path)
                        return ImageCropResult.Failure("这张图片已不存在，请重新选择")
                    }
                    _draft.value = _draft.value.copy(images = images)
                }
                else -> {
                    val meta = imageStore.cropInPlace(image.path, rect)
                    _draft.value = _draft.value.copy(images = _draft.value.images.map {
                        if (it.id == id) {
                            it.copy(
                                width = meta.width,
                                height = meta.height,
                                sizeBytes = meta.sizeBytes,
                                revision = it.revision + 1,
                                warnings = meta.warnings,
                                sourcePath = meta.sourcePath ?: it.sourcePath
                            )
                        } else {
                            it
                        }
                    })
                }
            }
            ImageCropResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ImageCropResult.Failure("裁剪失败：${e.message ?: "请重试"}")
        } finally {
            finishImageEdit(id)
        }
    }

    /**
     * 点击解析后先把任务落库并立即导航到结果页，网络请求在结果页继续跑。
     * 如果建任务失败，停留首页并保留草稿。
     */
    fun startAnalysis(onNavigate: (String) -> Unit) {
        val clickedAt = SystemClock.elapsedRealtime()
        val snapshot = _draft.value
        if (_isClearingHistory.value) {
            _analysisError.value = "正在清空历史，请稍候再解析"
            return
        }
        if (_isAnalyzing.value || _retryingIds.value.isNotEmpty()) {
            _analysisError.value = "已有解析任务正在进行，请先取消或等待完成"
            return
        }
        if (_isImporting.value || _imageEditsInFlight.value.isNotEmpty()) {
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
        analysisJob = viewModelScope.launch {
            try {
                try {
                    repository.insert(question)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _analysisError.value = "无法创建解析任务：${e.message ?: "请重试"}"
                    return@launch
                }
                _draft.value = QuestionDraft(sessionId = UUID.randomUUID().toString())
                _pendingImageReview.value = null
                onNavigate(questionId)
                runAnalysis(question, mode, profile = activeProfile, clickedAt = clickedAt)
            } finally {
                if (activeRequestId == null) {
                    _isAnalyzing.value = false
                    _isCancelling.value = false
                    pendingStopReason = null
                    cancelRequested = false
                }
            }
        }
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
            return false
        }
        val requestId = UUID.randomUUID().toString()
        activeRequestId = requestId
        activeQuestionId = question.id
        cancelRequested = false
        pendingStopReason = null
        var completedSuccessfully = false
        val startedAt = clickedAt
        val titles = stageTitles(mode)
        val requestModel = question.model.ifBlank { settings.value.model }
        val requestBaseUrl = question.baseUrl.ifBlank { settings.value.baseUrl }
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
        startElapsedTicker(startedAt)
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
        val reasoningBuffer = StringBuilder()
        var lastReasoningEmitAt = 0L

        // B0 埋点：只写 ID、耗时和用量，不写题干、答案、图片或密钥。
        fun logMetrics(
            resultStatus: String,
            durationMs: Long,
            metricsOverride: AnalysisMetrics? = null
        ) {
            // 失败/取消/中断不能复用上一次成功结果的 usage，只有本次 completed 才记录用量。
            val metrics = metricsOverride ?: if (resultStatus == "completed") current.result?.metrics else null
            val usage = if (resultStatus == "completed") current.result?.usage else null
            Log.i(
                "AnalysisMetrics",
                listOf(
                    "run_id=$requestId",
                    "question_id=${current.id}",
                    "build=${BuildConfig.VERSION_NAME}",
                    "request_model=$requestModel",
                    "response_model=${metrics?.responseModel.orEmpty()}",
                    "model=${current.model}",
                    "mode=${mode.storageValue}",
                    "answer_mode=${metrics?.answerMode ?: mode.storageValue}",
                    "thinking=${metrics?.thinkingEnabled ?: (mode.thinkingEnabled && ModelCatalog.capability(requestModel) != ModelCapability.UNKNOWN)}",
                    "streamed=${metrics?.streamed ?: false}",
                    "finish_reason=${metrics?.finishReason.orEmpty()}",
                    "transport_closed=${metrics?.transportClosed ?: false}",
                    "save_status=${metrics?.saveStatus.orEmpty()}",
                    "prompt_version=${QuestionAnalyzer.PROMPT_VERSION}",
                    "kind=${current.source}",
                    "image_count=${current.imagePaths.size}",
                    "image_ready_ms=${metrics?.clickToImageReadyMs?.toString().orEmpty()}",
                    "request_ready_ms=${metrics?.clickToRequestReadyMs?.toString().orEmpty()}",
                    "request_body_sent_ms=${metrics?.clickToRequestBodySentMs?.toString().orEmpty()}",
                    "headers_ms=${metrics?.clickToHeadersMs?.toString().orEmpty()}",
                    "first_event_ms=${metrics?.clickToFirstEventMs?.toString().orEmpty()}",
                    "first_content_ms=${metrics?.clickToFirstContentMs?.toString().orEmpty()}",
                    "first_answer_ms=${metrics?.clickToFirstAnswerMs?.toString().orEmpty()}",
                    "validation_ms=${metrics?.validationMs?.toString().orEmpty()}",
                    "save_ms=${metrics?.saveMs?.toString().orEmpty()}",
                    "total_ms=${metrics?.totalMs ?: durationMs}",
                    "prompt_tokens=${usage?.promptTokens ?: ""}",
                    "completion_tokens=${usage?.completionTokens ?: ""}",
                    "reasoning_tokens=",
                    "result_status=$resultStatus"
                ).joinToString(",")
            )
        }

        suspend fun moveToDbStatus(status: String) {
            // 重答期间数据库保留旧完成记录，避免失败/取消时覆盖旧结果与元数据。
            if (previous != null) return
            if (current.status == status) return
            current = current.copy(
                status = status,
                checkpoint = latestCheckpoint ?: current.checkpoint
            )
            // 只更新状态，不能用 checkpoint=null 的内存对象整行覆盖已落库的流式预览。
            runCatching { repository.updateAnalysisStatus(current.id, status) }
        }

        suspend fun persistFailure(message: String, durationMs: Long) {
            if (previous != null) {
                // 重答失败：数据库保留旧结果、旧模型、旧时长等元数据。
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
                    is com.xjb.medicalquestionai.data.AnalysisEvent.WaitingForModel -> {
                        updateTaskStatus(AnalysisTaskStatus.WAITING, runningIndex = 2, titles = titles)
                        moveToDbStatus("receiving")
                    }
                    is com.xjb.medicalquestionai.data.AnalysisEvent.Stage -> {
                        val mapped = when (event.index) {
                            0 -> AnalysisTaskStatus.PREPARING
                            1 -> AnalysisTaskStatus.UPLOADING
                            2 -> AnalysisTaskStatus.RECEIVING
                            else -> AnalysisTaskStatus.VALIDATING
                        }
                        updateTaskStages(mapped, event.index, titles)
                        moveToDbStatus(
                            when (event.index) {
                                0, 1 -> "analyzing"
                                2 -> "receiving"
                                else -> "validating"
                            }
                        )
                    }
                    is com.xjb.medicalquestionai.data.AnalysisEvent.Preview -> {
                        _analysisTask.update { it?.copy(preview = event.preview) }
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
                                Log.w("MainViewModel", "updateCheckpoint failed", e)
                            }
                        }
                    }
                    is com.xjb.medicalquestionai.data.AnalysisEvent.Reasoning -> {
                        reasoningBuffer.append(event.text)
                        if (reasoningBuffer.length > MAX_REASONING_PREVIEW * 2) {
                            reasoningBuffer.delete(0, reasoningBuffer.length - MAX_REASONING_PREVIEW)
                        }
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastReasoningEmitAt >= STREAM_UI_THROTTLE_MS) {
                            lastReasoningEmitAt = now
                            val tail = if (reasoningBuffer.length > MAX_REASONING_PREVIEW) {
                                reasoningBuffer.substring(reasoningBuffer.length - MAX_REASONING_PREVIEW)
                            } else {
                                reasoningBuffer.toString()
                            }
                            _analysisTask.update { current -> current?.copy(reasoningPreview = tail) }
                        }
                    }
                    is com.xjb.medicalquestionai.data.AnalysisEvent.Completed -> {
                        val completionAt = SystemClock.elapsedRealtime()
                        val duration = completionAt - clickedAt
                        val resultForSave = event.result.copy(
                            metrics = event.result.metrics?.copy(
                                saveStatus = "saving",
                                // 保存完成前不写总耗时，避免把“分析完成”冒充“点击到落库完成”。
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
                                    // 第一阶段只落“保存中”，最终指标在第二次写入成功后才标记 saved。
                                    saveStatus = "saving",
                                    totalMs = saveStart - clickedAt,
                                    saveMs = null
                                )
                            )
                        )
                        val saveFailure = try {
                            // 结果已进入最终提交阶段：取消请求也要先完成这一笔不可分割的本地写入。
                            withContext(NonCancellable) { repository.updateAnalysis(provisional) }
                            null
                        } catch (e: Exception) {
                            e
                        }
                        if (saveFailure != null) {
                            val message = "结果已生成，但保存到本地数据库失败：${saveFailure.message ?: "存储空间可能不足"}。请检查存储空间后重试。"
                            persistFailure(message, duration)
                            _analysisElapsedMs.value = duration
                            logMetrics("save_failed", duration, resultForSave.metrics?.copy(saveStatus = "failed"))
                            updateTaskStatus(
                                AnalysisTaskStatus.FAILED,
                                titles = titles,
                                error = message,
                                failedIndex = currentStageIndex()
                            )
                            _analysisError.value = message
                            stopElapsedTicker()
                            _isAnalyzing.value = false
                            _isCancelling.value = false
                            pendingStopReason = null
                            cancelRequested = false
                            activeRequestId = null
                            activeQuestionId = null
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
                                logMetrics("save_failed", firstSaveEnd - clickedAt, failed.result?.metrics)
                                failed
                            }
                            current = savedQuestion
                            // 新答案不再对应旧的追问上下文，避免追问引用修改前的答案。
                            if (previous != null) {
                                try {
                                    followUpRepository.deleteForQuestion(current.id)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    Log.w("MainViewModel", "deleteForQuestion failed", e)
                                }
                            }
                            _analysisElapsedMs.value = current.durationMs
                            if (savedQuestion.result?.metrics?.saveStatus == "failed") {
                                updateTaskStatus(
                                    AnalysisTaskStatus.FAILED,
                                    titles = titles,
                                    error = _analysisError.value ?: "答案保存失败，请重试",
                                    failedIndex = currentStageIndex()
                                )
                            } else {
                                logMetrics("completed", current.durationMs)
                                updateTaskStatus(AnalysisTaskStatus.COMPLETED, titles = titles, allDone = true, preview = null)
                                completedSuccessfully = true
                            }
                            stopElapsedTicker()
                            _isAnalyzing.value = false
                            _isCancelling.value = false
                            pendingStopReason = null
                            cancelRequested = false
                            activeRequestId = null
                            activeQuestionId = null
                        }
                    }
                    is com.xjb.medicalquestionai.data.AnalysisEvent.Failed -> {
                        val duration = SystemClock.elapsedRealtime() - startedAt
                        persistFailure(event.message, duration)
                        _analysisElapsedMs.value = duration
                        logMetrics("failed", duration)
                        updateTaskStatus(
                            AnalysisTaskStatus.FAILED,
                            titles = titles,
                            error = event.message,
                            failedIndex = currentStageIndex()
                        )
                        _analysisError.value = event.message
                        stopElapsedTicker()
                        _isAnalyzing.value = false
                        _isCancelling.value = false
                        pendingStopReason = null
                        cancelRequested = false
                        activeRequestId = null
                        activeQuestionId = null
                    }
                }
            }
        } catch (e: CancellationException) {
            if (activeRequestId == requestId) {
                val reason = pendingStopReason
                val cancelledByUser = reason == StopReason.USER
                val cancelledByExit = reason != null && !cancelledByUser
                val duration = SystemClock.elapsedRealtime() - startedAt
                val stopMessage = when (reason) {
                    StopReason.PAGE_EXIT -> "已离开页面，解析已停止。返回后不会自动继续，可重新解析。"
                    StopReason.BACKGROUND -> "应用已进入后台，解析已停止。返回后可重新解析。"
                    StopReason.NEXT_QUESTION -> "已停止旧题解析，准备拍摄下一题。"
                    StopReason.USER, null -> if (cancelledByUser) {
                        "已取消解析，可回到原题重新解析"
                    } else {
                        "解析被中断，请重新解析"
                    }
                }
                val checkpoint = latestCheckpoint ?: _analysisTask.value?.preview
                    ?.takeIf { it.hasUsefulContent }
                    ?.toResult()
                    ?: current.checkpoint
                logMetrics(if (cancelledByUser || cancelledByExit) "cancelled" else "interrupted", duration)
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
                        // 重答被取消/中断：旧完成记录及其元数据保持原样。
                        current = previous.copy()
                    }
                }
                updateTaskStatus(
                    if (cancelledByUser || cancelledByExit) AnalysisTaskStatus.CANCELLED else AnalysisTaskStatus.INTERRUPTED,
                    titles = titles,
                    error = when (reason) {
                        StopReason.PAGE_EXIT -> "已离开页面，已停止"
                        StopReason.BACKGROUND -> "已进入后台，已停止"
                        StopReason.NEXT_QUESTION -> "已停止旧题，准备下一题"
                        StopReason.USER -> "已取消"
                        null -> if (cancelledByUser) "已取消" else "已中断"
                    },
                    failedIndex = currentStageIndex()
                )
                _analysisError.value = if (cancelledByUser) stopMessage else null
                stopElapsedTicker()
                _isAnalyzing.value = false
                _isCancelling.value = false
                activeRequestId = null
                activeQuestionId = null
                pendingStopReason = null
                cancelRequested = false
            }
            throw e
        } catch (e: Exception) {
            if (activeRequestId == requestId) {
                val message = e.message ?: "分析失败，请稍后重试"
                val duration = SystemClock.elapsedRealtime() - startedAt
                logMetrics("failed", duration)
                withContext(NonCancellable) {
                    persistFailure(message, duration)
                }
                updateTaskStatus(AnalysisTaskStatus.FAILED, titles = titles, error = message, failedIndex = currentStageIndex())
                _analysisError.value = message
                stopElapsedTicker()
                _isAnalyzing.value = false
                _isCancelling.value = false
                activeRequestId = null
                activeQuestionId = null
                pendingStopReason = null
                cancelRequested = false
            }
        }
        return completedSuccessfully
    }

    fun cancelAnalysis() {
        if (!_isAnalyzing.value) return
        if (pendingStopReason == null) pendingStopReason = StopReason.USER
        cancelRequested = true
        _isCancelling.value = true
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
        val targetModel = overrideModel?.trim()?.takeIf { it.isNotBlank() } ?: targetProfileBase.model.ifBlank { currentSettings.model }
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
        // 先占住单任务锁，再做重答前置检查，避免与 startAnalysis/其他重答并发。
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
        analysisJob = viewModelScope.launch {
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
                if (succeeded) onSuccess?.invoke()
            } finally {
                _retryingIds.update { it - id }
                if (activeRequestId == null) {
                    _isAnalyzing.value = false
                    _isCancelling.value = false
                }
            }
        }
    }

    private fun questionEditConflict(id: String): String? = when {
        _isClearingHistory.value || id in deletingQuestionIds -> "正在删除题目，请稍候"
        id in _questionInputEdits.value -> "题目修改仍在保存，请稍候"
        else -> null
    }

    private fun canEditQuestion(id: String): String? = questionEditConflict(id) ?: when {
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
        viewModelScope.launch {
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
                onError(error)
                return@launch
            }
            onSaved()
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
        viewModelScope.launch {
            val message = try {
                appendQuestionImages(id, uris)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "题目图片保存失败，请检查存储空间后重试"
            } finally {
                _questionInputEdits.update { it - id }
            }
            onDone(message)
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
                    // 记录落地路径后再响应取消，确保临时图片能在 finally 中清理。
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
        val followUpRequestId = UUID.randomUUID().toString()
        followUpRequestIds[questionId] = followUpRequestId
        _followUpStreams.update {
            it + (questionId to FollowUpStreamState(
                questionId = questionId,
                requestId = followUpRequestId,
                sending = true,
                startedAtElapsedRealtime = SystemClock.elapsedRealtime()
            ))
        }
        _followUpError.value = null
        val job = viewModelScope.launch {
            val content = StringBuilder()
            val reasoning = StringBuilder()
            var usage = com.xjb.medicalquestionai.data.Usage()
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
                onAccepted?.invoke()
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
                                    it[questionId]?.copy(content = snapshot)?.let { stream ->
                                        it + (questionId to stream)
                                    } ?: it
                                }
                            }
                        }
                        is ChatStreamEvent.ReasoningDelta -> {
                            reasoning.append(event.text)
                            if (reasoning.length > MAX_REASONING_PREVIEW * 2) {
                                reasoning.delete(0, reasoning.length - MAX_REASONING_PREVIEW)
                            }
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastFollowUpEmitAt >= STREAM_UI_THROTTLE_MS) {
                                lastFollowUpEmitAt = now
                                val tail = if (reasoning.length > MAX_REASONING_PREVIEW) {
                                    reasoning.substring(reasoning.length - MAX_REASONING_PREVIEW)
                                } else {
                                    reasoning.toString()
                                }
                                _followUpStreams.update {
                                    it[questionId]?.copy(reasoningPreview = tail)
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
            } catch (e: CancellationException) {
                val partial = content.toString().trim()
                if (partial.isNotBlank()) {
                    withContext(NonCancellable) {
                        runCatching {
                            followUpRepository.insert(
                                FollowUp(
                                    id = UUID.randomUUID().toString(),
                                    questionId = questionId,
                                    role = "assistant",
                                    content = "$partial\n\n（已停止生成，内容未完成）",
                                    createdAt = System.currentTimeMillis(),
                                    usage = usage,
                                    failed = true,
                                    answerRevision = answerRevision
                                )
                            )
                        }
                    }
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
                    Log.w("MainViewModel", "insert failed follow-up error", dbErr)
                }
                _followUpError.value = message
            } finally {
                _followUpStreams.update { it - questionId }
                followUpRequestIds.remove(questionId, followUpRequestId)
            }
        }
        followUpJobs[questionId] = job
        job.invokeOnCompletion {
            followUpJobs.remove(questionId, job)
            followUpRequestIds.remove(questionId, followUpRequestId)
        }
    }

    fun cancelFollowUp(questionId: String) {
        followUpJobs[questionId]?.cancel()
    }

    fun consumeFollowUpError() {
        _followUpError.value = null
    }

    fun deleteQuestion(id: String) {
        if (_isClearingHistory.value || !deletingQuestionIds.add(id)) return
        val runningAnalysis = analysisJob.takeIf { activeQuestionId == id || id in _retryingIds.value }
        val runningFollowUp = followUpJobs[id]
        if (runningAnalysis != null) cancelAnalysis()
        runningFollowUp?.cancel()
        viewModelScope.launch {
            try {
                val stopped = withTimeoutOrNull(HISTORY_STOP_TIMEOUT_MS) {
                    runningAnalysis?.join()
                    runningFollowUp?.join()
                    true
                } ?: false
                if (!stopped) {
                    _draftNotice.value = "题目任务仍在停止，请稍后重试删除"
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _draftNotice.value = "题目删除失败，请稍后重试"
            } finally {
                deletingQuestionIds.remove(id)
            }
        }
    }

    fun clearHistory() {
        if (_isClearingHistory.value) return
        // 新题入库与草稿交接完成前，数据库与草稿可能暂时引用同一批图片。
        if (_isAnalyzing.value && activeQuestionId == null && _retryingIds.value.isEmpty()) {
            _draftNotice.value = "新题正在保存，请稍候再清空历史"
            return
        }
        _isClearingHistory.value = true
        viewModelScope.launch {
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
                    _draftNotice.value = "题目任务仍在停止，请稍后重试清空历史"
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
                _draftNotice.value = "历史记录已清空"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _draftNotice.value = "历史记录清空失败，请稍后重试"
            } finally {
                _isClearingHistory.value = false
            }
        }
    }

    fun toggleFavorite(id: String) {
        if (_isClearingHistory.value || id in deletingQuestionIds) return
        viewModelScope.launch {
            try {
                repository.toggleFavorite(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _draftNotice.value = "收藏状态保存失败，请重试"
            }
        }
    }

    fun setHistoryQuery(query: String) {
        historyCoordinator.setQuery(query)
    }

    fun consumeAnalysisError() {
        _analysisError.value = null
    }

    fun consumeDraftNotice() {
        _draftNotice.value = null
    }

    fun saveApiKey(key: String, onDone: (String?) -> Unit) {
        settingsCoordinator.saveApiKey(key, onDone)
    }

    fun checkSavedConnection(onDone: (message: String, ok: Boolean) -> Unit) {
        settingsCoordinator.checkSavedConnection(onDone)
    }

    fun verifySavedModel(onDone: (message: String, ok: Boolean) -> Unit) {
        settingsCoordinator.verifySavedModel(onDone)
    }

    fun removeApiKey() {
        settingsCoordinator.removeApiKey()
    }

    fun saveModel(model: String) {
        settingsCoordinator.saveModel(model)
    }

    fun saveAnswerMode(mode: AnswerMode) {
        settingsCoordinator.saveAnswerMode(mode)
    }

    fun saveBaseUrl(url: String): Boolean = settingsCoordinator.saveBaseUrl(url)

    fun saveHistoryPreference(enabled: Boolean) {
        settingsCoordinator.saveHistoryPreference(enabled)
    }

    fun dismissModelMigrationNote() {
        settingsCoordinator.dismissModelMigrationNote()
    }

    fun saveThemeMode(mode: ThemeMode) {
        settingsCoordinator.saveThemeMode(mode)
    }

    fun saveCustomModelSupportsImages(enabled: Boolean) {
        settingsCoordinator.saveCustomModelSupportsImages(enabled)
    }

    fun saveCustomModelStreaming(enabled: Boolean) {
        settingsCoordinator.saveCustomModelStreaming(enabled)
    }

    fun testDraftConnection(
        baseUrl: String,
        rawApiKey: String,
        profileIdForExistingKey: String?,
        model: String,
        providerName: String,
        onDone: (DraftConnectionTestResult) -> Unit
    ) {
        settingsCoordinator.testDraftConnection(
            baseUrl = baseUrl,
            rawApiKey = rawApiKey,
            profileIdForExistingKey = profileIdForExistingKey,
            model = model,
            providerName = providerName,
            onDone = onDone
        )
    }

    fun fetchSavedModels(onDone: (models: List<String>, error: String?) -> Unit) {
        settingsCoordinator.fetchSavedModels(onDone)
    }

    fun selectProfile(profileId: String): Boolean = settingsCoordinator.selectProfile(profileId)

    fun upsertProfile(
        profile: ServiceProfile,
        newApiKey: String? = null,
        activate: Boolean = true,
        onError: ((String) -> Unit)? = null
    ): Boolean = settingsCoordinator.upsertProfile(profile, newApiKey, activate, onError)

    fun deleteProfile(profileId: String): Boolean = settingsCoordinator.deleteProfile(profileId)

    fun quickSwitchModel(profileId: String, model: String, supportsImages: Boolean? = null) {
        settingsCoordinator.quickSwitchModel(profileId, model, supportsImages)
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

    private fun startElapsedTicker(startedAt: Long) {
        stopElapsedTicker()
        elapsedJob = viewModelScope.launch {
            while (true) {
                _analysisElapsedMs.value = SystemClock.elapsedRealtime() - startedAt
                // The UI displays whole seconds; precise request timings are recorded separately.
                delay(1_000)
            }
        }
    }

    private fun stopElapsedTicker() {
        elapsedJob?.cancel()
        elapsedJob = null
    }

    private fun updateTask(task: AnalysisTaskState) {
        _analysisTask.value = task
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
            base.copy(status = status, stages = stages, preview = preview, errorMessage = error)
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
        private const val MAX_REASONING_PREVIEW = 4000
        private const val STREAM_UI_THROTTLE_MS = 60L
        private const val CHECKPOINT_INTERVAL_MS = 500L
        private const val HISTORY_STOP_TIMEOUT_MS = 5_000L
        private const val STOP_TIMEOUT_MS = 4_000L
    }
}
