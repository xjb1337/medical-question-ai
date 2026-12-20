package com.xjb.medicalquestionai.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.view.Surface as AndroidSurface
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavController
import com.xjb.medicalquestionai.MainViewModel
import com.xjb.medicalquestionai.data.CaptureTarget
import com.xjb.medicalquestionai.data.ImageStore
import com.xjb.medicalquestionai.ui.components.AppTopBar
import com.xjb.medicalquestionai.ui.components.ErrorBanner
import com.xjb.medicalquestionai.ui.returnFromDetail
import com.xjb.medicalquestionai.ui.theme.BrandCyan
import com.xjb.medicalquestionai.ui.theme.BrandGradient
import com.xjb.medicalquestionai.ui.theme.BrandGradientEnd
import com.xjb.medicalquestionai.ui.theme.BrandMint
import kotlinx.coroutines.delay
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

@Composable
fun CameraScreen(
    viewModel: MainViewModel,
    navController: NavController,
    source: String,
    sessionId: String
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isImporting by viewModel.isImporting.collectAsStateWithLifecycle()
    val draft by viewModel.draft.collectAsStateWithLifecycle()
    val notice by viewModel.draftNotice.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    var autoAnalyze by rememberSaveable { mutableStateOf(draft.images.isEmpty()) }
    var shutterFlash by remember { mutableStateOf(false) }
    val flashAlpha by animateFloatAsState(
        targetValue = if (shutterFlash) 0.65f else 0f,
        animationSpec = tween(durationMillis = if (shutterFlash) 50 else 140),
        label = "shutter_flash"
    )
    LaunchedEffect(shutterFlash) {
        if (shutterFlash) {
            delay(60)
            shutterFlash = false
        }
    }
    val effectiveSessionId = sessionId.ifBlank { draft.sessionId }
    val snackbarHostState = remember { SnackbarHostState() }
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var permissionDenied by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var isCapturing by remember { mutableStateOf(false) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var torchOn by remember { mutableStateOf(false) }
    var zoomRatio by remember { mutableFloatStateOf(1f) }
    var maxZoom by remember { mutableFloatStateOf(4f) }
    var focusTapOffset by remember { mutableStateOf<Offset?>(null) }
    var captureToken by rememberSaveable { mutableStateOf<String?>(null) }
    val activity = context.findActivityOrNull()

    val galleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(ImageStore.MAX_IMAGES)
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addImages(uris)
            navController.navigate("home") {
                popUpTo("home") { inclusive = false }
                launchSingleTop = true
            }
        }
    }

    fun exitCamera() {
        viewModel.invalidateCameraCapture(captureToken)
        captureToken = null
        if (source == "next_question") {
            navController.navigate("home") {
                popUpTo("home") { inclusive = false }
                launchSingleTop = true
            }
        } else {
            navController.returnFromDetail()
        }
    }

    BackHandler { exitCamera() }

    LaunchedEffect(focusTapOffset) {
        if (focusTapOffset != null) {
            delay(850)
            focusTapOffset = null
        }
    }

    val latestCaptureToken = rememberUpdatedState(captureToken)
    DisposableEffect(lifecycleOwner, activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && activity?.isChangingConfigurations != true) {
                viewModel.invalidateCameraCapture(latestCaptureToken.value)
                captureToken = null
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (activity?.isChangingConfigurations != true) {
                viewModel.invalidateCameraCapture(latestCaptureToken.value)
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        permissionDenied = !granted
    }

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    DisposableEffect(lifecycleOwner, hasPermission) {
        if (!hasPermission) return@DisposableEffect onDispose { }
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val executor = ContextCompat.getMainExecutor(context)
        var disposed = false
        var boundProvider: ProcessCameraProvider? = null
        var boundUseCases = emptyArray<UseCase>()
        val listener = Runnable {
            if (disposed) return@Runnable
            try {
                val provider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setTargetRotation(previewView.display?.rotation ?: AndroidSurface.ROTATION_0)
                    .build()
                val boundCamera = provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    capture
                )
                camera = boundCamera
                maxZoom = (boundCamera.cameraInfo.zoomState.value?.maxZoomRatio ?: 4f).coerceAtMost(8f)
                zoomRatio = 1f
                boundProvider = provider
                boundUseCases = arrayOf(preview, capture)
                imageCapture = capture
                cameraError = null
            } catch (e: Exception) {
                cameraError = "相机启动失败：${e.message ?: "请检查设备相机"}"
            }
        }
        cameraProviderFuture.addListener(listener, executor)
        onDispose {
            disposed = true
            camera?.cameraControl?.enableTorch(false)
            boundProvider?.unbind(*boundUseCases)
            camera = null
            imageCapture = null
        }
    }

    LaunchedEffect(notice) {
        notice?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeDraftNotice()
        }
    }

    fun capture() {
        if (isCapturing || isImporting) return
        if (draft.images.size >= ImageStore.MAX_IMAGES) {
            cameraError = "最多添加 ${ImageStore.MAX_IMAGES} 张图片"
            return
        }
        val capture = imageCapture
        if (capture == null) {
            cameraError = "相机尚未准备好，请稍等片刻"
            return
        }
        val target: CaptureTarget = runCatching { viewModel.createCaptureTarget() }
            .getOrElse {
                cameraError = "无法创建照片文件：${it.message}"
                return
            }
        isCapturing = true
        shutterFlash = true
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        capture.targetRotation = previewView.display?.rotation ?: AndroidSurface.ROTATION_0
        val token = viewModel.beginCameraCapture()
        captureToken = token
        val outputOptions = ImageCapture.OutputFileOptions.Builder(target.file).build()
        capture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    viewModel.addCameraImage(target.uri, target.file, effectiveSessionId, token) {
                        if (autoAnalyze && settings.apiKeyConfigured && settings.modelSupportsImages) {
                            viewModel.startAnalysis { questionId ->
                                navController.navigate("result/$questionId") {
                                    popUpTo("home") { inclusive = false }
                                    launchSingleTop = true
                                }
                            }
                        } else {
                            navController.navigate("home") {
                                popUpTo("home") { inclusive = false }
                                launchSingleTop = true
                            }
                        }
                    }
                    isCapturing = false
                }

                override fun onError(exception: ImageCaptureException) {
                    viewModel.invalidateCameraCapture(token)
                    if (captureToken == token) captureToken = null
                    viewModel.deleteCapture(target.file)
                    cameraError = "拍照失败：${exception.message ?: "请重试"}"
                    isCapturing = false
                }
            }
        )
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = if (source == "next_question") "拍摄下一题" else "拍摄题目",
                onBack = { exitCamera() }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            if (cameraError != null) {
                Spacer(Modifier.height(8.dp))
                ErrorBanner(cameraError!!, onDismiss = { cameraError = null })
            }
            if (permissionDenied) {
                Spacer(Modifier.height(8.dp))
                ErrorBanner("相机权限被关闭。可重新授权或从相册选图。")
            }
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.Black)
                    .pointerInput(camera, hasPermission) {
                        if (!hasPermission) return@pointerInput
                        detectTapGestures { offset ->
                            val cam = camera ?: return@detectTapGestures
                            focusTapOffset = offset
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val point = previewView.meteringPointFactory.createPoint(offset.x, offset.y)
                            val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                .build()
                            cam.cameraControl.startFocusAndMetering(action)
                        }
                    }
                    .pointerInput(camera, hasPermission, maxZoom) {
                        if (!hasPermission) return@pointerInput
                        detectTransformGestures { _, _, zoom, _ ->
                            val cam = camera ?: return@detectTransformGestures
                            val next = (zoomRatio * zoom).coerceIn(1f, maxZoom)
                            zoomRatio = next
                            cam.cameraControl.setZoomRatio(next)
                        }
                    }
            ) {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxSize()
                )
                if (hasPermission) {
                    Canvas(Modifier.fillMaxSize().padding(28.dp)) {
                        val left = 0f
                        val right = size.width
                        val top = size.height * 0.2f
                        val bottom = size.height * 0.8f
                        val arm = 24.dp.toPx()
                        val stroke = 3.dp.toPx()
                        listOf(Offset(left, top), Offset(right, top), Offset(left, bottom), Offset(right, bottom))
                            .forEach { corner ->
                                val dx = if (corner.x == left) arm else -arm
                                val dy = if (corner.y == top) arm else -arm
                                drawLine(
                                    Color.White.copy(alpha = 0.85f), corner,
                                    Offset(corner.x + dx, corner.y), stroke
                                )
                                drawLine(
                                    Color.White.copy(alpha = 0.85f), corner,
                                    Offset(corner.x, corner.y + dy), stroke
                                )
                            }
                    }
                    focusTapOffset?.let { tap ->
                        val boxHalfPx = with(LocalDensity.current) { 28.dp.toPx() }
                        var reticleSettled by remember(tap) { mutableStateOf(false) }
                        LaunchedEffect(tap) { reticleSettled = true }
                        val reticleScale by animateFloatAsState(
                            targetValue = if (reticleSettled) 1f else 1.28f,
                            animationSpec = tween(180),
                            label = "af_scale"
                        )
                        Box(
                            modifier = Modifier
                                .offset {
                                    IntOffset(
                                        (tap.x - boxHalfPx).roundToInt(),
                                        (tap.y - boxHalfPx).roundToInt()
                                    )
                                }
                                .size(56.dp)
                                .scale(reticleScale)
                                .border(2.dp, Color.White, RoundedCornerShape(12.dp))
                        )
                    }
                    if (flashAlpha > 0.01f) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .alpha(flashAlpha)
                                .background(Color.White)
                        )
                    }
                }
                if (!hasPermission) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .background(Brush.linearGradient(BrandGradient))
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            drawCircle(
                                BrandMint.copy(alpha = 0.20f),
                                size.minDimension * 0.42f,
                                Offset(size.width * 0.92f, size.height * 0.14f)
                            )
                            drawCircle(
                                BrandCyan.copy(alpha = 0.18f),
                                size.minDimension * 0.30f,
                                Offset(size.width * 0.10f, size.height * 0.82f)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Outlined.CameraAlt,
                            contentDescription = null,
                            modifier = Modifier.size(54.dp),
                            tint = Color.White
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "需要相机权限才能拍摄题目",
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "也可以从相册导入已有题目照片",
                            color = Color.White,
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = BrandGradientEnd
                            )
                        ) {
                            Text("允许使用相机")
                        }
                        TextButton(
                            onClick = ::exitCamera,
                            colors = ButtonDefaults.textButtonColors(contentColor = Color.White)
                        ) {
                            Icon(
                                Icons.Outlined.PhotoLibrary,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("返回首页选图")
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (hasPermission && maxZoom >= 2f) {
                        val nextZoom = if (zoomRatio >= 1.5f) 1f else 2f
                        Surface(
                            onClick = {
                                zoomRatio = nextZoom
                                camera?.cameraControl?.setZoomRatio(nextZoom)
                            },
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.45f)
                        ) {
                            Text(
                                "${((zoomRatio * 10f).roundToInt() / 10f)}×",
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                    if (camera?.cameraInfo?.hasFlashUnit() == true) {
                        IconButton(
                            onClick = {
                                torchOn = !torchOn
                                camera?.cameraControl?.enableTorch(torchOn)
                            },
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.38f))
                        ) {
                            Icon(
                                if (torchOn) Icons.Outlined.FlashOn else Icons.Outlined.FlashOff,
                                contentDescription = if (torchOn) "关闭补光灯" else "打开补光灯",
                                tint = Color.White
                            )
                        }
                    }
                }
                Surface(
                    onClick = { autoAnalyze = !autoAnalyze },
                    shape = RoundedCornerShape(50),
                    color = if (autoAnalyze) MaterialTheme.colorScheme.primary.copy(alpha = 0.88f)
                    else Color.Black.copy(alpha = 0.45f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                ) {
                    Text(
                        if (autoAnalyze) "⚡ 拍完直接解析" else "拍完返回裁剪",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.Black.copy(alpha = 0.42f),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(12.dp)
                ) {
                    Text(
                        "拍全题干和所有选项 · 轻触对焦",
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = {
                        galleryPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    enabled = draft.images.size < ImageStore.MAX_IMAGES && !isCapturing && !isImporting,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(52.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Outlined.PhotoLibrary,
                            contentDescription = "相册导入",
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Button(
                    onClick = ::capture,
                    enabled = hasPermission && !isCapturing && !isImporting,
                    shape = CircleShape,
                    modifier = Modifier.size(78.dp)
                ) {
                    if (isCapturing || isImporting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(26.dp),
                            strokeWidth = 2.5.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Icon(
                            Icons.Outlined.CameraAlt,
                            contentDescription = "拍照",
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.width(56.dp)
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "${draft.images.size}/${ImageStore.MAX_IMAGES}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

private tailrec fun Context.findActivityOrNull(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivityOrNull()
    else -> null
}
