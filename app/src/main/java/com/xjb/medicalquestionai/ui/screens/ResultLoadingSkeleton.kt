package com.xjb.medicalquestionai.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjb.medicalquestionai.AnalysisStage
import com.xjb.medicalquestionai.AnalysisStageStatus
import com.xjb.medicalquestionai.AnalysisTaskStatus
import java.util.Locale

internal val DefaultProgressStageLabels = listOf(
    "准备图片",
    "上传题目",
    "等待模型响应",
    "接收答案",
    "核对答案"
)

internal fun formatElapsedTime(elapsedMs: Long): String {
    val totalSeconds = (elapsedMs / 1000L).coerceAtLeast(0L)
    return if (totalSeconds < 60L) {
        "${totalSeconds}s"
    } else {
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        String.format(Locale.CHINA, "%d分%02d秒", minutes, seconds)
    }
}

internal fun resolveDisplayStages(
    stages: List<AnalysisStage>,
    status: AnalysisTaskStatus?
): List<AnalysisStage> {
    if (stages.isNotEmpty()) return stages
    if (status == null) return emptyList()
    val currentIndex = when (status) {
        AnalysisTaskStatus.PREPARING -> 0
        AnalysisTaskStatus.UPLOADING -> 1
        AnalysisTaskStatus.WAITING -> 2
        AnalysisTaskStatus.RECEIVING -> 3
        AnalysisTaskStatus.VALIDATING -> 4
        AnalysisTaskStatus.COMPLETED -> DefaultProgressStageLabels.size
        else -> 0
    }
    return DefaultProgressStageLabels.mapIndexed { index, label ->
        val stageStatus = when {
            index < currentIndex -> AnalysisStageStatus.DONE
            index == currentIndex && status.isActive -> AnalysisStageStatus.RUNNING
            index == currentIndex && status == AnalysisTaskStatus.FAILED -> AnalysisStageStatus.FAILED
            else -> AnalysisStageStatus.PENDING
        }
        AnalysisStage(title = label, status = stageStatus)
    }
}

/**
 * 结果页等待态。答案和详细解析先以稳定尺寸占位，避免转圈结束后页面大幅跳动。
 */
@Composable
internal fun ResultLoadingSkeletonPage(
    modifier: Modifier = Modifier,
    elapsedMs: Long? = null,
    statusText: String = "正在生成解析",
    stages: List<AnalysisStage> = emptyList(),
    status: AnalysisTaskStatus? = null,
    backgroundHint: String? = "切到后台或返回首页也会继续解析"
) {
    val shimmer = rememberShimmerBrush()
    val displayStages = remember(stages, status) { resolveDisplayStages(stages, status) }
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("result-loading-skeleton"),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "loading-status", contentType = "loading-status") {
            ResultLoadingStatusCard(
                statusText = statusText,
                elapsedMs = elapsedMs,
                stages = displayStages,
                backgroundHint = backgroundHint
            )
        }
        item(key = "answer-skeleton", contentType = "answer-skeleton") {
            AnswerSkeletonCard(shimmer = shimmer)
        }
        item(key = "analysis-skeleton", contentType = "analysis-skeleton") {
            AnalysisSkeletonCard(shimmer = shimmer)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultLoadingStatusCard(
    statusText: String,
    elapsedMs: Long?,
    stages: List<AnalysisStage>,
    backgroundHint: String?
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .animateContentSize()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            statusText,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (elapsedMs != null) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text(
                                    formatElapsedTime(elapsedMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "通常需要 10–30 秒",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (stages.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                AnalysisStageList(stages = stages)
            }
            if (!backgroundHint.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    backgroundHint,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun AnalysisStageList(stages: List<AnalysisStage>) {
    val pulseTransition = rememberInfiniteTransition(label = "stage_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        stages.forEachIndexed { index, stage ->
            val isDone = stage.status == AnalysisStageStatus.DONE
            val isRunning = stage.status == AnalysisStageStatus.RUNNING
            val isFailed = stage.status == AnalysisStageStatus.FAILED
            val circleColor by animateColorAsState(
                targetValue = when {
                    isDone || isRunning -> MaterialTheme.colorScheme.primary
                    isFailed -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.surfaceVariant
                },
                animationSpec = tween(220),
                label = "stage_circle_color"
            )
            val contentColor = when {
                isDone || isRunning -> MaterialTheme.colorScheme.onPrimary
                isFailed -> MaterialTheme.colorScheme.onError
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .background(circleColor, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        isDone -> Icon(
                            Icons.Outlined.Check,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(13.dp)
                        )
                        isFailed -> Icon(
                            Icons.Outlined.Close,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(13.dp)
                        )
                        else -> Text(
                            "${index + 1}",
                            style = MaterialTheme.typography.labelSmall,
                            color = contentColor,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    stage.title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (isRunning) FontWeight.SemiBold else FontWeight.Normal,
                    color = when {
                        isRunning -> MaterialTheme.colorScheme.onSurface
                        isFailed -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                if (isRunning) {
                    Spacer(Modifier.width(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(12.dp)
                                .alpha(pulseAlpha),
                            strokeWidth = 1.6.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            "进行中",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium
                        )
                    }
                } else if (isFailed) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "失败",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
internal fun AnswerSkeletonCard(shimmer: Brush = rememberShimmerBrush()) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.30f else 0.20f)
        )
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "参考答案",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                SkeletonPill(width = 72.dp, height = 26.dp, shimmer = shimmer, container = true)
            }
            Spacer(Modifier.height(22.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SkeletonBar(
                    modifier = Modifier.size(width = 58.dp, height = 48.dp),
                    shimmer = shimmer,
                    radius = 12.dp
                )
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    SkeletonBar(fraction = 0.56f, height = 24.dp, shimmer = shimmer)
                    SkeletonBar(fraction = 0.38f, height = 14.dp, shimmer = shimmer)
                }
            }
            Spacer(Modifier.height(20.dp))
            SkeletonBar(fraction = 0.48f, height = 13.dp, shimmer = shimmer)
        }
    }
}

@Composable
internal fun AnalysisSkeletonCard(shimmer: Brush = rememberShimmerBrush()) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "详细解析",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "生成中",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(Modifier.height(6.dp))
            SkeletonBar(fraction = 0.66f, height = 12.dp, shimmer = shimmer)
            Spacer(Modifier.height(18.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SkeletonBar(fraction = 0.94f, height = 14.dp, shimmer = shimmer)
                SkeletonBar(fraction = 0.86f, height = 14.dp, shimmer = shimmer)
                SkeletonBar(fraction = 0.58f, height = 14.dp, shimmer = shimmer)
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SkeletonPill(width = 76.dp, height = 30.dp, shimmer = shimmer, modifier = Modifier.weight(1f))
                SkeletonPill(width = 76.dp, height = 30.dp, shimmer = shimmer, modifier = Modifier.weight(1f))
                SkeletonPill(width = 76.dp, height = 30.dp, shimmer = shimmer, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun rememberShimmerBrush(): Brush {
    val transition = rememberInfiniteTransition(label = "skeleton_shimmer")
    val shift by transition.animateFloat(
        initialValue = -320f,
        targetValue = 960f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer_shift"
    )
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val base = MaterialTheme.colorScheme.primary
    val lowAlpha = if (isDark) 0.08f else 0.05f
    val highAlpha = if (isDark) 0.22f else 0.16f
    return Brush.linearGradient(
        colors = listOf(
            base.copy(alpha = lowAlpha),
            base.copy(alpha = highAlpha),
            base.copy(alpha = lowAlpha)
        ),
        start = Offset(shift, 0f),
        end = Offset(shift + 320f, 140f)
    )
}

@Composable
private fun SkeletonBar(
    shimmer: Brush,
    modifier: Modifier = Modifier,
    fraction: Float = 1f,
    height: Dp = 14.dp,
    radius: Dp = 999.dp
) {
    Box(
        modifier = modifier
            .fillMaxWidth(fraction)
            .height(height)
            .clip(RoundedCornerShape(radius))
            .background(shimmer)
    )
}

@Composable
private fun SkeletonPill(
    width: Dp,
    height: Dp,
    shimmer: Brush,
    modifier: Modifier = Modifier,
    container: Boolean = false
) {
    val fillModifier = if (container) {
        Modifier.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
    } else {
        Modifier.background(shimmer)
    }
    Box(
        modifier = modifier
            .width(width)
            .height(height)
            .clip(RoundedCornerShape(999.dp))
            .then(fillModifier)
    )
}
