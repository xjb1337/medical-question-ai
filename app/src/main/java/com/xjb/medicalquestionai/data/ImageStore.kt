package com.xjb.medicalquestionai.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

data class CaptureTarget(val file: File, val uri: Uri)

class ImageImportException(message: String, cause: Throwable? = null) : Exception(message, cause)

class ImageStore(private val context: Context) {

    private val imagesDir: File by lazy {
        File(context.filesDir, "question_images").apply { mkdirs() }
    }

    suspend fun importImage(uri: Uri): DraftImage = withContext(Dispatchers.IO) {
        val tempSource = File.createTempFile("src_tmp_", ".img", imagesDir)
        val token = imageToken()
        var sourceOutput: File? = null
        val displayOutput = File(imagesDir, "$DERIVED_PREFIX$token.jpg")
        var displayBitmap: Bitmap? = null
        try {
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: throw ImageImportException("无法读取这张图片，请重新选择或换一张图片")
            inputStream.use { input ->
                FileOutputStream(tempSource).use { output -> input.copyTo(output) }
            }

            val bounds = decodeBounds(tempSource)
                ?: throw ImageImportException("图片格式无法识别，请换一张 JPG、PNG 或 WEBP 图片")
            val originalWidth = bounds.outWidth
            val originalHeight = bounds.outHeight
            val sourceExt = sourceExtensionFor(bounds.outMimeType)
            val finalSource = File(imagesDir, "$SOURCE_PREFIX$token.$sourceExt")
            moveFileReplacing(tempSource, finalSource)
            sourceOutput = finalSource

            val orientation = readOrientation(finalSource)
            val (orientedWidth, orientedHeight) = orientedDimensions(originalWidth, originalHeight, orientation)

            // 仅做一次面向 MAX_DIMENSION 的解码与压缩，不再把原图解码到 4096px 二次编码为 q=95 JPEG。
            val options = BitmapFactory.Options().apply {
                inSampleSize = calculateUploadSampleSize(originalWidth, originalHeight)
                inPreferredConfig = preferredConfigFor(bounds)
            }
            val decoded = BitmapFactory.decodeFile(finalSource.absolutePath, options)
                ?: throw ImageImportException("图片解码失败，请换一张图片重试")
            displayBitmap = scaleDownTo(applyOrientation(decoded, orientation), MAX_DIMENSION)
            writeBitmap(displayOutput, displayBitmap, JPEG_QUALITY)

            DraftImage(
                id = UUID.randomUUID().toString(),
                path = displayOutput.absolutePath,
                width = orientedWidth,
                height = orientedHeight,
                sizeBytes = displayOutput.length(),
                warnings = importWarnings(originalWidth, originalHeight),
                sourcePath = finalSource.absolutePath
            )
        } catch (e: ImageImportException) {
            sourceOutput?.delete()
            displayOutput.delete()
            throw e
        } catch (e: SecurityException) {
            sourceOutput?.delete()
            displayOutput.delete()
            throw ImageImportException("没有权限读取这张图片，请重新选择", e)
        } catch (e: OutOfMemoryError) {
            sourceOutput?.delete()
            displayOutput.delete()
            throw ImageImportException("图片过大，设备内存不足，请先缩小图片后重试", e)
        } catch (e: Exception) {
            sourceOutput?.delete()
            displayOutput.delete()
            throw ImageImportException("图片处理失败，请重试或换一张图片", e)
        } finally {
            displayBitmap?.recycle()
            if (tempSource.exists()) tempSource.delete()
        }
    }

    suspend fun rotate(path: String, degrees: Int): ImageMeta = withContext(Dispatchers.IO) {
        val displayFile = File(path)
        require(displayFile.exists()) { "图片文件不存在" }
        val sourceFile = cropSource(displayFile)
        val source = try {
            decodeBounded(sourceFile, MAX_SOURCE_DIMENSION) ?: error("图片解码失败")
        } catch (e: OutOfMemoryError) {
            throw ImageImportException("图片过大，设备内存不足，请换一张图片或重新拍摄", e)
        }
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        val rotated = try {
            Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        } catch (e: OutOfMemoryError) {
            source.recycle()
            throw ImageImportException("图片过大，设备内存不足，无法完成旋转", e)
        }
        if (rotated !== source) source.recycle()
        var upload: Bitmap? = null
        try {
            if (isOwnedImage(displayFile)) {
                val sourceTarget = sourceJpegTargetFor(displayFile)
                writeBitmap(sourceTarget, rotated, SOURCE_JPEG_QUALITY)
                cleanupOtherSourceSiblings(displayFile, sourceTarget)
                upload = scaleDownTo(rotated, MAX_DIMENSION)
                writeBitmap(displayFile, upload, JPEG_QUALITY)
                ImageMeta(
                    width = rotated.width,
                    height = rotated.height,
                    sizeBytes = displayFile.length(),
                    sourcePath = sourceTarget.absolutePath
                )
            } else {
                writeBitmap(displayFile, rotated, SOURCE_JPEG_QUALITY)
                ImageMeta(rotated.width, rotated.height, displayFile.length())
            }
        } catch (e: OutOfMemoryError) {
            throw ImageImportException("图片过大，设备内存不足，无法保存旋转结果", e)
        } finally {
            if (upload != null && upload !== rotated) upload.recycle()
            rotated.recycle()
        }
    }

    suspend fun cropCopy(path: String, rect: android.graphics.RectF): DraftImage = withContext(Dispatchers.IO) {
        val displayFile = File(path)
        require(displayFile.exists()) { "图片文件不存在" }
        val cropped = try {
            decodeCrop(cropSource(displayFile), rect)
        } catch (e: OutOfMemoryError) {
            throw ImageImportException("裁剪区域过大，设备内存不足，请缩小范围后重试", e)
        }
        val token = imageToken()
        val sourceOutput = File(imagesDir, "$SOURCE_PREFIX$token.jpg")
        val displayOutput = File(imagesDir, "$DERIVED_PREFIX$token.jpg")
        var upload: Bitmap? = null
        try {
            writeBitmap(sourceOutput, cropped, SOURCE_JPEG_QUALITY)
            upload = scaleDownTo(cropped, MAX_DIMENSION)
            writeBitmap(displayOutput, upload, JPEG_QUALITY)
            DraftImage(
                id = UUID.randomUUID().toString(),
                path = displayOutput.absolutePath,
                width = cropped.width,
                height = cropped.height,
                sizeBytes = displayOutput.length(),
                warnings = cropWarnings(cropped.width, cropped.height, keepOriginal = true),
                sourcePath = sourceOutput.absolutePath
            )
        } catch (e: OutOfMemoryError) {
            sourceOutput.delete()
            displayOutput.delete()
            throw ImageImportException("图片过大，设备内存不足，无法保存裁剪结果", e)
        } catch (e: Exception) {
            sourceOutput.delete()
            displayOutput.delete()
            throw e
        } finally {
            if (upload != null && upload !== cropped) upload.recycle()
            cropped.recycle()
        }
    }

    suspend fun cropInPlace(path: String, rect: android.graphics.RectF): ImageMeta = withContext(Dispatchers.IO) {
        val displayFile = File(path)
        require(displayFile.exists()) { "图片文件不存在" }
        val cropped = try {
            decodeCrop(cropSource(displayFile), rect)
        } catch (e: OutOfMemoryError) {
            throw ImageImportException("裁剪区域过大，设备内存不足，请缩小范围后重试", e)
        }
        var upload: Bitmap? = null
        try {
            if (isOwnedImage(displayFile)) {
                val sourceTarget = sourceJpegTargetFor(displayFile)
                writeBitmap(sourceTarget, cropped, SOURCE_JPEG_QUALITY)
                cleanupOtherSourceSiblings(displayFile, sourceTarget)
                upload = scaleDownTo(cropped, MAX_DIMENSION)
                writeBitmap(displayFile, upload, JPEG_QUALITY)
                ImageMeta(
                    width = cropped.width,
                    height = cropped.height,
                    sizeBytes = displayFile.length(),
                    warnings = cropWarnings(cropped.width, cropped.height, keepOriginal = false),
                    sourcePath = sourceTarget.absolutePath
                )
            } else {
                writeBitmap(displayFile, cropped, SOURCE_JPEG_QUALITY)
                ImageMeta(
                    width = cropped.width,
                    height = cropped.height,
                    sizeBytes = displayFile.length(),
                    warnings = cropWarnings(cropped.width, cropped.height, keepOriginal = false)
                )
            }
        } catch (e: OutOfMemoryError) {
            throw ImageImportException("图片过大，设备内存不足，无法保存裁剪结果", e)
        } finally {
            if (upload != null && upload !== cropped) upload.recycle()
            cropped.recycle()
        }
    }

    fun handleFor(path: String): File = File(path)

    /** 删除展示图及其同 token 的高清源图；外部路径不会被删除。 */
    fun delete(path: String) {
        val file = ownedImage(path) ?: return
        val candidates = when {
            file.name.startsWith(DERIVED_PREFIX) -> listOf(file) + sourceSiblingsFor(file)
            file.name.startsWith(SOURCE_PREFIX) -> listOf(file) + displaySiblingsFor(file)
            else -> listOf(file)
        }
        candidates.distinctBy { it.absolutePath }
            .forEach { if (it.exists()) it.delete() }
    }

    fun deleteAll(paths: Iterable<String>) {
        paths.forEach(::delete)
    }

    fun createCaptureTarget(): CaptureTarget {
        val dir = File(context.cacheDir, "captures").apply { mkdirs() }
        val file = File.createTempFile("camera_", ".jpg", dir)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return CaptureTarget(file, uri)
    }

    fun deleteCapture(file: File) {
        if (file.exists()) file.delete()
    }

    /**
     * 上传入口的最后一道尺寸保险。新导入图片通常直接读取派生图；
     * 旧图或调用方误传高清源图时，会在内存中直接编码一份 ≤1440 的 JPEG。
     */
    fun readBase64(path: String): String {
        val file = File(path)
        val bounds = decodeBounds(file) ?: error("图片文件不存在或无法读取")
        val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
        val isJpeg = bounds.outMimeType.equals("image/jpeg", ignoreCase = true) ||
            (bounds.outMimeType.isNullOrBlank() && file.extension.lowercase() in JPEG_EXTENSIONS)
        val alreadyUploadReady = maxSide <= MAX_DIMENSION &&
            isJpeg &&
            !file.name.startsWith(SOURCE_PREFIX)
        return try {
            if (alreadyUploadReady) {
                val bytes = readFileBytesExact(file)
                android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            } else {
                encodeUploadJpegBase64(file, bounds)
            }
        } catch (e: OutOfMemoryError) {
            throw ImageImportException("图片过大，设备内存不足，请减少图片数量或缩小图片后重试", e)
        }
    }

    fun totalBytes(paths: List<String>): Long = paths.sumOf { File(it).length() }

    private fun importWarnings(originalWidth: Int, originalHeight: Int): List<String> = buildList {
        if (originalWidth < LOW_RES_THRESHOLD || originalHeight < LOW_RES_THRESHOLD) {
            add("分辨率偏低，建议靠近重拍以保证文字清晰")
        }
        if (maxOf(originalWidth, originalHeight) > HIGH_RES_THRESHOLD) {
            add("已保留高清源图，上传时会自动压缩")
        }
    }

    private fun cropWarnings(width: Int, height: Int, keepOriginal: Boolean): List<String> = buildList {
        if (keepOriginal) add("由上一张图片裁剪生成，原图已保留")
        if (minOf(width, height) < MIN_CROP_SHORT_SIDE) {
            add(
                "裁剪后短边仅 ${minOf(width, height)}px（低于 ${MIN_CROP_SHORT_SIDE}px），" +
                    "文字可能不清晰，建议扩大裁剪范围或重拍"
            )
        }
    }

    private fun encodeUploadJpegBase64(file: File, bounds: BitmapFactory.Options): String {
        val options = BitmapFactory.Options().apply {
            inSampleSize = calculateUploadSampleSize(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = preferredConfigFor(bounds)
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, options) ?: error("图片解码失败")
        val bitmap = scaleDownTo(applyOrientation(decoded, readOrientation(file)), MAX_DIMENSION)
        val initialCapacity = file.length().coerceIn(32L * 1024, 512L * 1024).toInt()
        val out = ExposedByteArrayOutputStream(initialCapacity)
        try {
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out) || out.size() <= 0) {
                throw ImageImportException("图片压缩失败，请重试")
            }
            return out.toBase64NoWrap()
        } finally {
            bitmap.recycle()
        }
    }

    private fun readFileBytesExact(file: File): ByteArray {
        val len = file.length()
        if (len <= 0L || len > Int.MAX_VALUE) return file.readBytes()
        val expected = len.toInt()
        val buffer = ByteArray(expected)
        var offset = 0
        FileInputStream(file).use { input ->
            while (offset < expected) {
                val read = input.read(buffer, offset, expected - offset)
                if (read <= 0) break
                offset += read
            }
            if (offset == expected && input.read() == -1) {
                return buffer
            }
        }
        return file.readBytes()
    }

    private fun decodeCrop(sourceFile: File, rect: android.graphics.RectF): Bitmap {
        val bounds = decodeBounds(sourceFile) ?: error("图片解码失败")
        val orientation = readOrientation(sourceFile)
        val rawRect = mapOrientedRectToRaw(rect, orientation)
        val region = normalizedCrop(bounds.outWidth, bounds.outHeight, rawRect)
        val decoded = FileInputStream(sourceFile).use { stream ->
            @Suppress("DEPRECATION")
            val decoder = BitmapRegionDecoder.newInstance(stream, false)
                ?: error("无法解码图片裁剪区域")
            try {
                val options = BitmapFactory.Options().apply {
                    inSampleSize = calculateSampleSize(region[2], region[3], MAX_SOURCE_DIMENSION)
                    inPreferredConfig = preferredConfigFor(bounds)
                }
                decoder.decodeRegion(
                    android.graphics.Rect(region[0], region[1], region[0] + region[2], region[1] + region[3]),
                    options
                ) ?: error("裁剪图片解码失败")
            } finally {
                decoder.recycle()
            }
        }
        return applyOrientation(decoded, orientation)
    }

    private fun decodeBounded(file: File, maxDimension: Int): Bitmap? {
        val bounds = decodeBounds(file) ?: return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = calculateSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
            inPreferredConfig = preferredConfigFor(bounds)
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, options) ?: return null
        return scaleDownTo(applyOrientation(decoded, readOrientation(file)), maxDimension)
    }

    private fun decodeBounds(file: File): BitmapFactory.Options? {
        if (!file.isFile) return null
        return BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { options ->
            BitmapFactory.decodeFile(file.absolutePath, options)
        }.takeIf { it.outWidth > 0 && it.outHeight > 0 }
    }

    private fun preferredConfigFor(bounds: BitmapFactory.Options): Bitmap.Config =
        if (bounds.outMimeType.equals("image/jpeg", ignoreCase = true)) {
            Bitmap.Config.RGB_565
        } else {
            Bitmap.Config.ARGB_8888
        }

    private fun sourceExtensionFor(mimeType: String?): String = when (mimeType?.lowercase()) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        else -> "jpg"
    }

    private fun readOrientation(file: File): Int = runCatching {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun orientedDimensions(width: Int, height: Int, orientation: Int): Pair<Int, Int> =
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_ROTATE_270,
            ExifInterface.ORIENTATION_TRANSPOSE,
            ExifInterface.ORIENTATION_TRANSVERSE -> height to width
            else -> width to height
        }

    private fun mapOrientedRectToRaw(rect: android.graphics.RectF, orientation: Int): android.graphics.RectF {
        val l = rect.left.coerceIn(0f, 1f)
        val t = rect.top.coerceIn(0f, 1f)
        val r = rect.right.coerceIn(l, 1f)
        val b = rect.bottom.coerceIn(t, 1f)
        fun inv(ox: Float, oy: Float): Pair<Float, Float> = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> oy to (1f - ox)
            ExifInterface.ORIENTATION_ROTATE_180 -> (1f - ox) to (1f - oy)
            ExifInterface.ORIENTATION_ROTATE_270 -> (1f - oy) to ox
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> (1f - ox) to oy
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> ox to (1f - oy)
            ExifInterface.ORIENTATION_TRANSPOSE -> oy to ox
            ExifInterface.ORIENTATION_TRANSVERSE -> (1f - oy) to (1f - ox)
            else -> ox to oy
        }
        val (x1, y1) = inv(l, t)
        val (x2, y2) = inv(r, b)
        return android.graphics.RectF(
            minOf(x1, x2),
            minOf(y1, y2),
            maxOf(x1, x2),
            maxOf(y1, y2)
        )
    }

    private fun writeBitmap(file: File, bitmap: Bitmap, quality: Int) {
        val parent = file.parentFile ?: error("图片目录不存在")
        parent.mkdirs()
        val prefix = "${file.nameWithoutExtension}_".let { if (it.length < 3) it.padEnd(3, '_') else it }
        val temp = File.createTempFile(prefix, ".tmp", parent)
        try {
            val compressed = FileOutputStream(temp).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            }
            if (!compressed || temp.length() <= 0L) {
                throw ImageImportException("图片保存失败，请重试")
            }
            moveFileReplacing(temp, file)
        } finally {
            temp.delete()
        }
    }

    private fun moveFileReplacing(source: File, target: File) {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun normalizedCrop(width: Int, height: Int, rect: android.graphics.RectF): IntArray {
        val left = (rect.left.coerceIn(0f, 1f) * width).toInt().coerceIn(0, width - 1)
        val top = (rect.top.coerceIn(0f, 1f) * height).toInt().coerceIn(0, height - 1)
        val right = (rect.right.coerceIn(0f, 1f) * width).toInt().coerceIn(left + 1, width)
        val bottom = (rect.bottom.coerceIn(0f, 1f) * height).toInt().coerceIn(top + 1, height)
        return intArrayOf(left, top, right - left, bottom - top)
    }

    private fun scaleDownTo(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val maxSide = maxOf(bitmap.width, bitmap.height)
        if (maxSide <= maxDimension) return bitmap
        val ratio = maxDimension.toFloat() / maxSide
        val scaled = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true
        )
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    private fun calculateSampleSize(width: Int, height: Int, maxDimension: Int): Int {
        var sample = 1
        while (maxOf(width, height) / sample > maxDimension) {
            sample *= 2
        }
        return sample
    }

    private fun calculateUploadSampleSize(width: Int, height: Int): Int {
        var sample = 1
        while (maxOf(width, height) / sample > MAX_DIMENSION * 2) {
            sample *= 2
        }
        return sample
    }

    private fun applyOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        val oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (oriented !== bitmap) bitmap.recycle()
        return oriented
    }

    private fun cropSource(displayFile: File): File =
        sourceSiblingsFor(displayFile).firstOrNull() ?: displayFile

    private fun tokenFor(file: File): String = when {
        file.name.startsWith(DERIVED_PREFIX) -> file.nameWithoutExtension.removePrefix(DERIVED_PREFIX)
        file.name.startsWith(SOURCE_PREFIX) -> file.nameWithoutExtension.removePrefix(SOURCE_PREFIX)
        else -> file.nameWithoutExtension
    }

    private fun sourceJpegTargetFor(file: File): File {
        if (file.name.startsWith(SOURCE_PREFIX) && file.extension.lowercase() in JPEG_EXTENSIONS) return file
        return File(file.parentFile, "$SOURCE_PREFIX${tokenFor(file)}.jpg")
    }

    private fun sourceSiblingsFor(file: File): List<File> {
        if (file.name.startsWith(SOURCE_PREFIX)) return listOf(file).filter { it.isFile }
        val parent = file.parentFile ?: return emptyList()
        val prefix = "$SOURCE_PREFIX${tokenFor(file)}."
        return parent.listFiles { child -> child.isFile && child.name.startsWith(prefix) }
            ?.sortedBy { if (it.extension.lowercase() in JPEG_EXTENSIONS) 0 else 1 }
            .orEmpty()
    }

    private fun displaySiblingsFor(file: File): List<File> {
        val parent = file.parentFile ?: return emptyList()
        val prefix = "$DERIVED_PREFIX${tokenFor(file)}."
        return parent.listFiles { child -> child.isFile && child.name.startsWith(prefix) }
            ?.toList()
            .orEmpty()
    }

    private fun cleanupOtherSourceSiblings(displayFile: File, keep: File) {
        sourceSiblingsFor(displayFile).forEach { sibling ->
            if (sibling.absolutePath != keep.absolutePath) sibling.delete()
        }
    }

    private fun ownedImage(path: String): File? {
        val file = File(path)
        val parent = runCatching { file.parentFile?.canonicalFile }.getOrNull() ?: return null
        val ownDir = runCatching { imagesDir.canonicalFile }.getOrNull() ?: return null
        return file.takeIf { parent == ownDir }
    }

    private fun isOwnedImage(file: File): Boolean = ownedImage(file.absolutePath) != null

    private fun imageToken(): String = "${System.currentTimeMillis()}_${UUID.randomUUID()}"

    private class ExposedByteArrayOutputStream(initialCapacity: Int) : ByteArrayOutputStream(initialCapacity) {
        fun toBase64NoWrap(): String =
            android.util.Base64.encodeToString(buf, 0, count, android.util.Base64.NO_WRAP)
    }

    companion object {
        const val MAX_IMAGES = 9
        const val MAX_DIMENSION = 1440
        const val MAX_SOURCE_DIMENSION = 4096
        const val JPEG_QUALITY = 80
        const val SOURCE_JPEG_QUALITY = 95
        const val MIN_CROP_SHORT_SIDE = 400
        private const val LOW_RES_THRESHOLD = 900
        private const val HIGH_RES_THRESHOLD = 3200
        private const val SOURCE_PREFIX = "src_"
        private const val DERIVED_PREFIX = "q_"
        private val JPEG_EXTENSIONS = setOf("jpg", "jpeg")
    }
}

data class ImageMeta(
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val warnings: List<String> = emptyList(),
    val sourcePath: String? = null
)
