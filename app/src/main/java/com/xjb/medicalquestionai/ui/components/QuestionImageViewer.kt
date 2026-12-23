package com.xjb.medicalquestionai.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import coil.size.Size
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

/** Reads the saved question file, independently of the small card thumbnail request. */
@Composable
fun QuestionImageViewer(paths: List<String>, initialIndex: Int = 0, onDismiss: () -> Unit) {
    if (paths.isEmpty()) return
    val safeInitial = initialIndex.coerceIn(paths.indices)
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { paths.size })
    val scope = rememberCoroutineScope()
    var pageZoomed by remember { mutableStateOf(false) }
    val index = pagerState.currentPage
    LaunchedEffect(pagerState.currentPage) { pageZoomed = false }
    FullScreenImageDialog(onDismiss = onDismiss, containerColor = Color(0xFF10151B)) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "原题图片 ${index + 1}/${paths.size}",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 8.dp)
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "关闭图片查看", tint = Color.White)
                }
            }
            Text(
                if (paths.size > 1) "左右滑动切换 · 双指缩放 · 双击放大" else "双指缩放 · 拖动查看 · 双击放大",
                color = Color(0xFFC8D6DB),
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            )
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = !pageZoomed,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) { page ->
                key(paths[page], page) {
                    ZoomableQuestionImage(
                        path = paths[page],
                        modifier = Modifier.fillMaxSize(),
                        onZoomChanged = { zoomed ->
                            if (page == pagerState.currentPage) pageZoomed = zoomed
                        }
                    )
                }
            }
            if (paths.size > 1) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { scope.launch { pagerState.animateScrollToPage((index - 1).coerceAtLeast(0)) } },
                        enabled = index > 0
                    ) {
                        Icon(
                            Icons.Outlined.ChevronLeft,
                            "上一张",
                            tint = if (index > 0) Color.White else Color.White.copy(alpha = 0.35f)
                        )
                    }
                    IconButton(
                        onClick = { scope.launch { pagerState.animateScrollToPage((index + 1).coerceAtMost(paths.lastIndex)) } },
                        enabled = index < paths.lastIndex
                    ) {
                        Icon(
                            Icons.Outlined.ChevronRight,
                            "下一张",
                            tint = if (index < paths.lastIndex) Color.White else Color.White.copy(alpha = 0.35f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoomableQuestionImage(
    path: String,
    modifier: Modifier,
    onZoomChanged: (Boolean) -> Unit = {}
) {
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    fun bound(value: Offset, zoom: Float): Offset {
        val x = viewport.width * (zoom - 1f) / 2f
        val y = viewport.height * (zoom - 1f) / 2f
        return Offset(value.x.coerceIn(-x, x), value.y.coerceIn(-y, y))
    }
    fun setZoom(value: Float) {
        scale = value.coerceIn(1f, 6f)
        offset = bound(offset, scale)
        onZoomChanged(scale > 1.01f)
    }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 6f)
        offset = bound(offset + pan, scale)
        onZoomChanged(scale > 1.01f)
    }
    val context = LocalContext.current
    val request = remember(path, context) {
        ImageRequest.Builder(context).data(File(path)).size(Size.ORIGINAL).build()
    }
    Column(modifier) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .onSizeChanged { viewport = it }
                .transformable(transform)
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = {
                        offset = Offset.Zero
                        scale = if (scale > 1f) 1f else 3f
                        onZoomChanged(scale > 1.01f)
                    })
                },
            contentAlignment = Alignment.Center
        ) {
            SubcomposeAsyncImage(
                model = request,
                contentDescription = "放大查看的原题图片",
                contentScale = ContentScale.Fit,
                loading = {
                    Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(32.dp),
                            color = Color.White,
                            strokeWidth = 2.5.dp
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "正在加载原图…",
                            color = Color(0xFFC8D6DB),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                },
                error = {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color.White.copy(alpha = 0.08f)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    Icons.Outlined.BrokenImage,
                                    contentDescription = null,
                                    tint = Color(0xFFC8D6DB),
                                    modifier = Modifier.size(32.dp)
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "图片无法读取，可能已被删除",
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodyMedium,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    }
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.48f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { setZoom(scale / 1.5f) }, enabled = scale > 1f) {
                    Icon(
                        Icons.Outlined.ZoomOut,
                        "缩小",
                        tint = if (scale > 1f) Color.White else Color.White.copy(alpha = 0.35f)
                    )
                }
                Text(
                    "${(scale * 100).roundToInt()}%",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.widthIn(min = 52.dp)
                )
                IconButton(onClick = { setZoom(scale * 1.5f) }, enabled = scale < 6f) {
                    Icon(
                        Icons.Outlined.ZoomIn,
                        "放大",
                        tint = if (scale < 6f) Color.White else Color.White.copy(alpha = 0.35f)
                    )
                }
                IconButton(onClick = { scale = 1f; offset = Offset.Zero; onZoomChanged(false) }) {
                    Icon(Icons.Outlined.RestartAlt, "还原", tint = Color.White)
                }
            }
        }
    }
}
