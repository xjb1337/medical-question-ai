package com.xjb.medicalquestionai.ui.screens

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.medicalquestionai.BuildConfig
import com.xjb.medicalquestionai.MainViewModel
import com.xjb.medicalquestionai.data.AnswerMode
import com.xjb.medicalquestionai.data.ModelCatalog
import com.xjb.medicalquestionai.data.ProviderCatalog
import com.xjb.medicalquestionai.data.ServiceProfile
import com.xjb.medicalquestionai.data.ThemeMode
import com.xjb.medicalquestionai.data.update.UpdateViewModel
import com.xjb.medicalquestionai.ui.components.AppTopBar
import com.xjb.medicalquestionai.ui.components.DeepSeekBindingGuide
import com.xjb.medicalquestionai.ui.components.InfoBanner
import com.xjb.medicalquestionai.ui.components.ModelPickerDialog
import com.xjb.medicalquestionai.ui.components.SectionCard
import com.xjb.medicalquestionai.ui.components.ServiceProfileEditorDialog
import com.xjb.medicalquestionai.ui.components.UpdateSection
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    updateViewModel: UpdateViewModel
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val hasStoredQuestions by viewModel.hasStoredQuestions.collectAsStateWithLifecycle()
    val clearingHistory by viewModel.isClearingHistory.collectAsStateWithLifecycle()
    val isCheckingConnection by viewModel.isCheckingConnection.collectAsStateWithLifecycle()
    val isVerifyingModel by viewModel.isVerifyingModel.collectAsStateWithLifecycle()
    val isTesting = isCheckingConnection || isVerifyingModel
    val isAnalyzing by viewModel.isAnalyzing.collectAsStateWithLifecycle()
    val followUpSendingIds by viewModel.followUpSendingIds.collectAsStateWithLifecycle()
    val notice by viewModel.draftNotice.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isLargeFont = LocalConfiguration.current.fontScale >= 1.4f

    var notificationsEnabled by remember(context) { mutableStateOf(areNotificationsEnabledSafely(context)) }
    var batteryUnrestricted by remember(context) { mutableStateOf(isBatteryOptimizationIgnoredSafely(context)) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationsEnabled = areNotificationsEnabledSafely(context)
                batteryUnrestricted = isBatteryOptimizationIgnoredSafely(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var apiKeyInput by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var showRemoveDialog by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var apiKeyError by remember { mutableStateOf<String?>(null) }
    var connectionStatus by remember { mutableStateOf<String?>(null) }
    var connectionOk by remember { mutableStateOf<Boolean?>(null) }
    var exportingHistory by remember { mutableStateOf(false) }
    var guideExpanded by rememberSaveable { mutableStateOf(!settings.apiKeyConfigured) }
    var focusKeyRequested by remember { mutableStateOf(false) }

    var editingProfile by remember { mutableStateOf<ServiceProfile?>(null) }
    var creatingProfile by remember { mutableStateOf(false) }
    var deletingProfile by remember { mutableStateOf<ServiceProfile?>(null) }
    var fetchedModels by remember { mutableStateOf<List<String>?>(null) }

    val keyFocusRequester = remember { FocusRequester() }
    val keyBringIntoViewRequester = remember { BringIntoViewRequester() }
    val listState = rememberLazyListState()
    val activeProfile = settings.activeProfile
    val activePreset = remember(activeProfile.presetId) {
        ProviderCatalog.findPreset(activeProfile.presetId)
    }
    val presetModels = remember(activePreset) { activePreset?.defaultModels.orEmpty() }

    fun showConnectionResult(message: String, ok: Boolean) {
        connectionStatus = message
        connectionOk = ok
    }

    LaunchedEffect(notice) {
        notice?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeDraftNotice()
        }
    }

    LaunchedEffect(focusKeyRequested, settings.isDeepSeekOfficial) {
        if (focusKeyRequested) {
            // Indices: 0=appearance, 1=model-services, 2=deepseek-guide (when official), next=api-key.
            val keyItemIndex = if (settings.isDeepSeekOfficial) 3 else 2
            listState.animateScrollToItem(keyItemIndex)
            runCatching {
                keyBringIntoViewRequester.bringIntoView()
                keyFocusRequester.requestFocus()
            }
            focusKeyRequested = false
        }
    }

    LaunchedEffect(settings.activeProfileId, settings.apiKeyHint, settings.baseUrl, settings.model) {
        connectionStatus = null
        connectionOk = null
    }

    Scaffold(
        topBar = { AppTopBar(title = "学习设置", subtitle = "模型服务、作答深度与隐私控制") },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = padding.calculateTopPadding() + 12.dp,
                bottom = padding.calculateBottomPadding() +
                    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 58.dp
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "appearance", contentType = "section") {
                    SectionCard(title = "外观") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ThemeMode.entries.forEach { mode ->
                                ThemeOption(
                                    mode = mode,
                                    selected = settings.themeMode == mode,
                                    onClick = { viewModel.saveThemeMode(mode) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
            }

            item(key = "model-services", contentType = "section") {
                    SectionCard(
                        title = "模型服务（OpenAI 兼容）",
                        trailing = {
                            TextButton(
                                onClick = {
                                    editingProfile = null
                                    creatingProfile = true
                                },
                                enabled = !isTesting
                            ) {
                                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("添加")
                            }
                        }
                    ) {
                        if (settings.modelMigrationNote.isNotBlank()) {
                            InfoBanner("设置已自动迁移：${settings.modelMigrationNote}")
                            TextButton(onClick = viewModel::dismissModelMigrationNote) { Text("知道了") }
                            Spacer(Modifier.height(6.dp))
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            settings.serviceProfiles.forEach { profile ->
                                val selected = profile.id == settings.activeProfileId
                                ServiceProfileRow(
                                    profile = profile,
                                    selected = selected,
                                    canDelete = settings.serviceProfiles.size > 1,
                                    enabled = !isTesting,
                                    onSelect = { viewModel.selectProfile(profile.id) },
                                    onEdit = {
                                        creatingProfile = false
                                        editingProfile = profile
                                    },
                                    onDelete = { deletingProfile = profile }
                                )
                            }
                        }

                        if (presetModels.isNotEmpty() || settings.apiKeyConfigured) {
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "当前模型：${settings.modelLabel}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (settings.apiKeyConfigured) {
                                    TextButton(
                                        onClick = {
                                            viewModel.fetchSavedModels { models, err ->
                                                if (err != null) {
                                                    showConnectionResult(err, false)
                                                } else {
                                                    fetchedModels = models
                                                }
                                            }
                                        },
                                        enabled = !isTesting
                                    ) {
                                        Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("拉取模型")
                                    }
                                }
                            }
                            if (presetModels.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    presetModels.forEach { spec ->
                                        FilterChip(
                                            selected = settings.model == spec.id,
                                            onClick = {
                                                viewModel.quickSwitchModel(
                                                    activeProfile.id,
                                                    spec.id,
                                                    spec.supportsImages
                                                )
                                            },
                                            enabled = !isTesting,
                                            label = {
                                                Text(if (spec.supportsImages) "${spec.label} · 图文" else "${spec.label} · 仅文")
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
            }

                    if (settings.isDeepSeekOfficial) {
                        item(key = "deepseek-guide", contentType = "section") {
                            DeepSeekBindingGuide(
                                expanded = guideExpanded,
                                keyConfigured = settings.apiKeyConfigured,
                                onExpandedChange = { guideExpanded = it },
                                onEnterKey = {
                                    guideExpanded = false
                                    focusKeyRequested = true
                                }
                            )
                        }
                    }

            item(key = "api-key", contentType = "section") {
                    SectionCard(title = "密钥与连接 · ${activeProfile.name}") {
                        if (settings.keyStoreUnavailable) {
                            InfoBanner("当前设备安全存储不可用，密钥仅在本次运行期间暂存内存。")
                            Spacer(Modifier.height(8.dp))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (settings.apiKeyConfigured) Icons.Outlined.CheckCircle else Icons.Outlined.Key,
                                contentDescription = null,
                                tint = if (settings.apiKeyConfigured) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (settings.apiKeyConfigured) "已配置 · ${settings.apiKeyHint}" else "尚未配置",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = if (settings.apiKeyConfigured) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.error
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = apiKeyInput,
                            onValueChange = {
                                apiKeyInput = it
                                apiKeyError = null
                                connectionStatus = null
                                connectionOk = null
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .bringIntoViewRequester(keyBringIntoViewRequester)
                                .focusRequester(keyFocusRequester),
                            label = { Text(if (settings.apiKeyConfigured) "输入新密钥以替换" else "粘贴 API 密钥") },
                            placeholder = {
                                Text(activePreset?.apiKeyPlaceholder ?: "sk-…")
                            },
                            singleLine = true,
                            enabled = !isTesting,
                            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                IconButton(onClick = { showKey = !showKey }) {
                                    Icon(
                                        if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                        contentDescription = if (showKey) "隐藏密钥" else "显示密钥"
                                    )
                                }
                            },
                            shape = MaterialTheme.shapes.medium
                        )
                        if (apiKeyError != null) {
                            Spacer(Modifier.height(6.dp))
                            Text(apiKeyError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    val key = apiKeyInput.trim()
                                    if (key.isBlank()) {
                                        apiKeyError = "请先粘贴 API 密钥"
                                        return@Button
                                    }
                                    viewModel.saveApiKey(key) { error ->
                                        if (error == null) {
                                            apiKeyInput = ""
                                            guideExpanded = false
                                            connectionStatus = null
                                            connectionOk = null
                                            scope.launch { snackbarHostState.showSnackbar("密钥已保存，可以检查连接") }
                                        } else {
                                            apiKeyError = error
                                        }
                                    }
                                },
                                enabled = !isTesting,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Text(if (settings.apiKeyConfigured) "保存新密钥" else "保存密钥")
                            }
                            OutlinedButton(
                                onClick = {
                                    connectionStatus = null
                                    connectionOk = null
                                    viewModel.checkSavedConnection(::showConnectionResult)
                                },
                                enabled = settings.apiKeyConfigured && !isTesting,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                if (isCheckingConnection) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(if (isCheckingConnection) "检查中…" else "检查连接")
                            }
                        }
                        if (settings.apiKeyConfigured) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = {
                                    connectionStatus = null
                                    connectionOk = null
                                    viewModel.verifySavedModel(::showConnectionResult)
                                },
                                enabled = !isTesting,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                            ) {
                                if (isVerifyingModel) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(if (isVerifyingModel) "验证中…" else "验证模型")
                            }
                        }
                        if (connectionStatus != null) {
                            Spacer(Modifier.height(10.dp))
                            val ok = connectionOk == true
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = if (ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                                shape = MaterialTheme.shapes.medium
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                                        contentDescription = null,
                                        modifier = Modifier.size(17.dp),
                                        tint = if (ok) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        connectionStatus!!,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (ok) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }
                        if (settings.apiKeyConfigured) {
                            Spacer(Modifier.height(4.dp))
                            TextButton(onClick = { showRemoveDialog = true }, enabled = !isTesting) {
                                Text("移除已保存的密钥", color = MaterialTheme.colorScheme.error)
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(
                                Icons.Outlined.Lock,
                                contentDescription = null,
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "密钥使用 Android Keystore 加密保存在本机，不会写入日志或历史记录。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
            }

            item(key = "answer-mode", contentType = "section") {
                    SectionCard(title = "做题模式") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AnswerMode.entries.forEach { mode ->
                                ModeCard(
                                    mode = mode,
                                    selected = settings.answerMode == mode,
                                    enabled = true,
                                    onClick = { viewModel.saveAnswerMode(mode) }
                                )
                            }
                        }
                    }
            }

            item(key = "background-keepalive", contentType = "section") {
                    SectionCard(title = "后台保活与通知") {
                        Text(
                            "切到后台或返回首页也会继续搜题；开启通知与「电池无限制」可接收答案提醒并降低系统强杀概率。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            BackgroundStatusRow(
                                icon = if (notificationsEnabled) {
                                    Icons.Outlined.NotificationsActive
                                } else {
                                    Icons.Outlined.NotificationsOff
                                },
                                title = "消息通知",
                                statusLabel = if (notificationsEnabled) "已开启" else "未开启",
                                statusPositive = notificationsEnabled,
                                description = "解析完成时推送参考答案预览，并支持在通知栏直接停止",
                                actionLabel = if (notificationsEnabled) "管理" else "去开启",
                                stackAction = isLargeFont,
                                onAction = {
                                    if (!openNotificationSettingsSafely(context)) {
                                        scope.launch {
                                            snackbarHostState.showSnackbar("无法打开通知设置，请在系统设置中手动调整")
                                        }
                                    }
                                }
                            )
                            BackgroundStatusRow(
                                icon = if (batteryUnrestricted) {
                                    Icons.Outlined.BatteryChargingFull
                                } else {
                                    Icons.Outlined.BatterySaver
                                },
                                title = "电池优化",
                                statusLabel = if (batteryUnrestricted) "无限制" else "受优化",
                                statusPositive = batteryUnrestricted,
                                description = "设为「无限制」可降低切后台时被系统强杀的概率",
                                actionLabel = if (batteryUnrestricted) "管理" else "去设置",
                                stackAction = isLargeFont,
                                onAction = {
                                    if (!openBatteryOptimizationSettingsSafely(context)) {
                                        scope.launch {
                                            snackbarHostState.showSnackbar("无法打开电池设置，请在系统设置中手动调整")
                                        }
                                    }
                                }
                            )
                        }
                    }
            }

            item(key = "data-privacy", contentType = "section") {
                    SectionCard(title = "数据与隐私") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("保存解析历史", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    "关闭后，题库仅显示收藏。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = settings.saveHistory,
                                onCheckedChange = viewModel::saveHistoryPreference
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    exportingHistory = true
                                    scope.launch {
                                        try {
                                            val text = viewModel.exportHistoryText()
                                            if (text == null) {
                                                snackbarHostState.showSnackbar("没有可导出的历史记录")
                                            } else {
                                                val intent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_TEXT, text)
                                                }
                                                context.startActivity(Intent.createChooser(intent, "导出历史记录"))
                                            }
                                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            snackbarHostState.showSnackbar("导出失败，请稍后重试")
                                        } finally {
                                            exportingHistory = false
                                        }
                                    }
                                },
                                enabled = !exportingHistory && !clearingHistory,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) { Text(if (exportingHistory) "正在导出…" else "导出历史") }
                            OutlinedButton(
                                onClick = { showClearDialog = true },
                                enabled = hasStoredQuestions && !clearingHistory,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Text(if (clearingHistory) "正在清空…" else "清空历史")
                            }
                        }
                    }
            }

            item(key = "app-update", contentType = "section") {
                    UpdateSection(
                        updateViewModel = updateViewModel,
                        canInstall = !isAnalyzing && followUpSendingIds.isEmpty()
                    )
            }

            item(key = "about", contentType = "section") {
                    SectionCard(title = "关于") {
                        Text(
                            "医学拍题助手",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "版本 ${BuildConfig.VERSION_NAME}（build ${BuildConfig.VERSION_CODE}）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "解析由 AI 生成，仅用于学习辅助，不构成诊断或治疗建议。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
            }
        }
    }

    if (creatingProfile || editingProfile != null) {
        ServiceProfileEditorDialog(
            initialProfile = editingProfile,
            isTesting = isTesting,
            onTestConnection = { baseUrl, rawKey, existingId, model, providerName, onDone ->
                viewModel.testDraftConnection(baseUrl, rawKey, existingId, model, providerName, onDone)
            },
            onSave = { profile, newKey, onError ->
                val ok = viewModel.upsertProfile(profile, newKey, activate = true, onError = onError)
                if (ok) {
                    creatingProfile = false
                    editingProfile = null
                    scope.launch { snackbarHostState.showSnackbar("已保存并切换到 ${profile.name}") }
                }
            },
            onDismiss = {
                creatingProfile = false
                editingProfile = null
            }
        )
    }

    if (fetchedModels != null) {
        ModelPickerDialog(
            models = fetchedModels!!,
            currentModel = settings.model,
            onSelect = { chosen ->
                viewModel.quickSwitchModel(activeProfile.id, chosen)
                fetchedModels = null
                scope.launch { snackbarHostState.showSnackbar("已切换模型：$chosen") }
            },
            onDismiss = { fetchedModels = null }
        )
    }

    if (deletingProfile != null) {
        val target = deletingProfile!!
        AlertDialog(
            onDismissRequest = { deletingProfile = null },
            title = { Text("删除服务「${target.name}」？") },
            text = { Text("将同时清除该服务保存的 API 密钥。") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteProfile(target.id)
                    deletingProfile = null
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deletingProfile = null }) { Text("取消") } }
        )
    }

    if (showRemoveDialog) {
        AlertDialog(
            onDismissRequest = { showRemoveDialog = false },
            title = { Text("移除 API 密钥？") },
            text = { Text("移除后需要重新填写密钥才能解析题目。") },
            confirmButton = {
                TextButton(onClick = {
                    showRemoveDialog = false
                    viewModel.removeApiKey()
                    connectionStatus = null
                    connectionOk = null
                }) { Text("移除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showRemoveDialog = false }) { Text("取消") } }
        )
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("清空全部历史记录？") },
            text = { Text("这会删除所有题目和解析，并清理应用内的题目图片，操作无法撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    showClearDialog = false
                    viewModel.clearHistory()
                }) { Text("清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showClearDialog = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun ServiceProfileRow(
    profile: ServiceProfile,
    selected: Boolean,
    canDelete: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        onClick = onSelect,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        ),
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (profile.supportsImages) Icons.Outlined.Image else Icons.Outlined.TextFields,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        profile.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (profile.apiKeyConfigured) "· ${profile.apiKeyHint}" else "· 未填 Key",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (profile.apiKeyConfigured) {
                            if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        } else MaterialTheme.colorScheme.error
                    )
                }
                Text(
                    "${ModelCatalog.displayName(profile.model)} · ${if (profile.supportsImages) "图文" else "仅文字"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onEdit, enabled = enabled, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Outlined.Edit, contentDescription = "编辑服务", modifier = Modifier.size(20.dp))
            }
            if (canDelete) {
                IconButton(onClick = onDelete, enabled = enabled, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.Outlined.DeleteOutline,
                        contentDescription = "删除服务",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeOption(
    mode: ThemeMode,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val icon = when (mode) {
        ThemeMode.SYSTEM -> Icons.Outlined.BrightnessAuto
        ThemeMode.LIGHT -> Icons.Outlined.LightMode
        ThemeMode.DARK -> Icons.Outlined.DarkMode
    }
    Card(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
        ),
        border = if (selected) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.height(4.dp))
            Text(
                mode.label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun ModeCard(
    mode: AnswerMode,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        mode.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurface
                    )
                    if (mode == AnswerMode.STANDARD) {
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.tertiaryContainer
                        ) {
                            Text(
                                "推荐",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    mode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (selected) {
                Icon(
                    Icons.Outlined.CheckCircle,
                    contentDescription = "已选择",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackgroundStatusRow(
    icon: ImageVector,
    title: String,
    statusLabel: String,
    statusPositive: Boolean,
    description: String,
    actionLabel: String,
    stackAction: Boolean,
    onAction: () -> Unit
) {
    val badgeBg = if (statusPositive) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val badgeFg = if (statusPositive) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }
    val iconTint = if (statusPositive) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.error
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    ) {
        if (stackAction) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.align(Alignment.CenterVertically)
                            )
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = badgeBg,
                                modifier = Modifier.align(Alignment.CenterVertically)
                            ) {
                                Text(
                                    statusLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = badgeFg,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                OutlinedButton(
                    onClick = onAction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text(actionLabel, maxLines = 1, softWrap = false)
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = badgeBg,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        ) {
                            Text(
                                statusLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeFg,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onAction,
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
                ) {
                    Text(actionLabel, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

private fun areNotificationsEnabledSafely(context: Context): Boolean =
    runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }
        .getOrDefault(false)

private fun isBatteryOptimizationIgnoredSafely(context: Context): Boolean =
    runCatching {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
    }.getOrDefault(false)

private fun openNotificationSettingsSafely(context: Context): Boolean {
    val primary = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
    } else {
        Intent("android.settings.APP_NOTIFICATION_SETTINGS").apply {
            putExtra("app_package", context.packageName)
            putExtra("app_uid", context.applicationInfo.uid)
        }
    }
    return startSettingsIntentSafely(context, primary) ||
        startSettingsIntentSafely(context, appDetailsSettingsIntent(context))
}

private fun openBatteryOptimizationSettingsSafely(context: Context): Boolean {
    val primary = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    return startSettingsIntentSafely(context, primary) ||
        startSettingsIntentSafely(context, appDetailsSettingsIntent(context))
}

private fun appDetailsSettingsIntent(context: Context): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
    }

private fun startSettingsIntentSafely(context: Context, intent: Intent): Boolean =
    runCatching {
        if (context !is Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)
