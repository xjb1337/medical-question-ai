package com.xjb.medicalquestionai.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xjb.medicalquestionai.DraftConnectionTestResult
import com.xjb.medicalquestionai.data.AnswerMode
import com.xjb.medicalquestionai.data.AppSettings
import com.xjb.medicalquestionai.data.ModelCatalog
import com.xjb.medicalquestionai.data.ProviderCatalog
import com.xjb.medicalquestionai.data.ReasoningProtocol
import com.xjb.medicalquestionai.data.SecureKeyStore
import com.xjb.medicalquestionai.data.ServiceProfile
import com.xjb.medicalquestionai.data.SettingsRepository
import java.util.UUID

/**
 * 服务商配置弹窗：支持 9 个主流 OpenAI 兼容预设、端点预览、一键粘贴、实时拉取模型及草稿测连。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ServiceProfileEditorDialog(
    initialProfile: ServiceProfile?,
    isTesting: Boolean,
    onTestConnection: (
        baseUrl: String,
        rawApiKey: String,
        existingProfileId: String?,
        model: String,
        providerName: String,
        onDone: (DraftConnectionTestResult) -> Unit
    ) -> Unit,
    onSave: (
        profile: ServiceProfile,
        newApiKey: String?,
        onError: (String) -> Unit
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val isNew = initialProfile == null
    val dialogKey = initialProfile?.id ?: "__new_profile__"
    val initial = remember(dialogKey) {
        initialProfile ?: ProviderCatalog.createDraftFromPreset(
            preset = ProviderCatalog.presets[1],
            uniqueId = dialogKey
        )
    }
    var presetId by remember(dialogKey) { mutableStateOf(initial.presetId) }
    var name by remember(dialogKey) { mutableStateOf(initial.name) }
    var baseUrl by remember(dialogKey) { mutableStateOf(initial.baseUrl) }
    var apiKeyInput by remember(dialogKey) { mutableStateOf("") }
    var showKey by remember(dialogKey) { mutableStateOf(false) }
    var model by remember(dialogKey) { mutableStateOf(initial.model) }
    var supportsImages by remember(dialogKey) { mutableStateOf(initial.supportsImages) }
    var supportsStreaming by remember(dialogKey) { mutableStateOf(initial.supportsStreaming) }
    var supportsJsonMode by remember(dialogKey) { mutableStateOf(initial.supportsJsonMode) }
    var reasoningProtocol by remember(dialogKey) { mutableStateOf(initial.reasoningProtocol) }

    var errorText by remember(dialogKey) { mutableStateOf<String?>(null) }
    var testResult by remember(dialogKey) { mutableStateOf<DraftConnectionTestResult?>(null) }
    var fetchedModels by remember(dialogKey) { mutableStateOf<List<String>>(emptyList()) }
    var showModelPicker by remember(dialogKey) { mutableStateOf(false) }

    val clipboard = LocalClipboardManager.current
    val activePreset = ProviderCatalog.findPreset(presetId)
    val endpointPreview = remember(baseUrl) {
        val norm = SettingsRepository.normalizeBaseUrl(baseUrl)
        if (norm.startsWith("https://", ignoreCase = true) && norm.length > 8) {
            "$norm/chat/completions"
        } else {
            null
        }
    }

    val maxDialogHeight = (LocalConfiguration.current.screenHeightDp * 0.82f).dp

    Dialog(
        onDismissRequest = { if (!isTesting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .heightIn(max = maxDialogHeight),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (isNew) "添加 OpenAI 兼容服务" else "配置模型服务",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss, enabled = !isTesting) { Text("取消") }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {

                Text(
                    "服务商",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ProviderCatalog.presets.forEach { preset ->
                        FilterChip(
                            selected = presetId == preset.id,
                            onClick = {
                                presetId = preset.id
                                name = preset.name
                                baseUrl = preset.defaultBaseUrl
                                val firstModel = preset.defaultModels.firstOrNull()
                                if (firstModel != null) {
                                    model = firstModel.id
                                    supportsImages = firstModel.supportsImages
                                } else {
                                    model = ""
                                }
                                supportsStreaming = preset.supportsStreaming
                                supportsJsonMode = preset.supportsJsonMode
                                reasoningProtocol = preset.reasoningProtocol
                                testResult = null
                                errorText = null
                                fetchedModels = emptyList()
                            },
                            enabled = !isTesting,
                            label = { Text(preset.name) }
                        )
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("服务名称") },
                    singleLine = true,
                    enabled = !isTesting,
                    shape = MaterialTheme.shapes.medium
                )

                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = {
                        baseUrl = it
                        errorText = null
                        testResult = null
                        fetchedModels = emptyList()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Base URL (HTTPS)") },
                    placeholder = { Text(activePreset?.defaultBaseUrl ?: "https://api.openai.com/v1") },
                    singleLine = true,
                    enabled = !isTesting,
                    shape = MaterialTheme.shapes.medium
                )
                if (endpointPreview != null) {
                    Text(
                        "请求地址：$endpointPreview",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (baseUrl.trim().startsWith("http://", ignoreCase = true)) {
                    Text(
                        "仅支持 https:// 安全连接",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = {
                        apiKeyInput = it
                        errorText = null
                        testResult = null
                        fetchedModels = emptyList()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = {
                        Text(
                            if (!isNew && initial.apiKeyConfigured) {
                                "API Key（已保存 ${initial.apiKeyHint}，留空保持不变）"
                            } else {
                                "API Key"
                            }
                        )
                    },
                    placeholder = { Text(activePreset?.apiKeyPlaceholder ?: "sk-…") },
                    singleLine = true,
                    enabled = !isTesting,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        Row {
                            IconButton(onClick = {
                                val clip = clipboard.getText()?.text.orEmpty()
                                if (clip.isNotBlank()) {
                                    apiKeyInput = SecureKeyStore.sanitizeApiKey(clip)
                                    errorText = null
                                    testResult = null
                                    fetchedModels = emptyList()
                                }
                            }) {
                                Icon(Icons.Outlined.ContentPaste, contentDescription = "粘贴密钥")
                            }
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(
                                    if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = if (showKey) "隐藏密钥" else "显示密钥"
                                )
                            }
                        }
                    },
                    shape = MaterialTheme.shapes.medium
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = model,
                        onValueChange = { nextModel ->
                            model = nextModel
                            ProviderCatalog.inferModelSupportsImages(nextModel)?.let { supportsImages = it }
                            errorText = null
                        },
                        modifier = Modifier.weight(1f),
                        label = { Text("模型 ID") },
                        placeholder = { Text("如 gpt-4.1 / gemini-2.5-flash") },
                        singleLine = true,
                        enabled = !isTesting,
                        shape = MaterialTheme.shapes.medium
                    )
                    OutlinedButton(
                        onClick = {
                            if (fetchedModels.isNotEmpty()) {
                                showModelPicker = true
                                return@OutlinedButton
                            }
                            errorText = null
                            testResult = null
                            onTestConnection(
                                baseUrl,
                                apiKeyInput,
                                initialProfile?.id,
                                model,
                                name
                            ) { res ->
                                testResult = res
                                if (res.modelIds.isNotEmpty()) {
                                    fetchedModels = res.modelIds
                                    showModelPicker = true
                                }
                            }
                        },
                        enabled = !isTesting,
                        modifier = Modifier.height(54.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        if (isTesting) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("拉取", maxLines = 1, softWrap = false)
                        }
                    }
                }

                val presetModels = activePreset?.defaultModels.orEmpty()
                if (presetModels.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        presetModels.forEach { spec ->
                            SuggestionChip(
                                onClick = {
                                    model = spec.id
                                    supportsImages = spec.supportsImages
                                    errorText = null
                                },
                                label = {
                                    Text(if (spec.supportsImages) "${spec.id} · 图文" else spec.id)
                                }
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                CapabilityRow(
                    title = "图片识别（Vision）",
                    checked = supportsImages,
                    enabled = !isTesting,
                    onCheckedChange = { supportsImages = it }
                )
                CapabilityRow(
                    title = "流式输出（SSE）",
                    checked = supportsStreaming,
                    enabled = !isTesting,
                    onCheckedChange = { supportsStreaming = it }
                )
                CapabilityRow(
                    title = "结构化 JSON 输出",
                    checked = supportsJsonMode,
                    enabled = !isTesting,
                    onCheckedChange = { supportsJsonMode = it }
                )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (testResult != null) {
                        val res = testResult!!
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = if (res.ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    if (res.ok) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp),
                                    tint = if (res.ok) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    res.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (res.ok) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    if (errorText != null) {
                        Text(
                            errorText!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                errorText = null
                                testResult = null
                                onTestConnection(
                                    baseUrl,
                                    apiKeyInput,
                                    initialProfile?.id,
                                    model,
                                    name
                                ) { res ->
                                    testResult = res
                                    if (res.modelIds.isNotEmpty()) fetchedModels = res.modelIds
                                }
                            },
                            enabled = !isTesting,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text(if (isTesting) "测试中…" else "测试连接")
                        }
                        Button(
                            onClick = {
                                val profileId = initialProfile?.id ?: "${presetId}_${UUID.randomUUID().toString().take(8)}"
                                val profile = ServiceProfile(
                                    id = profileId,
                                    presetId = if (ModelCatalog.isOfficialBaseUrl(baseUrl)) ProviderCatalog.PRESET_DEEPSEEK else presetId,
                                    name = name.trim().ifBlank { activePreset?.name ?: "OpenAI 兼容服务" },
                                    baseUrl = baseUrl,
                                    model = model.trim(),
                                    supportsImages = supportsImages,
                                    supportsStreaming = supportsStreaming,
                                    supportsJsonMode = supportsJsonMode,
                                    reasoningProtocol = if (ModelCatalog.isOfficialBaseUrl(baseUrl)) {
                                        ReasoningProtocol.DEEPSEEK_THINKING
                                    } else {
                                        reasoningProtocol
                                    }
                                )
                                if (isNew && apiKeyInput.isBlank()) {
                                    errorText = "请填写 API 密钥"
                                    return@Button
                                }
                                onSave(profile, apiKeyInput.takeIf { it.isNotBlank() }) { err ->
                                    errorText = err
                                }
                            },
                            enabled = !isTesting,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("保存配置")
                        }
                    }
                }
            }
        }
    }

    if (showModelPicker) {
        ModelPickerDialog(
            models = fetchedModels,
            currentModel = model,
            onSelect = { chosen ->
                model = chosen
                ProviderCatalog.inferModelSupportsImages(chosen)?.let { supportsImages = it }
                showModelPicker = false
            },
            onDismiss = { showModelPicker = false }
        )
    }
}

@Composable
private fun CapabilityRow(
    title: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

/** 可搜索的模型列表选择弹窗：显示从 `/models` 拉取的模型及自动识别的图文标签。 */
@Composable
fun ModelPickerDialog(
    models: List<String>,
    currentModel: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var search by remember { mutableStateOf("") }
    val filtered = remember(models, search) {
        val q = search.trim()
        if (q.isBlank()) models else models.filter { it.contains(q, ignoreCase = true) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择模型（${models.size}）") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("搜索模型 ID…") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (filtered.isEmpty()) {
                        item(key = "__empty__") {
                            Text(
                                "未找到匹配的模型",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 16.dp)
                            )
                        }
                    }
                    items(filtered, key = { it }) { item ->
                        val selected = item == currentModel
                        val vision = ProviderCatalog.inferModelSupportsImages(item)
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(item) },
                            shape = MaterialTheme.shapes.small,
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    item,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (vision != null) {
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        if (vision) Icons.Outlined.Image else Icons.Outlined.TextFields,
                                        contentDescription = if (vision) "支持图片" else "仅文字",
                                        modifier = Modifier.size(16.dp),
                                        tint = if (vision) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (selected) {
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        Icons.Outlined.Check,
                                        contentDescription = "当前",
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

/** 首页与结果页共用的底部快捷服务/模型/模式切换器。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun QuickModelSwitcherSheet(
    settings: AppSettings,
    title: String = "切换模型与模式",
    onSelectProfile: (ServiceProfile) -> Unit,
    onSelectModel: (profileId: String, modelId: String, supportsImages: Boolean?) -> Unit,
    onSelectMode: (AnswerMode) -> Unit,
    onManageServices: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                if (onManageServices != null) {
                    TextButton(onClick = {
                        onDismiss()
                        onManageServices()
                    }) { Text("管理服务") }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                settings.serviceProfiles.forEach { profile ->
                    val selected = profile.id == settings.activeProfileId
                    val preset = ProviderCatalog.findPreset(profile.presetId)
                    Card(
                        onClick = { onSelectProfile(profile) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(
                            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ),
                        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    profile.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    if (profile.apiKeyConfigured) "已配置" else "未填 Key",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (profile.apiKeyConfigured) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.error
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "${ModelCatalog.displayName(profile.model)} · ${if (profile.supportsImages) "图文" else "纯文字"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val quickModels = preset?.defaultModels.orEmpty()
                            if (selected && quickModels.size > 1) {
                                Spacer(Modifier.height(8.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    quickModels.forEach { spec ->
                                        FilterChip(
                                            selected = profile.model == spec.id,
                                            onClick = { onSelectModel(profile.id, spec.id, spec.supportsImages) },
                                            label = { Text("${spec.label}${if (spec.supportsImages) " · 图" else ""}") }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("作答深度", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                AnswerModeSelector(
                    selected = settings.answerMode,
                    onSelected = onSelectMode,
                    showDescription = false
                )
            }
        }
    }
}

/** 首页与设置页共用的紧凑服务状态胶囊条。 */
@Composable
fun ActiveModelPill(
    settings: AppSettings,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val profile = settings.activeProfile
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (settings.modelSupportsImages) Icons.Outlined.Image else Icons.Outlined.TextFields,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "${profile.name} · ${settings.modelLabel}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    listOf(
                        if (settings.modelSupportsImages) "支持图片" else "仅文字",
                        settings.answerMode.label,
                        if (settings.apiKeyConfigured) "已就绪" else "需配置密钥"
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (settings.apiKeyConfigured) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.error
                )
            }
            Icon(
                Icons.Outlined.SwapHoriz,
                contentDescription = "切换模型服务",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
