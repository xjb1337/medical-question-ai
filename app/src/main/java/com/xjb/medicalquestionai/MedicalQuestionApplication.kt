package com.xjb.medicalquestionai

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.xjb.medicalquestionai.background.AnalysisRuntime
import com.xjb.medicalquestionai.data.AppDatabase

class MedicalQuestionApplication : Application(), ImageLoaderFactory {
    internal val database by lazy { AppDatabase.create(this) }
    internal val analysisRuntime by lazy { AnalysisRuntime(this, database) }

    // Delay Coil cache directory creation until the first image load so cold start stays IO-free.
    private val coilImageLoader by lazy {
        ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(IMAGE_DISK_CACHE_BYTES)
                    .build()
            }
            .crossfade(false)
            .respectCacheHeaders(false)
            .build()
    }

    override fun newImageLoader(): ImageLoader = coilImageLoader

    private companion object {
        const val IMAGE_DISK_CACHE_BYTES = 64L * 1024L * 1024L
    }
}
