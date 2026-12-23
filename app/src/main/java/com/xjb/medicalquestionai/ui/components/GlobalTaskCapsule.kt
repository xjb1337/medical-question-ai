package com.xjb.medicalquestionai.ui.components

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjb.medicalquestionai.TaskBannerKind
import com.xjb.medicalquestionai.TaskBannerState
import com.xjb.medicalquestionai.ui.theme.BrandMint
import kotlinx.coroutines.delay

/**
 * Floating task status capsule anchored directly above the bottom navigation bar.
 * Shows live progress with a stop button while active, or semantic completion/failure/cancelled
 * states with a quick tap-to-view action and dismiss button.
 */
@Composable
fun GlobalTaskCapsule(
    banner: TaskBannerState?,
    onOpen: (TaskBannerState) -> Unit,
    onStop: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    fallbackElapsedMs: Long = 0L
) {
    // Keep the last non-null banner while AnimatedVisibility exits so text doesn't vanish mid-fade.
    var lastBanner by remember { mutableStateOf(banner) }
    if (banner != null) {
        lastBanner = banner
    }

    AnimatedVisibility(
        visible = banner != null,
        modifier = modifier.fillMaxWidth(),
        enter = slideInVertically(animationSpec = tween(240)) { it / 2 } + fadeIn(tween(180)),
        exit = slideOutVertically(animationSpec = tween(180)) { it / 2 } + fadeOut(tween(140))
    ) {
        val current = banner ?: lastBanner ?: return@AnimatedVisibility
        GlobalTaskCapsuleCard(
            banner = current,
            fallbackElapsedMs = fallbackElapsedMs,
            onOpen = { onOpen(current) },
            onStop = onStop,
            onDismiss = onDismiss
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GlobalTaskCapsuleCard(
    banner: TaskBannerState,
    fallbackElapsedMs: Long,
    onOpen: () -> Unit,
    onStop: () -> Unit,
    onDismiss: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.surface.luminance() < 0.5f
    val isLargeFont = LocalConfiguration.current.fontScale >= 1.5f

    val tickerElapsedMs by produceState(
        initialValue = if (banner.isActive && banner.startedAtElapsedRealtime > 0L) {
            (SystemClock.elapsedRealtime() - banner.startedAtElapsedRealtime).coerceAtLeast(0L)
        } else {
            0L
        },
        banner.requestId,
        banner.isActive,
        banner.startedAtElapsedRealtime,
        banner.kind
    ) {
        if (!banner.isActive || banner.startedAtElapsedRealtime <= 0L) return@produceState
        while (true) {
            value = (SystemClock.elapsedRealtime() - banner.startedAtElapsedRealtime).coerceAtLeast(0L)
            delay(1000L)
        }
    }

    val displayedElapsedMs = when {
        banner.isActive && banner.startedAtElapsedRealtime > 0L -> tickerElapsedMs
        banner.isActive && banner.kind == TaskBannerKind.ANALYZING -> fallbackElapsedMs.coerceAtLeast(0L)
        else -> 0L
    }

    val containerColor: Color
    val contentColor: Color
    val subtitleColor: Color
    val borderColor: Color
    val accentColor: Color

    if (banner.isActive) {
        containerColor = colorScheme.surface
        contentColor = colorScheme.onSurface
        subtitleColor = colorScheme.onSurfaceVariant
        borderColor = colorScheme.primary.copy(alpha = if (isDark) 0.55f else 0.35f)
        accentColor = colorScheme.primary
    } else {
        when (banner.kind) {
            TaskBannerKind.COMPLETED -> {
                containerColor = colorScheme.primaryContainer
                contentColor = colorScheme.onPrimaryContainer
                subtitleColor = colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                borderColor = if (isDark) {
                    BrandMint.copy(alpha = 0.55f)
                } else {
                    colorScheme.primary.copy(alpha = 0.4f)
                }
                accentColor = if (isDark) BrandMint else colorScheme.primary
            }

            TaskBannerKind.FAILED -> {
                containerColor = colorScheme.errorContainer
                contentColor = colorScheme.onErrorContainer
                subtitleColor = colorScheme.onErrorContainer.copy(alpha = 0.88f)
                borderColor = colorScheme.error.copy(alpha = 0.45f)
                accentColor = colorScheme.error
            }

            else -> {
                containerColor = colorScheme.surfaceVariant
                contentColor = colorScheme.onSurfaceVariant
                subtitleColor = colorScheme.onSurfaceVariant.copy(alpha = 0.88f)
                borderColor = colorScheme.outlineVariant
                accentColor = colorScheme.onSurfaceVariant
            }
        }
    }

    val titleText = when {
        banner.isActive -> banner.title.ifBlank {
            if (banner.kind == TaskBannerKind.FOLLOW_UP) "正在生成追问" else "正在解析题目"
        }
        banner.kind == TaskBannerKind.COMPLETED -> banner.title.trim().let { raw ->
            when {
                raw.isEmpty() -> "已完成 · 点击查看"
                raw.contains("查看") || raw.contains("点击") -> raw
                else -> "$raw · 点击查看"
            }
        }
        banner.kind == TaskBannerKind.FAILED -> banner.title.ifBlank { "解析失败 · 点击查看" }
        else -> banner.title.ifBlank { "已停止 · 点击查看" }
    }

    val subtitleText = when {
        banner.isActive -> banner.answerSnippet?.takeIf { it.isNotBlank() }
            ?: banner.detail.ifBlank { "后台持续解析中，点击查看进度" }
        banner.kind == TaskBannerKind.COMPLETED -> banner.answerSnippet?.takeIf { it.isNotBlank() }
            ?: banner.detail.ifBlank { "点击查看完整解析" }
        banner.kind == TaskBannerKind.FAILED -> banner.detail.ifBlank { "点击查看详情并重试" }
        else -> banner.detail.ifBlank { "点击返回该题" }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = containerColor,
            contentColor = contentColor,
            border = BorderStroke(1.dp, borderColor),
            tonalElevation = 2.dp,
            shadowElevation = 6.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onOpen)
                    .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LeadingStatusIndicator(
                    banner = banner,
                    accentColor = accentColor,
                    isActive = banner.isActive
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = titleText,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
                            maxLines = if (isLargeFont) 2 else 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        if (banner.isActive) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = colorScheme.primaryContainer.copy(alpha = 0.72f),
                                modifier = Modifier.align(Alignment.CenterVertically)
                            ) {
                                Text(
                                    text = formatCapsuleElapsed(displayedElapsedMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    if (subtitleText.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = subtitleText,
                            style = MaterialTheme.typography.bodySmall,
                            color = subtitleColor,
                            maxLines = if (isLargeFont) 2 else 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.width(4.dp))
                if (banner.isActive) {
                    TextButton(
                        onClick = onStop,
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = colorScheme.error
                        )
                    ) {
                        Text(
                            text = "停止",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                } else {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "关闭任务提示",
                            tint = contentColor.copy(alpha = 0.85f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LeadingStatusIndicator(
    banner: TaskBannerState,
    accentColor: Color,
    isActive: Boolean
) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(accentColor.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
    ) {
        if (isActive) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.2.dp,
                color = accentColor
            )
        } else {
            val icon = when (banner.kind) {
                TaskBannerKind.COMPLETED -> Icons.Outlined.CheckCircle
                TaskBannerKind.FAILED -> Icons.Outlined.ErrorOutline
                else -> Icons.Outlined.Cancel
            }
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

private fun formatCapsuleElapsed(elapsedMs: Long): String {
    val totalSeconds = (elapsedMs / 1000L).coerceAtLeast(0L)
    if (totalSeconds < 60L) {
        return "${totalSeconds}s"
    }
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "${minutes}:${seconds.toString().padStart(2, '0')}"
}
