package com.xjb.medicalquestionai.ui.screens

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import com.xjb.medicalquestionai.hasRepeatedJsonNullPrefix
import com.xjb.medicalquestionai.isJsonNullLiteral
import com.xjb.medicalquestionai.stripRepeatedJsonNullPrefix
import com.xjb.medicalquestionai.toReadablePlainText
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.xjb.medicalquestionai.AnalysisTaskState
import com.xjb.medicalquestionai.AnalysisTaskStatus
import com.xjb.medicalquestionai.FollowUpStreamState
import com.xjb.medicalquestionai.LifecycleStopEvent
import com.xjb.medicalquestionai.MainViewModel
import com.xjb.medicalquestionai.data.ImageStore
import com.xjb.medicalquestionai.StopPolicy
import com.xjb.medicalquestionai.StopReason
import com.xjb.medicalquestionai.WorkIdentity
import com.xjb.medicalquestionai.data.AnalysisResult
import com.xjb.medicalquestionai.data.AnswerMode
import com.xjb.medicalquestionai.data.FollowUp
import com.xjb.medicalquestionai.data.ModelCatalog
import com.xjb.medicalquestionai.data.Question
import com.xjb.medicalquestionai.data.QuestionType
import com.xjb.medicalquestionai.ui.components.AnalysisAnswerCard
import com.xjb.medicalquestionai.ui.components.AnalysisDetails
import com.xjb.medicalquestionai.ui.components.AnalysisWarningCard
import com.xjb.medicalquestionai.ui.components.AppTopBar
import com.xjb.medicalquestionai.ui.components.CaptureCompletenessCard
import com.xjb.medicalquestionai.ui.components.CollapsibleSection
import com.xjb.medicalquestionai.ui.components.ErrorBanner
import com.xjb.medicalquestionai.ui.components.InfoBanner
import com.xjb.medicalquestionai.ui.components.QuestionTypeChips
import com.xjb.medicalquestionai.ui.components.RecognizedQuestionCard
import com.xjb.medicalquestionai.ui.components.SectionCard
import com.xjb.medicalquestionai.ui.components.SeenOptionsCard
import com.xjb.medicalquestionai.ui.components.rememberFileImageRequest
import com.xjb.medicalquestionai.ui.components.QuestionImageViewer
import com.xjb.medicalquestionai.ui.components.QuickModelSwitcherSheet
import com.xjb.medicalquestionai.ui.openTopLevel
import com.xjb.medicalquestionai.ui.returnFromDetail
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private data class QuestionUiState(
    val loading: Boolean,
    val question: Question?
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResultScreen(
    questionId: String,
    viewModel: MainViewModel,
    navController: NavController
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val flow = remember(viewModel, questionId) { viewModel.questionFlow(questionId) }
    val questionState by produceState<QuestionUiState>(
        initialValue = QuestionUiState(loading = true, question = null),
        flow, lifecycleOwner
    ) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            flow.collect { value = QuestionUiState(loading = false, question = it) }
        }
    }
    val question = questionState.question
    val questionLoading = questionState.loading
    val task by viewModel.analysisTask.collectAsStateWithLifecycle()
    val inputEdits by viewModel.questionInputEdits.collectAsStateWithLifecycle()
    val retryingIds by viewModel.retryingIds.collectAsStateWithLifecycle()
    val analysisError by viewModel.analysisError.collectAsStateWithLifecycle()
    val isCancelling by viewModel.isCancelling.collectAsStateWithLifecycle()
    val sendingIds by viewModel.followUpSendingIds.collectAsStateWithLifecycle()
    val followUpError by viewModel.followUpError.collectAsStateWithLifecycle()
    val followUpStreams by viewModel.followUpStreams.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    val showJumpToBottom by remember {
        derivedStateOf { listState.canScrollForward && listState.firstVisibleItemIndex > 1 }
    }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var showEditDialog by remember { mutableStateOf(false) }
    var showModelSwitcher by remember { mutableStateOf(false) }
    var answerRevealed by rememberSaveable(questionId) { mutableStateOf(true) }
    var editSaving by remember { mutableStateOf(false) }
    var editError by remember { mutableStateOf<String?>(null) }
    var preparingNext by remember { mutableStateOf(false) }
    var nextError by remember { mutableStateOf<String?>(null) }
    var leavingResult by remember { mutableStateOf(false) }
    var followUpInput by rememberSaveable(questionId) { mutableStateOf("") }
    var attachImages by rememberSaveable(questionId) { mutableStateOf(false) }
    val activeRequestId = task?.takeIf { it.questionId == questionId && it.isActive }?.requestId
    val followUpRequestId = followUpStreams[questionId]?.requestId
    val workIdentity = WorkIdentity(activeRequestId, followUpRequestId)
    val latestWorkIdentity = rememberUpdatedState(workIdentity)

    DisposableEffect(lifecycleOwner, questionId) {
        val observer = LifecycleEventObserver { _, event ->
            val exit = when (event) {
                Lifecycle.Event.ON_DESTROY -> LifecycleStopEvent.DESTROY
                Lifecycle.Event.ON_STOP -> LifecycleStopEvent.STOP
                else -> LifecycleStopEvent.OTHER
            }
            val changing = context.findActivity()?.isChangingConfigurations == true
            if (StopPolicy.shouldStopOnLifecycle(exit, changing)) {
                viewModel.stopQuestionWorkAsync(
                    questionId,
                    if (exit == LifecycleStopEvent.DESTROY) StopReason.PAGE_EXIT else StopReason.BACKGROUND,
                    latestWorkIdentity.value
                )
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(9)
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addImagesToQuestion(questionId, uris) { message ->
                scope.launch { snackbarHostState.showSnackbar(message) }
            }
        }
    }

    val running = task?.takeIf { it.questionId == questionId && it.isActive }
    val taskFailed = task?.takeIf { it.questionId == questionId && it.status == AnalysisTaskStatus.FAILED }
    val taskCancelled = task?.takeIf { it.questionId == questionId && it.status == AnalysisTaskStatus.CANCELLED }
    val taskInterrupted = task?.takeIf { it.questionId == questionId && it.status == AnalysisTaskStatus.INTERRUPTED }
    val runningPreview = running?.preview
    val runningPreviewResult = remember(runningPreview) { runningPreview?.toResult() }
    val previewHasAnswer = runningPreviewResult?.hasAnswerPreview() == true
    val sendingFollowUp = followUpStreams[questionId]?.sending == true || questionId in sendingIds
    val savingInput = questionId in inputEdits
    val addingImages = savingInput && !editSaving
    val questionBusy = running != null || questionId in retryingIds || savingInput
    val canChangeQuestion = !questionBusy && !sendingFollowUp
    val canFollowUp = question?.result != null && !question.isAnswerStale && !questionBusy
    val openImagePicker = {
        imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    val followUpStream = followUpStreams[questionId]
    val messages by remember(viewModel, questionId, question?.answerRevision) {
        viewModel.followUps(questionId, question?.answerRevision ?: 0L)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty() && listState.layoutInfo.totalItemsCount > 0) {
            listState.animateScrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
        }
    }
    LaunchedEffect(followUpStream?.content?.length) {
        val total = listState.layoutInfo.totalItemsCount
        if (followUpStream?.sending == true && total > 0) {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            if (total - 1 - lastVisible <= 2) {
                listState.scrollToItem((total - 1).coerceAtLeast(0))
            }
        }
    }
    val questionDate = remember(question?.createdAt) {
        question?.let { SimpleDateFormat("MM月dd日 HH:mm", Locale.CHINA).format(Date(it.createdAt)) }
    }
    fun exitResult() {
        if (leavingResult || preparingNext || editSaving) return
        leavingResult = true
        scope.launch(Dispatchers.Main.immediate) {
            try {
                val outcome = viewModel.stopQuestionWork(questionId, StopReason.PAGE_EXIT, workIdentity)
                if (outcome.stopped && !outcome.ignored) {
                    viewModel.consumeAnalysisError()
                    navController.returnFromDetail()
                } else {
                    snackbarHostState.showSnackbar(outcome.message ?: "任务状态已变化，请重试返回")
                }
            } finally {
                leavingResult = false
            }
        }
    }
    BackHandler { exitResult() }

    Scaffold(
        topBar = {
            AppTopBar(
                title = "题目解析",
                subtitle = if (leavingResult) "正在停止任务…" else questionDate,
                onBack = { exitResult() },
                actions = {
                    if (question != null) {
                        TextButton(
                            enabled = !preparingNext && !leavingResult,
                            onClick = {
                                if (preparingNext || leavingResult) return@TextButton
                                preparingNext = true
                                nextError = null
                                scope.launch(Dispatchers.Main.immediate) {
                                    val outcome = viewModel.prepareNextQuestion(questionId, workIdentity)
                                    if (outcome.success && outcome.sessionId != null) {
                                        preparingNext = false
                                        navController.navigate(
                                            "camera?source=next_question&sessionId=${outcome.sessionId}"
                                        ) {
                                            popUpTo("result/{questionId}") { inclusive = true }
                                            launchSingleTop = true
                                        }
                                    } else {
                                        preparingNext = false
                                        nextError = outcome.message ?: "准备下一题失败，请重试"
                                    }
                                }
                            }
                        ) {
                            Icon(Icons.Outlined.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (preparingNext) "准备中…" else "下一题")
                        }
                        IconButton(onClick = { viewModel.toggleFavorite(questionId) }) {
                            Icon(
                                if (question.isFavorite) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                                contentDescription = if (question.isFavorite) "取消收藏" else "收藏"
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            if (question != null && question.result != null) {
                FollowUpInputBar(
                    value = followUpInput,
                    onValueChange = { followUpInput = it },
                    sending = sendingFollowUp,
                    enabled = canFollowUp,
                    attachAvailable = question.imagePaths.isNotEmpty(),
                    attachImages = attachImages,
                    onAttachChange = { attachImages = it },
                    onSend = {
                        val text = followUpInput.trim()
                        if (text.isNotEmpty() && !sendingFollowUp) {
                            viewModel.sendFollowUp(questionId, text, attachImages) {
                                if (followUpInput.trim() == text) followUpInput = ""
                            }
                        }
                    },
                    onStop = { viewModel.cancelFollowUp(questionId) }
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                questionLoading -> ResultLoadingSkeletonPage(statusText = "正在加载解析")
                question == null -> MissingQuestionCard(
                    onBack = { exitResult() },
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp)
                )
                else -> {
                    val q = question
                    val result = q.result
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().testTag("result-list"),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (running != null && previewHasAnswer && runningPreviewResult != null) {
                            item(key = "answer-preview", contentType = "answer-preview") {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    AnalysisAnswerCard(result = runningPreviewResult, compact = true)
                                    if (runningPreviewResult.recognizedQuestion.isNotBlank()) {
                                        RecognizedQuestionCard(runningPreviewResult)
                                    }
                                    if (runningPreviewResult.optionsSeen.isNotEmpty()) {
                                        SeenOptionsCard(runningPreviewResult)
                                    }
                                    if (runningPreviewResult.warnings.isNotEmpty()) {
                                        AnalysisWarningCard(runningPreviewResult.warnings)
                                    }
                                    Text(
                                        if (runningPreview?.isComplete != true) {
                                            "以上为预览答案，模型仍在核对完整性与格式，最终结果会自动替换。"
                                        } else {
                                            "以上为预览答案，已通过格式校验，正在等待最终结果。"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        if (running != null) {
                            item(key = "analysis-progress", contentType = "analysis-progress") {
                                // Timer ticks only invalidate this progress item, not the answer page.
                                val elapsedMs by viewModel.analysisElapsedMs.collectAsStateWithLifecycle()
                                AnalysisProgressCard(
                                    task = running,
                                    elapsedMs = elapsedMs,
                                    cancelling = isCancelling,
                                    showPreviewAnswer = !previewHasAnswer,
                                    previewComplete = runningPreview?.isComplete == true,
                                    onCancel = { viewModel.cancelAnalysis() }
                                )
                            }
                            if (!previewHasAnswer && result == null) {
                                item(key = "answer-skeleton", contentType = "answer-skeleton") {
                                    AnswerSkeletonCard()
                                }
                                item(key = "analysis-skeleton", contentType = "analysis-skeleton") {
                                    AnalysisSkeletonCard()
                                }
                            }
                        }
                        if (nextError != null) {
                            item(key = "next-error", contentType = "error") { ErrorBanner(nextError!!) }
                        }
                        if (analysisError != null) {
                            item(key = "analysis-error", contentType = "error") {
                                Column {
                                    ErrorBanner(analysisError!!, onDismiss = viewModel::consumeAnalysisError)
                                    if (analysisError!!.contains("密钥") || analysisError!!.contains("接口") || analysisError!!.contains("模型")) {
                                        TextButton(onClick = {
                                            viewModel.consumeAnalysisError()
                                            navController.openTopLevel("settings")
                                        }) { Text("前往服务设置") }
                                    }
                                }
                            }
                        }
                        if (addingImages) {
                            item(key = "adding-images", contentType = "status") {
                                InfoBanner("正在添加题目图片…")
                            }
                        }
                        val banner = resolveStatusBanner(q, taskFailed, taskCancelled, taskInterrupted, running == null)
                        if (banner != null && running == null && result == null) {
                            item(key = "status-without-answer", contentType = "status") {
                                ResultStatusBanner(
                                    tone = banner.tone,
                                    title = banner.title,
                                    message = banner.message,
                                    retryEnabled = canChangeQuestion,
                                    onRetry = { viewModel.retryAnalysis(questionId) },
                                    onSwitchModelRetry = { showModelSwitcher = true }
                                )
                            }
                        }
                        if (result != null && q.checkpoint != null) {
                            item(key = "previous-answer-notice", contentType = "notice") {
                                InfoBanner("本次重新解析未完成，下面保留的是上一次完整答案；未完成预览不作为正式答案，也不能用于追问。")
                            }
                        }
                        if (result == null && q.checkpoint != null) {
                            item(key = "checkpoint-notice", contentType = "notice") {
                                InfoBanner(
                                    when (q.status) {
                                        "failed" ->
                                            "未完成预览：解析失败，以下只保留已生成的部分内容，不是最终答案，不能追问、复制或分享。可点击“重新解析”重新请求。"
                                        else ->
                                            "未完成预览：离开页面时解析已停止，以下内容不是正式答案，不能追问、复制或分享。可点击“重新解析”重新请求。"
                                    }
                                )
                            }
                            item(key = "checkpoint-answer", contentType = "answer") { AnalysisAnswerCard(result = q.checkpoint, compact = true) }
                            if (q.checkpoint.recognizedQuestion.isNotBlank()) {
                                item(key = "checkpoint-question", contentType = "question") {
                                    RecognizedQuestionCard(q.checkpoint)
                                }
                            }
                            if (q.checkpoint.questionType == "single" || q.checkpoint.questionType == "multiple") {
                                item(key = "checkpoint-options", contentType = "options") {
                                    SeenOptionsCard(q.checkpoint)
                                }
                            }
                        }
                        if (result != null) {
                            if (q.isAnswerStale) {
                                item(key = "stale-answer-notice", contentType = "notice") {
                                    InfoBanner("题目已修改，当前显示的是修改前的旧答案；请点击“重新解析”生成对应新题目的答案。")
                                }
                            }
                            item(key = "answer", contentType = "answer") {
                                AnalysisAnswerCard(
                                    result = result,
                                    revealAnswer = answerRevealed,
                                    onToggleRevealAnswer = { answerRevealed = !answerRevealed }
                                )
                            }
                            if (result.needsCaptureCompletenessReview) {
                                item(key = "capture-completeness", contentType = "notice") {
                                    CaptureCompletenessCard(
                                        result = result,
                                        onAddImages = openImagePicker.takeIf { q.imagePaths.size < ImageStore.MAX_IMAGES },
                                        onEditQuestion = { showEditDialog = true },
                                        actionsEnabled = canChangeQuestion
                                    )
                                }
                            }
                            if (result.recognizedQuestion.isNotBlank()) {
                                item(key = "recognized-question", contentType = "question") {
                                    RecognizedQuestionCard(result)
                                }
                            }
                            if (result.questionType == "single" || result.questionType == "multiple") {
                                item(key = "seen-options", contentType = "options") {
                                    SeenOptionsCard(result)
                                }
                            }
                            item(key = "result-meta", contentType = "meta") { ResultMetaLine(q) }
                            if (result.warnings.isNotEmpty()) {
                                item(key = "answer-warnings", contentType = "warnings") { AnalysisWarningCard(result.warnings) }
                            }
                            if (q.imagePaths.isNotEmpty()) {
                                item(key = "question-images", contentType = "images") { QuestionImagesRow(q.imagePaths) }
                            }
                            item(key = "answer-details", contentType = "details") {
                                CollapsibleSection(
                                    title = "详细解析",
                                    subtitle = "选项分析 · 解题思路 · 知识点",
                                    initiallyExpanded = q.mode != AnswerMode.FAST.storageValue
                                ) {
                                    AnalysisDetails(result)
                                }
                            }
                            if (banner != null) {
                                item(key = "answer-status", contentType = "status") {
                                    ResultStatusBanner(
                                        tone = banner.tone,
                                        title = banner.title,
                                        message = banner.message,
                                        retryEnabled = canChangeQuestion,
                                        onRetry = { viewModel.retryAnalysis(questionId) },
                                        onSwitchModelRetry = { showModelSwitcher = true }
                                    )
                                }
                            }
                            item(key = "answer-actions", contentType = "actions") {
                                ResultActions(
                                    busy = !canChangeQuestion,
                                    addingImages = addingImages,
                                    canAddImages = q.imagePaths.size < ImageStore.MAX_IMAGES,
                                    onCopy = {
                                        val copyText = if (q.isAnswerStale) {
                                            "注意：题目已修改，本答案对应修改前的题目，尚未重新解析。\n${result.answerDisplay}"
                                        } else {
                                            result.answerDisplay
                                        }
                                        clipboard.setText(AnnotatedString(copyText))
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                if (q.isAnswerStale) "已复制旧答案，请留意题目已修改" else "答案已复制"
                                            )
                                        }
                                    },
                                    onShare = {
                                        val shareText = buildString {
                                            appendLine("医学拍题助手 · 解析结果")
                                            appendLine()
                                            appendLine("模式：${q.modeLabel} · 模型：${q.modelLabel}")
                                            result.metrics?.let { m ->
                                                appendLine(
                                                    "思考：${if (m.thinkingEnabled) "开启" else "关闭"} · " +
                                                        "传输：${if (m.streamed) "流式" else "非流式"} · " +
                                                        "结束原因：${m.finishReason.ifBlank { "未知" }} · " +
                                                        "保存：${m.saveStatus}"
                                                )
                                            }
                                            if (q.isAnswerStale) appendLine("注意：题目已修改，本答案对应修改前的题目，尚未重新解析。")
                                            if (result.recognizedQuestion.isNotBlank()) appendLine(result.recognizedQuestion)
                                            appendLine("答案：${result.answerDisplay}")
                                            result.reasoningSteps.forEachIndexed { index, step ->
                                                appendLine("${index + 1}. ${step.title}：${step.detail}")
                                            }
                                        }
                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, shareText)
                                        }
                                        try {
                                            context.startActivity(Intent.createChooser(intent, "分享解析"))
                                        } catch (_: ActivityNotFoundException) {
                                            scope.launch { snackbarHostState.showSnackbar("当前设备无法打开分享面板") }
                                        }
                                    },
                                    onEditQuestion = { showEditDialog = true },
                                    onAddImages = openImagePicker,
                                    onRetry = { viewModel.retryAnalysis(questionId) },
                                    onSwitchModelRetry = { showModelSwitcher = true }
                                )
                            }
                            followUpItems(
                                    messages = messages,
                                    stream = followUpStream,
                                    sending = sendingFollowUp,
                                    error = followUpError,
                                    onCopyMessage = { copyText ->
                                        clipboard.setText(AnnotatedString(copyText))
                                        scope.launch { snackbarHostState.showSnackbar("已复制追问内容") }
                                    },
                                    onStop = { viewModel.cancelFollowUp(questionId) },
                                    onDismissError = { viewModel.consumeFollowUpError() }
                                )
                        } else if (running == null) {
                            if (banner == null) {
                                item(key = "empty-result", contentType = "empty") {
                                    EmptyResultCard(
                                        retryEnabled = canChangeQuestion,
                                        onRetry = { viewModel.retryAnalysis(questionId) }
                                    )
                                }
                            }
                            if (q.questionText.isNotBlank() && q.checkpoint?.recognizedQuestion.isNullOrBlank()) {
                                item(key = "saved-question-text", contentType = "question") {
                                    SectionCard(title = "原题文字") { Text(q.questionText) }
                                }
                            }
                            if (q.imagePaths.isNotEmpty()) {
                                item(key = "saved-question-images", contentType = "images") {
                                    QuestionImagesRow(q.imagePaths)
                                }
                            }
                            item(key = "input-actions", contentType = "actions") {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { showEditDialog = true },
                                        enabled = canChangeQuestion,
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) { Text("修改题干") }
                                    OutlinedButton(
                                        onClick = openImagePicker,
                                        enabled = canChangeQuestion && q.imagePaths.size < ImageStore.MAX_IMAGES,
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) { Text(if (addingImages) "正在添加…" else "补充图片") }
                                }
                            }
                        }
                        item(key = "result-end", contentType = "spacer") { Spacer(Modifier.height(8.dp)) }
                    }
                    if (showJumpToBottom) {
                        FilledTonalMiniButton(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(16.dp),
                            onClick = {
                                scope.launch {
                                    listState.animateScrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showModelSwitcher && question != null) {
        QuickModelSwitcherSheet(
            settings = settings,
            title = "选择模型并重新解析",
            onSelectProfile = { profile ->
                showModelSwitcher = false
                viewModel.selectProfile(profile.id)
                viewModel.retryAnalysis(questionId, overrideProfileId = profile.id)
            },
            onSelectModel = { profileId, modelId, supportsImg ->
                showModelSwitcher = false
                viewModel.quickSwitchModel(profileId, modelId, supportsImg)
                viewModel.retryAnalysis(
                    questionId,
                    overrideProfileId = profileId,
                    overrideModel = modelId
                )
            },
            onSelectMode = { mode ->
                showModelSwitcher = false
                viewModel.saveAnswerMode(mode)
                viewModel.retryAnalysis(questionId, overrideMode = mode)
            },
            onManageServices = { navController.openTopLevel("settings") },
            onDismiss = { showModelSwitcher = false }
        )
    }

    if (showEditDialog && question != null) {
        EditQuestionDialog(
            initialText = question.questionText,
            initialType = QuestionType.fromStorage(question.questionType),
            hasImages = question.imagePaths.isNotEmpty(),
            retrying = running != null || editSaving,
            error = editError,
            onDismiss = {
                if (!editSaving) {
                    showEditDialog = false
                    editError = null
                }
            },
            onConfirm = { text, type ->
                editSaving = true
                editError = null
                viewModel.updateQuestionTextAndRetry(
                    id = questionId,
                    newText = text,
                    newType = type,
                    onSaved = {
                        editSaving = false
                        showEditDialog = false
                    },
                    onError = { message ->
                        editSaving = false
                        editError = message
                    }
                )
            }
        )
    }

}

@Composable
private fun AnalysisProgressCard(
    task: AnalysisTaskState,
    elapsedMs: Long,
    cancelling: Boolean,
    showPreviewAnswer: Boolean,
    previewComplete: Boolean,
    onCancel: () -> Unit
) {
    val elapsedSeconds = (elapsedMs / 1000L).coerceAtLeast(0L)
    val currentIndex = when (task.status) {
        AnalysisTaskStatus.PREPARING -> 0
        AnalysisTaskStatus.UPLOADING -> 1
        AnalysisTaskStatus.WAITING -> 2
        AnalysisTaskStatus.RECEIVING -> 3
        AnalysisTaskStatus.VALIDATING -> 4
        else -> 0
    }
    val previewResult = task.preview?.toResult()
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    "正在解析 · ${task.mode.label}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.weight(1f))
                Text("已耗时 ${elapsedSeconds}s", style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "通常需要 10–30 秒",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium
            )
            if (previewComplete || elapsedSeconds >= 20) {
                Spacer(Modifier.height(4.dp))
                Text(
                    if (previewComplete) "预览答案已生成，正在核对完整性与格式…"
                    else "仍在等待模型响应，请保持网络连接；可以取消后重试。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(12.dp))
            ProgressStageLabels.forEachIndexed { index, label ->
                StageRow(
                    index = index,
                    label = label,
                    current = index == currentIndex,
                    done = index < currentIndex
                )
            }
            if (showPreviewAnswer && previewResult != null && previewResult.hasAnswerPreview()) {
                Spacer(Modifier.height(12.dp))
                AnalysisAnswerCard(result = previewResult, compact = true)
            } else if (showPreviewAnswer && previewResult != null && previewResult.recognizedQuestion.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "已识别题干，正在生成答案…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    previewResult.recognizedQuestion,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            if (task.reasoningPreview.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                CollapsibleSection(
                    title = "思考过程（预览）",
                    subtitle = "思考内容可能不完整，仅用于观察进度"
                ) {
                    Text(
                        task.reasoningPreview.take(MaxReasoningPreviewChars),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (task.reasoningPreview.length > MaxReasoningPreviewChars) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "…已截断，完整思考不写入结果",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = onCancel,
                enabled = !cancelling,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                if (cancelling) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("正在取消…")
                } else {
                    Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("取消解析")
                }
            }
        }
    }
}

private val ProgressStageLabels = listOf(
    "准备图片",
    "上传题目",
    "等待模型响应",
    "接收答案",
    "核对答案"
)

private const val MaxReasoningPreviewChars = 1600
private const val MaxFollowUpReasoningChars = 1200

@Composable
private fun StageRow(index: Int, label: String, current: Boolean, done: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val circleColor = when {
            done -> MaterialTheme.colorScheme.primary
            current -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.surfaceVariant
        }
        val contentColor = when {
            done || current -> MaterialTheme.colorScheme.onPrimary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        Box(
            modifier = Modifier
                .size(22.dp)
                .background(circleColor, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (done) {
                Icon(Icons.Outlined.Check, contentDescription = null, tint = contentColor, modifier = Modifier.size(13.dp))
            } else {
                Text("${index + 1}", style = MaterialTheme.typography.labelSmall, color = contentColor)
            }
        }
        Spacer(Modifier.width(9.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
            color = if (current) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.weight(1f))
        if (current) {
            Text("进行中", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

private data class StatusBannerModel(
    val tone: BannerTone,
    val title: String,
    val message: String
)

private enum class BannerTone { ERROR, WARNING, INFO }

private fun resolveStatusBanner(
    question: Question,
    taskFailed: AnalysisTaskState?,
    taskCancelled: AnalysisTaskState?,
    taskInterrupted: AnalysisTaskState?,
    noRunningTask: Boolean
): StatusBannerModel? = when (question.status) {
    "failed" -> StatusBannerModel(
        BannerTone.ERROR,
        "解析失败",
        question.errorMessage ?: taskFailed?.errorMessage ?: "请检查网络与 API 设置后重新解析。"
    )
    "cancelled" -> StatusBannerModel(
        BannerTone.INFO,
        "已取消本次解析",
        if (taskCancelled != null) "这次取消不会影响已保存的旧结果。" else "可以重新解析这道题。"
    )
    "interrupted" -> StatusBannerModel(
        BannerTone.WARNING,
        "上次解析被中断",
        "应用退出或任务结束后解析未完成，可以重新解析；旧结果会保留。"
    )
    "analyzing", "receiving", "validating", "preparing", "uploading" -> if (noRunningTask) StatusBannerModel(
        BannerTone.WARNING,
        "解析任务未在运行",
        "上次解析没有完成。点击“重新解析”重新发起请求。"
    ) else null
    else -> taskFailed?.let {
        StatusBannerModel(BannerTone.ERROR, "重新解析失败", it.errorMessage?.ifBlank { "旧结果已保留，可稍后重试。" } ?: "旧结果已保留，可稍后重试。")
    } ?: taskInterrupted?.let {
        StatusBannerModel(BannerTone.WARNING, "重新解析被中断", "旧结果已保留，可以再次重新解析。")
    }
}

@Composable
private fun ResultStatusBanner(
    tone: BannerTone,
    title: String,
    message: String,
    retryEnabled: Boolean,
    onRetry: () -> Unit,
    onSwitchModelRetry: () -> Unit
) {
    val container = when (tone) {
        BannerTone.ERROR -> MaterialTheme.colorScheme.errorContainer
        BannerTone.WARNING -> MaterialTheme.colorScheme.tertiaryContainer
        BannerTone.INFO -> MaterialTheme.colorScheme.surfaceVariant
    }
    val onContainer = when (tone) {
        BannerTone.ERROR -> MaterialTheme.colorScheme.onErrorContainer
        BannerTone.WARNING -> MaterialTheme.colorScheme.onTertiaryContainer
        BannerTone.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = container,
        shape = MaterialTheme.shapes.large
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = onContainer)
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = onContainer)
            }
            Spacer(Modifier.height(6.dp))
            Text(message, style = MaterialTheme.typography.bodySmall, color = onContainer)
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onRetry,
                    enabled = retryEnabled,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("重新解析")
                }
                OutlinedButton(
                    onClick = onSwitchModelRetry,
                    enabled = retryEnabled,
                    modifier = Modifier.height(48.dp)
                ) {
                    Icon(Icons.Outlined.SwapHoriz, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("换模型")
                }
            }
        }
    }
}

@Composable
private fun ResultMetaLine(question: Question) {
    val duration = if (question.durationMs > 0) {
        String.format(Locale.CHINA, "%.1f s", question.durationMs / 1000f)
    } else {
        null
    }
    val metrics = question.result?.metrics
    val requestModel = metrics?.requestModel?.takeIf { it.isNotBlank() } ?: question.model
    val responseModel = metrics?.responseModel.orEmpty()
    val modelLabel = if (responseModel.isNotBlank() && responseModel != requestModel) {
        "${ModelCatalog.displayName(requestModel)}（$responseModel）"
    } else {
        ModelCatalog.displayName(requestModel)
    }
    Text(
        listOfNotNull(question.modeLabel, modelLabel, duration)
            .filter { it.isNotBlank() }.joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp)
    )
}

@Composable
private fun QuestionImagesRow(paths: List<String>) {
    var viewingIndex by remember { mutableStateOf<Int?>(null) }
    SectionCard(title = "原题图片") {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(paths, key = { index, path -> "$index:$path" }, contentType = { _, _ -> "image" }) { index, path ->
                AsyncImage(
                    model = rememberFileImageRequest(path),
                    contentDescription = "题目图片",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(96.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                        .clickable { viewingIndex = index }
                )
            }
        }
    }
    viewingIndex?.let { index ->
        QuestionImageViewer(paths = paths, initialIndex = index, onDismiss = { viewingIndex = null })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultActions(
    busy: Boolean,
    addingImages: Boolean,
    canAddImages: Boolean,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onEditQuestion: () -> Unit,
    onAddImages: () -> Unit,
    onRetry: () -> Unit,
    onSwitchModelRetry: () -> Unit
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Button(
            onClick = onCopy,
            modifier = Modifier.heightIn(min = 44.dp),
            contentPadding = PaddingValues(horizontal = 14.dp)
        ) {
            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
            Text("复制答案")
        }
        OutlinedButton(
            onClick = onShare,
            modifier = Modifier.heightIn(min = 44.dp),
            contentPadding = PaddingValues(horizontal = 14.dp)
        ) {
            Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
            Text("分享")
        }
        OutlinedButton(
            onClick = onEditQuestion,
            enabled = !busy,
            modifier = Modifier.heightIn(min = 44.dp),
            contentPadding = PaddingValues(horizontal = 14.dp)
        ) {
            Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
            Text("修改题干")
        }
        OutlinedButton(
            onClick = onAddImages,
            enabled = !busy && canAddImages,
            modifier = Modifier.heightIn(min = 44.dp),
            contentPadding = PaddingValues(horizontal = 14.dp)
        ) {
            if (addingImages) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(17.dp))
            }
            Spacer(Modifier.width(6.dp))
            Text(if (addingImages) "正在添加…" else "补充图片")
        }
        OutlinedButton(
            onClick = onRetry,
            enabled = !busy,
            modifier = Modifier.heightIn(min = 44.dp),
            contentPadding = PaddingValues(horizontal = 14.dp)
        ) {
            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
            Text("重新解析")
        }
        OutlinedButton(
            onClick = onSwitchModelRetry,
            enabled = !busy,
            modifier = Modifier.heightIn(min = 44.dp),
            contentPadding = PaddingValues(horizontal = 14.dp)
        ) {
            Icon(Icons.Outlined.SwapHoriz, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
            Text("换模型重答")
        }
    }
}

@Composable
private fun MissingQuestionCard(onBack: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(36.dp)
            )
            Spacer(Modifier.height(10.dp))
            Text("题目不存在或已删除", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                "可能已在历史记录中删除。返回首页后可以重新拍题解析。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onBack,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) { Text("返回首页") }
        }
    }
}

@Composable
private fun EmptyResultCard(retryEnabled: Boolean, onRetry: () -> Unit) {
    Column {
        InfoBanner("这道题暂时没有解析内容。可以检查 API 设置和网络后重新解析。")
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = onRetry,
            enabled = retryEnabled,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
            Text("重新解析")
        }
    }
}

@Composable
private fun FollowUpInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    sending: Boolean,
    enabled: Boolean,
    attachAvailable: Boolean,
    attachImages: Boolean,
    onAttachChange: (Boolean) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    Surface(
        tonalElevation = 0.dp,
        shadowElevation = 2.dp,
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            if (enabled && (attachAvailable || (value.isBlank() && !sending))) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (attachAvailable) {
                        item(key = "attach-images", contentType = "attach-images") {
                            FilterChip(
                                selected = attachImages,
                                onClick = { onAttachChange(!attachImages) },
                                enabled = !sending,
                                label = { Text("附带原图") }
                            )
                        }
                    }
                    if (value.isBlank() && !sending) {
                        items(QUICK_FOLLOW_UPS, key = { it }, contentType = { "quick-question" }) { quick ->
                            SuggestionChip(onClick = { onValueChange(quick) }, label = { Text(quick) })
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.weight(1f),
                    enabled = enabled,
                    placeholder = {
                        Text(
                            when {
                                !enabled -> "解析完成后可继续追问…"
                                sending -> "老师正在回答…可先输入下一问"
                                else -> "追问这道题…"
                            }
                        )
                    },
                    minLines = 1,
                    maxLines = 4,
                    shape = MaterialTheme.shapes.large
                )
                Spacer(Modifier.width(8.dp))
                if (sending) {
                    Button(
                        onClick = onStop,
                        modifier = Modifier.size(48.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                    ) {
                        Icon(Icons.Outlined.Stop, contentDescription = "停止生成", modifier = Modifier.size(20.dp))
                    }
                } else {
                    Button(
                        onClick = onSend,
                        enabled = enabled && value.isNotBlank(),
                        modifier = Modifier.size(48.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "发送追问", modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

private fun LazyListScope.followUpItems(
    messages: List<FollowUp>,
    stream: FollowUpStreamState?,
    sending: Boolean,
    error: String?,
    onCopyMessage: (String) -> Unit,
    onStop: () -> Unit,
    onDismissError: () -> Unit
) {
    item(key = "follow_up_header", contentType = "follow_up_header") {
        SectionCard(title = "继续追问") {}
    }
    items(messages, key = { "follow_up_${it.id}" }, contentType = { "follow_up_message" }) { message ->
        FollowUpBubble(message, onCopy = onCopyMessage)
    }
    if (sending || stream?.sending == true) {
        item(key = "follow_up_stream", contentType = "follow_up_stream") {
        if (stream != null && stream.sending) {
            FollowUpStreamBubble(stream = stream, onStop = onStop)
        } else if (sending) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    "老师正在回答…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        }
    }
    if (error != null) {
        item(key = "follow_up_error", contentType = "follow_up_error") {
            Column {
            ErrorBanner(error)
            TextButton(onClick = onDismissError) { Text("知道了") }
            }
        }
    }
}

@Composable
private fun FollowUpStreamBubble(stream: FollowUpStreamState, onStop: () -> Unit) {
    var reasoningExpanded by rememberSaveable(stream.questionId) { mutableStateOf(false) }
    val readableContent = remember(stream.content) { stream.content.toReadablePlainText() }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 4.dp, bottomEnd = 14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                if (stream.content.isBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(7.dp))
                        Text(
                            if (stream.reasoningPreview.isNotBlank()) "正在思考…" else "正在生成回答…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Text(
                        "$readableContent ▍",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (stream.reasoningPreview.isNotBlank()) {
                    Spacer(Modifier.height(5.dp))
                    TextButton(
                        onClick = { reasoningExpanded = !reasoningExpanded },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                    ) {
                        Text(
                            if (reasoningExpanded) "收起思考过程" else "查看思考过程（预览）",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    if (reasoningExpanded) {
                        Text(
                            stream.reasoningPreview.take(MaxFollowUpReasoningChars),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                        )
                        if (stream.reasoningPreview.length > MaxFollowUpReasoningChars) {
                            Text(
                                "…已截断",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = onStop, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                    Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("停止生成", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun FollowUpBubble(item: FollowUp, onCopy: (String) -> Unit) {
    val isUser = item.role == "user"
    val readableContent = remember(item.content, isUser) {
        when {
            item.content.isJsonNullLiteral() -> "（本次回答为空，请重试）"
            !isUser && item.content.hasRepeatedJsonNullPrefix() ->
                "（这条旧回答含异常 null 前缀，已从追问上下文隔离）\n" +
                    item.content.stripRepeatedJsonNullPrefix().toReadablePlainText()
            else -> item.content.toReadablePlainText()
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 14.dp,
                topEnd = 14.dp,
                bottomStart = if (isUser) 14.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 14.dp
            ),
            color = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                SelectionContainer {
                    Text(
                        readableContent,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!isUser && readableContent.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (item.usage.isAvailable) {
                            Text(
                                "用量 ${item.usage.totalTokens} tokens",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                        IconButton(
                            onClick = { onCopy(readableContent) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.Outlined.ContentCopy,
                                contentDescription = "复制追问回答",
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun FilledTonalMiniButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.size(48.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 4.dp
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                Icons.Outlined.ExpandMore,
                contentDescription = "回到底部",
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun EditQuestionDialog(
    initialText: String,
    initialType: QuestionType,
    hasImages: Boolean,
    retrying: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: (String, QuestionType) -> Unit
) {
    var text by remember(initialText) { mutableStateOf(initialText) }
    var type by remember(initialType) { mutableStateOf(initialType) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改题目后重新解析") },
        text = {
            Column {
                if (!error.isNullOrBlank()) {
                    Text(
                        error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.height(8.dp))
                }
                QuestionTypeChips(
                    selected = type,
                    onSelected = { type = it },
                    enabled = !retrying
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    minLines = 5,
                    maxLines = 10,
                    placeholder = {
                        if (hasImages) Text("可选：补充文字描述或限定词…")
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(text, type) },
                enabled = (text.isNotBlank() || hasImages) && !retrying
            ) { Text("保存并重新解析") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private val QUICK_FOLLOW_UPS = listOf(
    "排除其他选项",
    "高频考点总结",
    "梳理鉴别要点",
    "编个记忆口诀",
    "解释关键概念",
    "举一反三出题"
)

private fun AnalysisResult.hasAnswerPreview(): Boolean =
    status == "answered" && (answer.isNotEmpty() || answerText.isNotBlank())
