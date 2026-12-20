package com.xjb.medicalquestionai.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.xjb.medicalquestionai.MainViewModel
import com.xjb.medicalquestionai.data.DraftImage
import com.xjb.medicalquestionai.data.ImageStore
import com.xjb.medicalquestionai.data.ModelCatalog
import com.xjb.medicalquestionai.ui.components.ActiveModelPill
import com.xjb.medicalquestionai.ui.components.AnswerModeSelector
import com.xjb.medicalquestionai.ui.components.AppTopBar
import com.xjb.medicalquestionai.ui.components.ErrorBanner
import com.xjb.medicalquestionai.ui.components.QuestionTypeChips
import com.xjb.medicalquestionai.ui.components.QuickModelSwitcherSheet
import com.xjb.medicalquestionai.ui.components.SectionCard
import com.xjb.medicalquestionai.ui.components.formatBytes
import com.xjb.medicalquestionai.ui.components.rememberFileImageRequest
import com.xjb.medicalquestionai.ui.openDetail
import com.xjb.medicalquestionai.ui.openTopLevel
import com.xjb.medicalquestionai.ui.theme.BrandCyan
import com.xjb.medicalquestionai.ui.theme.BrandGradient
import com.xjb.medicalquestionai.ui.theme.BrandGradientEnd
import com.xjb.medicalquestionai.ui.theme.BrandMint
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewQuestionScreen(
    viewModel: MainViewModel,
    navController: NavController
) {
    val draft by viewModel.draft.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val analyzing by viewModel.isAnalyzing.collectAsStateWithLifecycle()
    val isImporting by viewModel.isImporting.collectAsStateWithLifecycle()
    val editsInFlight by viewModel.imageEditsInFlightIds.collectAsStateWithLifecycle()
    val analysisError by viewModel.analysisError.collectAsStateWithLifecycle()
    val notice by viewModel.draftNotice.collectAsStateWithLifecycle()
    val parkedDraft by viewModel.parkedDraft.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var editingImageId by remember { mutableStateOf<String?>(null) }
    var editingImageStartInCrop by remember { mutableStateOf(false) }
    var textExpanded by rememberSaveable { mutableStateOf(false) }
    var showModelSwitcher by remember { mutableStateOf(false) }
    val editingImage = editingImageId?.let { id -> draft.images.firstOrNull { it.id == id } }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(ImageStore.MAX_IMAGES)
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.addImages(uris)
    }

    LaunchedEffect(notice) {
        notice?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeDraftNotice()
        }
    }

    val imageUnsupported = draft.images.isNotEmpty() && !settings.modelSupportsImages
    val fallbackVisionProfile = remember(settings.serviceProfiles, settings.activeProfileId) {
        settings.serviceProfiles.firstOrNull {
            it.id != settings.activeProfileId && it.apiKeyConfigured && it.supportsImages
        }
    }
    val submitBlockedReason = when {
        isImporting -> "正在导入图片…"
        editsInFlight.isNotEmpty() -> "正在处理图片…"
        draft.text.isBlank() && draft.images.isEmpty() -> "未添加图片或文字"
        !settings.apiKeyConfigured -> "未配置密钥"
        imageUnsupported -> "当前模型不支持图片，请切换支持图片的模型"
        analyzing -> "正在解析…"
        else -> null
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = "医学拍题",
                subtitle = "把每一道题，学明白"
            )
        },
        bottomBar = {
            AnimatedVisibility(
                visible = draft.images.isNotEmpty() || draft.text.isNotBlank() || analyzing,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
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
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    if (submitBlockedReason != null && !analyzing &&
                        (draft.text.isNotBlank() || draft.images.isNotEmpty())
                    ) {
                        Text(
                            submitBlockedReason,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    Button(
                        onClick = {
                            viewModel.startAnalysis { questionId ->
                                editingImageId = null
                                textExpanded = false
                                navController.navigate("result/$questionId") { launchSingleTop = true }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        enabled = submitBlockedReason == null,
                        shape = MaterialTheme.shapes.large,
                        colors = ButtonDefaults.buttonColors(
                            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f)
                        )
                    ) {
                        if (analyzing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("正在解析…")
                        } else {
                            Text(
                                if (draft.text.isBlank() && draft.images.isEmpty()) "添加题目后开始解析" else "开始解析",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "AI 辅助学习 · 请结合教材核对",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    )
                }
            }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "camera-entry", contentType = "camera-entry") {
                CameraHeroCard(
                    enabled = draft.images.size < ImageStore.MAX_IMAGES && !analyzing && !isImporting,
                    compact = draft.images.isNotEmpty(),
                    onClick = {
                        navController.openDetail("camera?source=home&sessionId=${draft.sessionId}")
                    },
                    onImportGallery = {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                )
            }

            item(key = "active-model-pill", contentType = "model-pill") {
                ActiveModelPill(
                    settings = settings,
                    enabled = !analyzing,
                    onClick = { showModelSwitcher = true }
                )
            }

            if (parkedDraft != null) {
                item(key = "parked-draft", contentType = "notice") {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "有未提交的暂存草稿",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { viewModel.restoreParkedDraft() }) {
                                Text("恢复草稿")
                            }
                            TextButton(onClick = { viewModel.clearParkedDraft() }) {
                                Text("清空", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }

            if (analysisError != null) {
                item(key = "analysis-error", contentType = "error") {
                    ErrorBanner(analysisError!!, onDismiss = viewModel::consumeAnalysisError)
                }
            }

            item(key = "draft-images", contentType = "images") {
                SectionCard(title = "题目图片") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = {
                                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            enabled = draft.images.size < ImageStore.MAX_IMAGES && !analyzing && !isImporting
                        ) {
                            Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("相册导入")
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            "${draft.images.size}/${ImageStore.MAX_IMAGES} 张",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (draft.images.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(draft.images, key = { it.id }, contentType = { "draft-image" }) { image ->
                                DraftImagePreview(
                                    image = image,
                                    index = draft.images.indexOfFirst { it.id == image.id } + 1,
                                    enabled = !analyzing && image.id !in editsInFlight,
                                    onOpen = {
                                        editingImageStartInCrop = false
                                        editingImageId = image.id
                                    },
                                    onCrop = {
                                        editingImageStartInCrop = true
                                        editingImageId = image.id
                                    },
                                    onRemove = { viewModel.removeImage(image.id) }
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "共 ${draft.images.size} 张 · 约 ${formatBytes(draft.images.sumOf { it.sizeBytes })}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (isImporting) {
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("正在处理图片……", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            if (imageUnsupported) {
                item(key = "unsupported-images", contentType = "notice") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.Top) {
                                Icon(
                                    Icons.Outlined.WarningAmber,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "当前模型 ${settings.modelLabel} 不支持图片，已选择 ${draft.images.size} 张图片不会丢失。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (settings.isDeepSeekOfficial) {
                                    TextButton(onClick = {
                                        viewModel.quickSwitchModel(
                                            settings.activeProfileId,
                                            ModelCatalog.FLASH.id,
                                            true
                                        )
                                    }) { Text("切到 DeepSeek Flash") }
                                } else if (fallbackVisionProfile != null) {
                                    TextButton(onClick = {
                                        viewModel.selectProfile(fallbackVisionProfile.id)
                                    }) { Text("切到 ${fallbackVisionProfile.name}") }
                                }
                                TextButton(onClick = { showModelSwitcher = true }) { Text("切换模型") }
                            }
                        }
                    }
                }
            }

            item(key = "draft-text", contentType = "text-input") {
                SectionCard(
                    title = "文字题目",
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                onClick = {
                                    val pasted = clipboard.getText()?.text?.trim().orEmpty()
                                    if (pasted.isBlank()) {
                                        scope.launch { snackbarHostState.showSnackbar("剪贴板为空") }
                                    } else {
                                        viewModel.updateDraftText(
                                            if (draft.text.isBlank()) pasted else "${draft.text.trimEnd()}\n$pasted"
                                        )
                                        textExpanded = true
                                    }
                                },
                                enabled = !analyzing
                            ) {
                                Icon(Icons.Outlined.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("粘贴")
                            }
                            TextButton(onClick = { textExpanded = !textExpanded }) {
                                Text(if (textExpanded) "收起" else "展开")
                            }
                        }
                    }
                ) {
                    if (textExpanded) {
                        OutlinedTextField(
                            value = draft.text,
                            onValueChange = viewModel::updateDraftText,
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 3,
                            maxLines = 10,
                            enabled = !analyzing,
                            placeholder = { Text("输入题干、选项或关键数值…") },
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                            shape = MaterialTheme.shapes.medium
                        )
                    } else {
                        Text(
                            draft.text.ifBlank { "也可直接粘贴或展开输入题干与选项" },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (draft.text.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            item(key = "answer-preferences", contentType = "preferences") {
                SectionCard(title = "解题偏好") {
                    QuestionTypeChips(
                        selected = draft.questionType,
                        onSelected = viewModel::updateQuestionType,
                        enabled = !analyzing
                    )
                    Spacer(Modifier.height(12.dp))
                    AnswerModeSelector(
                        selected = settings.answerMode,
                        onSelected = viewModel::saveAnswerMode,
                        enabled = !analyzing,
                        showDescription = false
                    )
                }
            }

            if (!settings.apiKeyConfigured) {
                item(key = "key-binding", contentType = "notice") {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                        shape = MaterialTheme.shapes.large
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Outlined.Key,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("连接你的 AI 模型", fontWeight = FontWeight.SemiBold)
                                Text(
                                    "支持 DeepSeek、OpenAI、Gemini 等 OpenAI 兼容服务。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = { navController.openTopLevel("settings") }) { Text("去配置") }
                        }
                    }
                }
            }
        }
    }

    if (showModelSwitcher) {
        QuickModelSwitcherSheet(
            settings = settings,
            onSelectProfile = { profile -> viewModel.selectProfile(profile.id) },
            onSelectModel = { profileId, modelId, supportsImg ->
                viewModel.quickSwitchModel(profileId, modelId, supportsImg)
            },
            onSelectMode = viewModel::saveAnswerMode,
            onManageServices = { navController.openTopLevel("settings") },
            onDismiss = { showModelSwitcher = false }
        )
    }

    if (editingImage != null) {
        ImageEditDialog(
            image = editingImage,
            index = draft.images.indexOfFirst { it.id == editingImage.id } + 1,
            enableMoveLeft = draft.images.indexOfFirst { it.id == editingImage.id } > 0,
            enableMoveRight = draft.images.indexOfFirst { it.id == editingImage.id } < draft.images.lastIndex,
            onDismiss = {
                editingImageId = null
                editingImageStartInCrop = false
            },
            onMoveLeft = { viewModel.moveImage(editingImage.id, -1) },
            onMoveRight = { viewModel.moveImage(editingImage.id, 1) },
            onRotate = { degrees -> viewModel.rotateImage(editingImage.id, degrees) },
            onCrop = { rect, keepOriginal ->
                viewModel.cropImage(editingImage.id, rect, keepOriginal)
            },
            startInCropMode = editingImageStartInCrop,
            isProcessing = editingImage.id in editsInFlight,
            onDelete = {
                if (viewModel.removeImage(editingImage.id)) {
                    editingImageId = null
                    editingImageStartInCrop = false
                }
            }
        )
    }
}

@Composable
private fun CameraHeroCard(
    enabled: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
    onImportGallery: () -> Unit
) {
    if (compact) {
        Card(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        ) {
            Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.CameraAlt, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp)
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "继续拍摄", style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        "继续添加题目照片", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                    )
                }
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)
                )
            }
        }
        return
    }
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        )
    ) {
        Box(Modifier.fillMaxWidth().background(Brush.linearGradient(BrandGradient))) {
            Canvas(Modifier.matchParentSize()) {
                drawCircle(
                    BrandMint.copy(alpha = 0.16f), size.width * 0.42f,
                    Offset(size.width, size.height * 0.1f)
                )
                drawCircle(
                    BrandCyan.copy(alpha = 0.18f), size.width * 0.25f,
                    Offset(size.width * 0.95f, size.height * 0.95f)
                )
            }
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Text(
                    "AI 医学学习助手", style = MaterialTheme.typography.labelMedium,
                    color = Color.White
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "拍下题目\n读懂每一步", fontSize = 27.sp, lineHeight = 34.sp,
                            fontWeight = FontWeight.Bold, color = Color.White
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "从参考答案到解题思路", style = MaterialTheme.typography.bodySmall,
                            color = Color.White
                        )
                    }
                    Surface(shape = RoundedCornerShape(24.dp), color = Color.White.copy(alpha = 0.12f)) {
                        Icon(
                            Icons.Outlined.CameraAlt, contentDescription = null,
                            modifier = Modifier.padding(16.dp).size(34.dp), tint = Color.White
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(shape = RoundedCornerShape(50), color = Color.White, contentColor = BrandGradientEnd) {
                        Row(
                            Modifier.padding(horizontal = 18.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("拍照解题", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(10.dp))
                            Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                    }
                    Surface(
                        onClick = onImportGallery,
                        enabled = enabled,
                        shape = RoundedCornerShape(50),
                        color = Color.White.copy(alpha = 0.20f),
                        contentColor = Color.White
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("相册导入", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DraftImagePreview(
    image: DraftImage,
    index: Int,
    enabled: Boolean,
    onOpen: () -> Unit,
    onCrop: () -> Unit,
    onRemove: () -> Unit
) {
    Card(
        modifier = Modifier.width(142.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = MaterialTheme.shapes.medium
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(98.dp)
                    .clickable(enabled = enabled, onClick = onOpen)
            ) {
                AsyncImage(
                    model = rememberFileImageRequest(image.path, image.revision),
                    contentDescription = "题目图片 $index",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Surface(
                    color = Color.Black.copy(alpha = 0.62f),
                    contentColor = Color.White,
                    shape = CircleShape,
                    modifier = Modifier
                        .padding(6.dp)
                        .size(24.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("$index", style = MaterialTheme.typography.labelLarge)
                    }
                }
                if (enabled) {
                    Surface(
                        onClick = onRemove,
                        color = Color.Black.copy(alpha = 0.62f),
                        contentColor = Color.White,
                        shape = CircleShape,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(24.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "删除图片 $index",
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
                if (image.warnings.isNotEmpty()) {
                    Icon(
                        Icons.Outlined.WarningAmber,
                        contentDescription = "图片有提示",
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .size(20.dp)
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "第 $index 张",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.weight(1f))
                Text(
                    formatBytes(image.sizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Surface(
                onClick = onCrop,
                enabled = enabled,
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 34.dp)
                    .testTag("draft-crop-${image.id}")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Outlined.Crop,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "裁剪",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}
