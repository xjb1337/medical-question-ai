package com.xjb.medicalquestionai.ui.components

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import com.xjb.medicalquestionai.toReadablePlainText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.xjb.medicalquestionai.ui.theme.Green100
import com.xjb.medicalquestionai.ui.theme.Green700
import com.xjb.medicalquestionai.ui.theme.Red100
import com.xjb.medicalquestionai.ui.theme.Red700
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjb.medicalquestionai.data.AnalysisResult
import com.xjb.medicalquestionai.data.OptionAnalysis

private val OptionCorrectDarkBg = Color(0xFF143829)
private val OptionCorrectDarkFg = Color(0xFF6EE7B7)
private val OptionExcludedDarkBg = Color(0xFF3A1E1E)
private val OptionExcludedDarkFg = Color(0xFFFCA5A5)

private data class ClassifiedOptionAnalysis(
    val analysis: OptionAnalysis,
    val isCorrect: Boolean,
    val isExcluded: Boolean
)

/** 多题或题干/选项不完整时的明确提示；操作入口复用结果页底部的编辑、补图与重新解析。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CaptureCompletenessCard(
    result: AnalysisResult,
    modifier: Modifier = Modifier,
    onAddImages: (() -> Unit)? = null,
    onEditQuestion: (() -> Unit)? = null,
    actionsEnabled: Boolean = true
) {
    if (!result.needsCaptureCompletenessReview) return
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("capture-completeness-card"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.WarningAmber, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    "题目可能不完整",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(8.dp))
            val countMessage = when {
                result.questionCount != null && result.questionCount > 1 ->
                    "检测到画面中可能有 ${result.questionCount} 道题。当前只支持单题解析，请先裁剪或补拍至只保留一道题。"
                result.questionCount != 1 ->
                    "未能确认画面中只有一道题，请裁剪或补拍至只保留一道完整题目。"
                else -> null
            }
            countMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
            val pageMessage = when {
                result.pageComplete == false ->
                    "题干或选项可能被截断、拍漏，已避免脑补缺失内容。请补拍或裁剪完整页面。"
                result.pageComplete != true ->
                    "未能确认题干与选项是否完整可见，请补拍或裁剪完整页面。"
                else -> null
            }
            if (countMessage != null && pageMessage != null) {
                Spacer(Modifier.height(4.dp))
            }
            pageMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
            if (onAddImages != null || onEditQuestion != null) {
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    onAddImages?.let {
                        OutlinedButton(onClick = it, enabled = actionsEnabled, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("补充图片")
                        }
                    }
                    onEditQuestion?.let {
                        OutlinedButton(onClick = it, enabled = actionsEnabled, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("修改题干")
                        }
                    }
                }
            } else {
                Spacer(Modifier.height(8.dp))
                Text(
                    "可使用下方“修改题干”修正识别内容，“补充图片”补拍缺失部分，然后点“重新解析”。",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

/**
 * 参考答案卡片。单选题/多选题的答案字母放大；填空与简答使用正常正文层级，便于长文本阅读。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnalysisAnswerCard(
    result: AnalysisResult,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    revealAnswer: Boolean = true,
    onToggleRevealAnswer: (() -> Unit)? = null
) {
    val surfaceColor = MaterialTheme.colorScheme.surface
    val isDark = remember(surfaceColor) { surfaceColor.luminance() < 0.5f }
    val fontScale = LocalDensity.current.fontScale
    val isOutOfScope = result.status == "out_of_scope"
    val needsConfirmation = result.needsConfirmation
    val container = when {
        isOutOfScope -> MaterialTheme.colorScheme.surfaceVariant
        needsConfirmation -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surface
    }
    val onContainer = when {
        isOutOfScope -> MaterialTheme.colorScheme.onSurfaceVariant
        needsConfirmation -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.primary
    }
    val isChoice = result.questionType == "single" || result.questionType == "multiple"
    val answerStyle = when {
        compact -> MaterialTheme.typography.titleLarge
        isChoice -> MaterialTheme.typography.displaySmall
        else -> MaterialTheme.typography.bodyLarge
    }
    val plainAnswerText = remember(result.answerText) { result.answerText.toReadablePlainText() }
    val answerValue = when {
        isOutOfScope -> plainAnswerText.ifBlank { "本题不属于医学学习范围。" }
        needsConfirmation && result.answerDisplay == "未能确定答案" -> "信息不足，暂无法确定答案"
        else -> result.answerDisplay
    }
    val showAnswerText = result.answerText.isNotBlank() && result.answerText != result.answerDisplay
    val sideBySide = isChoice && !isOutOfScope && !needsConfirmation &&
        showAnswerText && result.answerText.length <= 24 && fontScale < 1.35f
    val cardBorderColor = when {
        isOutOfScope -> MaterialTheme.colorScheme.outlineVariant
        needsConfirmation -> MaterialTheme.colorScheme.tertiary.copy(alpha = if (isDark) 0.45f else 0.35f)
        else -> MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.34f else 0.22f)
    }
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = container),
        border = BorderStroke(1.dp, cardBorderColor)
    ) {
        Column(Modifier.padding(if (compact) 16.dp else 20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    when {
                        isOutOfScope -> Icons.Outlined.Info
                        needsConfirmation -> Icons.Outlined.ErrorOutline
                        else -> Icons.Outlined.CheckCircle
                    },
                    contentDescription = null,
                    tint = onContainer
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        isOutOfScope -> "非医学题目"
                        needsConfirmation -> "需要核对"
                        else -> "参考答案"
                    },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    color = onContainer,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2
                )
                Spacer(Modifier.width(8.dp))
                if (compact) {
                    Tag("预览", onContainer)
                } else if (!isOutOfScope) {
                    if (onToggleRevealAnswer != null) {
                        IconButton(
                            onClick = onToggleRevealAnswer,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                if (revealAnswer) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (revealAnswer) "遮挡答案自测" else "显示答案",
                                tint = onContainer,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    StatusChip(result.confidenceLabel)
                }
            }
            Spacer(Modifier.height(if (compact) 8.dp else 10.dp))
            if (!revealAnswer && !compact && !isOutOfScope) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                    shape = MaterialTheme.shapes.medium,
                    color = onContainer.copy(alpha = if (isDark) 0.14f else 0.08f),
                    border = BorderStroke(1.dp, onContainer.copy(alpha = if (isDark) 0.28f else 0.18f)),
                    onClick = { onToggleRevealAnswer?.invoke() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Visibility,
                            contentDescription = null,
                            tint = onContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            "答案已遮挡 · 点击揭晓",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = onContainer
                        )
                    }
                }
            } else if (sideBySide) {
                Row(verticalAlignment = Alignment.Bottom) {
                    SelectionContainer {
                        Text(
                            answerValue,
                            style = answerStyle,
                            fontWeight = FontWeight.Bold,
                            color = onContainer
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    SelectionContainer(modifier = Modifier.weight(1f)) {
                        Text(
                            result.answerText,
                            modifier = Modifier.padding(bottom = 4.dp),
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontSize = 19.sp,
                                lineHeight = 26.sp
                            ),
                            color = onContainer.copy(alpha = 0.90f)
                        )
                    }
                }
            } else {
                SelectionContainer {
                    Text(
                        answerValue,
                        style = answerStyle,
                        fontWeight = FontWeight.Bold,
                        color = onContainer
                    )
                }
                if (showAnswerText) {
                    Spacer(Modifier.height(8.dp))
                    SelectionContainer {
                        Text(
                            result.answerText,
                            style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                            color = onContainer.copy(alpha = 0.90f)
                        )
                    }
                }
            }
            if (!compact) {
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Tag(result.typeLabel(), onContainer)
                    if (result.status == "needs_confirmation") Tag("待确认", onContainer)
                    if (isOutOfScope) Tag("范围外", onContainer)
                }
            }
        }
    }
}

/** 题干常驻展示，不依赖默认收起的“详细解析”；空题干不占位。 */
@Composable
fun RecognizedQuestionCard(result: AnalysisResult, modifier: Modifier = Modifier) {
    if (result.recognizedQuestion.isBlank()) return
    SectionCard(
        modifier = modifier.testTag("recognized-question-card"),
        title = "识别到的题目"
    ) {
        SelectionContainer {
            Text(
                result.recognizedQuestion,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/** 选择题的选项原文对照；答案不在识别列表中时直接标出，避免只凭字母作答。 */
@Composable
fun SeenOptionsCard(result: AnalysisResult, modifier: Modifier = Modifier) {
    if (result.questionType != "single" && result.questionType != "multiple") return
    val answerLetters = remember(result.answer) { result.answer.mapNotNull(::singleOptionLetter).toSet() }
    val seenLetters = remember(result.optionsSeen) { result.optionsSeen.map { it.letter.uppercase() }.toSet() }
    val missingAnswerLetters = remember(answerLetters, seenLetters) { answerLetters.filterNot { it in seenLetters } }
    SectionCard(
        modifier = modifier.testTag("seen-options-card"),
        title = "识别到的选项"
    ) {
        if (result.optionsSeen.isEmpty()) {
            Text(
                "未能识别到选项原文，无法核对答案字母。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                result.optionsSeen.forEach { option ->
                    val isAnswer = option.letter.uppercase() in answerLetters
                    Row(verticalAlignment = Alignment.Top) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isAnswer) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            },
                            contentColor = if (isAnswer) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            }
                        ) {
                            Text(
                                option.letter,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            SelectionContainer {
                                Text(
                                    option.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            if (isAnswer) {
                                Text(
                                    "答案",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
        if (missingAnswerLetters.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                "答案 ${missingAnswerLetters.joinToString("、")} 不在识别到的选项中，请核对。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/** 详细解析：图片观察、选项分析、解题思路、知识点、易错点与调用信息。 */
@Composable
fun AnalysisDetails(result: AnalysisResult, modifier: Modifier = Modifier) {
    val detailBodyColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (result.warnings.isNotEmpty()) {
            SectionCard(title = "警示与提醒") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    result.warnings.forEach { warning ->
                        Text(
                            "· $warning",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        if (result.imageObservations.isNotEmpty()) {
            SectionCard(title = "图片观察") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    result.imageObservations.forEach { observation ->
                        Column {
                            Text(
                                observation.title,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                            SelectionContainer {
                                Text(
                                    observation.observation,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            if (observation.uncertainty.isNotBlank()) {
                                Text(
                                    "不确定：${observation.uncertainty}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
        if (result.optionAnalyses.isNotEmpty()) {
            val surfaceColor = MaterialTheme.colorScheme.surface
            val isDark = remember(surfaceColor) { surfaceColor.luminance() < 0.5f }
            val answerLetters = remember(result.answer) { result.answer.mapNotNull(::singleOptionLetter).toSet() }
            val classifiedOptions = remember(result.optionAnalyses, answerLetters) {
                result.optionAnalyses.map { option ->
                    val v = option.verdict.trim()
                    val optLetter = singleOptionLetter(option.option)
                    val explicitlyWrong = v.contains("错误") || v.contains("排除") ||
                        v.contains("不符合") || v.contains("不正确") || v.contains("干扰") ||
                        v.equals("incorrect", ignoreCase = true)
                    val isCorrect = (optLetter != null && optLetter in answerLetters) ||
                        (!explicitlyWrong && (v.contains("正确") || v.contains("符合") || v.contains("入选") || v.equals("correct", ignoreCase = true)))
                    ClassifiedOptionAnalysis(
                        analysis = option,
                        isCorrect = isCorrect,
                        isExcluded = !isCorrect && explicitlyWrong
                    )
                }
            }
            SectionCard(title = "选项分析") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    classifiedOptions.forEach { classified ->
                        val option = classified.analysis
                        val isCorrect = classified.isCorrect
                        val isExcluded = classified.isExcluded
                        val badgeContainer = when {
                            isCorrect -> if (isDark) OptionCorrectDarkBg else Green100
                            isExcluded -> if (isDark) OptionExcludedDarkBg else Red100
                            else -> MaterialTheme.colorScheme.secondaryContainer
                        }
                        val badgeContent = when {
                            isCorrect -> if (isDark) OptionCorrectDarkFg else Green700
                            isExcluded -> if (isDark) OptionExcludedDarkFg else Red700
                            else -> MaterialTheme.colorScheme.onSecondaryContainer
                        }
                        Row(verticalAlignment = Alignment.Top) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = badgeContainer
                            ) {
                                Text(
                                    option.option,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = badgeContent,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                if (option.verdict.isNotBlank()) {
                                    Text(
                                        option.verdict,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isCorrect || isExcluded) badgeContent else MaterialTheme.colorScheme.primary
                                    )
                                }
                                SelectionContainer {
                                    Text(
                                        option.reason,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = detailBodyColor
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (result.reasoningSteps.isNotEmpty()) {
            SectionCard(title = "解题思路") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    result.reasoningSteps.forEachIndexed { index, step ->
                        Row(verticalAlignment = Alignment.Top) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        "${index + 1}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    step.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (step.detail.isNotBlank()) {
                                    Spacer(Modifier.height(3.dp))
                                    SelectionContainer {
                                        Text(
                                            step.detail,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = detailBodyColor
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (result.keyPoints.isNotEmpty()) {
            BulletCard(
                title = "本题知识点",
                icon = {
                    Icon(
                        Icons.Outlined.Lightbulb,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                items = result.keyPoints
            )
        }
        if (result.pitfalls.isNotEmpty()) {
            BulletCard(
                title = "易错与鉴别",
                icon = {
                    Icon(
                        Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                },
                items = result.pitfalls
            )
        }
        if (result.usage.isAvailable) {
            SectionCard(title = "调用信息") {
                Text(
                    result.usage.shortLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Text(
            "以上为学习辅助解析，请结合教材、课程讲义和老师意见核对。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}

@Composable
fun AnalysisWarningCard(warnings: List<String>, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.WarningAmber, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("请留意", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            warnings.forEach {
                Text("· $it", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(3.dp))
            }
        }
    }
}

private fun singleOptionLetter(value: String): String? {
    val normalized = value.trim()
    if (normalized.length != 1) return null
    val letter = normalized[0]
    if (letter !in 'A'..'Z' && letter !in 'a'..'z') return null
    return letter.uppercase()
}

private fun AnalysisResult.typeLabel(): String = when (questionType.lowercase()) {
    "single" -> "单选题"
    "multiple" -> "多选题"
    "fill" -> "填空题"
    "short" -> "简答题"
    else -> "题型未定"
}

@Composable
private fun StatusChip(text: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun Tag(text: String, contentColor: Color) {
    Surface(
        shape = RoundedCornerShape(50),
        color = contentColor.copy(alpha = 0.12f)
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun BulletCard(
    title: String,
    icon: @Composable () -> Unit,
    items: List<String>
) {
    val bodyColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
    SectionCard(title = title) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items.forEach { item ->
                Row(verticalAlignment = Alignment.Top) {
                    icon()
                    Spacer(Modifier.width(8.dp))
                    SelectionContainer(modifier = Modifier.weight(1f)) {
                        Text(
                            item,
                            style = MaterialTheme.typography.bodyMedium,
                            color = bodyColor
                        )
                    }
                }
            }
        }
    }
}
