package com.xjb.medicalquestionai

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.xjb.medicalquestionai.data.AnswerMode
import com.xjb.medicalquestionai.data.AppSettings
import com.xjb.medicalquestionai.data.CaptureTarget
import com.xjb.medicalquestionai.data.DraftImage
import com.xjb.medicalquestionai.data.FollowUp
import com.xjb.medicalquestionai.data.ImageCropResult
import com.xjb.medicalquestionai.data.ImageEditPolicy
import com.xjb.medicalquestionai.data.ImageStore
import com.xjb.medicalquestionai.data.PendingImageReview
import com.xjb.medicalquestionai.data.Question
import com.xjb.medicalquestionai.data.QuestionDraft
import com.xjb.medicalquestionai.data.QuestionType
import com.xjb.medicalquestionai.data.ServiceProfile
import com.xjb.medicalquestionai.data.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val runtime = (application as MedicalQuestionApplication).analysisRuntime
    private val repository = runtime.repository
    private val followUpRepository = runtime.followUpRepository
    private val imageStore = runtime.imageStore
    private val settingsRepository = runtime.settingsRepository
    private val client = runtime.client

    val settings: StateFlow<AppSettings> = runtime.settings

    private val _draft = MutableStateFlow(QuestionDraft(sessionId = UUID.randomUUID().toString()))
    val draft: StateFlow<QuestionDraft> = _draft.asStateFlow()

    private val _parkedDraft = MutableStateFlow<QuestionDraft?>(null)
    val parkedDraft: StateFlow<QuestionDraft?> = _parkedDraft.asStateFlow()

    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    val isAnalyzing: StateFlow<Boolean> = runtime.isAnalyzing
    val isCancelling: StateFlow<Boolean> = runtime.isCancelling
    val analysisError: StateFlow<String?> = runtime.analysisError
    val analysisTask: StateFlow<AnalysisTaskState?> = runtime.analysisTask
    val analysisElapsedMs: StateFlow<Long> = runtime.analysisElapsedMs
    val taskBanner: StateFlow<TaskBannerState?> = runtime.taskBanner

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

    val retryingIds: StateFlow<Set<String>> = runtime.retryingIds
    val questionInputEdits: StateFlow<Set<String>> = runtime.questionInputEdits
    val isClearingHistory: StateFlow<Boolean> = runtime.isClearingHistory
    val followUpStreams: StateFlow<Map<String, FollowUpStreamState>> = runtime.followUpStreams
    val followUpSendingIds: StateFlow<Set<String>> = runtime.followUpSendingIds
    val followUpError: StateFlow<String?> = runtime.followUpError

    private val nextQuestionPreparing = AtomicBoolean(false)

    private val historyCoordinator = HistoryCoordinator(repository, settingsRepository.settings, viewModelScope)

    val historyQuery: StateFlow<String> = historyCoordinator.query
    val history: StateFlow<HistoryResults?> = historyCoordinator.history
    val hasStoredQuestions: StateFlow<Boolean> = historyCoordinator.hasStoredQuestions

    suspend fun exportHistoryText(): String? = historyCoordinator.exportText()

    private val _imageEditsInFlight = MutableStateFlow<Set<String>>(emptySet())
    val imageEditsInFlightIds: StateFlow<Set<String>> = _imageEditsInFlight.asStateFlow()

    private fun tryBeginImageEdit(id: String): Boolean {
        val previous = _imageEditsInFlight.getAndUpdate { if (id in it) it else it + id }
        return id !in previous
    }

    private fun finishImageEdit(id: String) {
        _imageEditsInFlight.update { it - id }
    }

    fun dismissTaskBanner() = runtime.dismissTaskBanner()

    fun stopTaskBanner() = runtime.stopTaskBanner()

    fun setAppInForeground(inForeground: Boolean) = runtime.setAppInForeground(inForeground)

    fun setVisibleResultQuestionId(questionId: String?) = runtime.setVisibleResultQuestionId(questionId)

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
    ): StopOutcome = runtime.stopQuestionWork(questionId, reason, identity, timeoutMs)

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
            runtime.consumeAnalysisError()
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
        runtime.consumeAnalysisError()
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
        if (isAnalyzing.value) {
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
        if (isAnalyzing.value || id in _imageEditsInFlight.value) return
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
        if (isAnalyzing.value) {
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
        if (isAnalyzing.value) {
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
     * 点击解析后先把任务落库并立即导航到结果页，网络请求在 Application 级 AnalysisRuntime 中继续跑。
     * 如果建任务失败，停留首页并保留草稿。
     */
    fun startAnalysis(onNavigate: (String) -> Unit) {
        runtime.startAnalysis(
            snapshot = _draft.value,
            isImporting = _isImporting.value,
            hasImageEditsInFlight = _imageEditsInFlight.value.isNotEmpty(),
            onDraftAccepted = {
                _draft.value = QuestionDraft(sessionId = UUID.randomUUID().toString())
                _pendingImageReview.value = null
            },
            onNavigate = onNavigate
        )
    }

    fun cancelAnalysis() = runtime.cancelAnalysis()

    fun retryAnalysis(
        id: String,
        overrideMode: AnswerMode? = null,
        overrideProfileId: String? = null,
        overrideModel: String? = null,
        onSuccess: (() -> Unit)? = null
    ) = runtime.retryAnalysis(id, overrideMode, overrideProfileId, overrideModel, onSuccess)

    fun updateQuestionTextAndRetry(
        id: String,
        newText: String,
        newType: QuestionType? = null,
        onSaved: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) = runtime.updateQuestionTextAndRetry(id, newText, newType, onSaved, onError)

    fun addImagesToQuestion(id: String, uris: List<Uri>, onDone: (String) -> Unit) =
        runtime.addImagesToQuestion(id, uris, onDone)

    fun sendFollowUp(questionId: String, text: String, attachImages: Boolean, onAccepted: (() -> Unit)? = null) =
        runtime.sendFollowUp(questionId, text, attachImages, onAccepted)

    fun cancelFollowUp(questionId: String) = runtime.cancelFollowUp(questionId)

    fun consumeFollowUpError() = runtime.consumeFollowUpError()

    fun deleteQuestion(id: String) = runtime.deleteQuestion(id) { _draftNotice.value = it }

    fun clearHistory() = runtime.clearHistory { _draftNotice.value = it }

    fun toggleFavorite(id: String) = runtime.toggleFavorite(id) { _draftNotice.value = it }

    fun setHistoryQuery(query: String) {
        historyCoordinator.setQuery(query)
    }

    fun consumeAnalysisError() = runtime.consumeAnalysisError()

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

    companion object {
        private const val STOP_TIMEOUT_MS = 4_000L
    }
}
