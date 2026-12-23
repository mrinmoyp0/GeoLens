package com.gpsmapcamera.app.camera

import android.app.ActivityManager
import android.content.Context
import android.os.Build

enum class PerformanceClass {
    LOW,
    STANDARD,
    HIGH
}

data class PerformanceProfile(
    val tier: PerformanceClass,
    val previewMaxWidth43: Int,
    val previewMaxHeight43: Int,
    val previewMaxWidth169: Int,
    val previewMaxHeight169: Int,
    val maxPhotoLongEdgeOnMaxSetting: Int,
    val allowZsl: Boolean,
    val galleryMaxBitmapEdge: Int,
    val settingsPreviewWidth: Int,
    val settingsPreviewHeight: Int,
    val burstFrameCount: Int
)

/**
 * Classifies the host Android device into a hardware performance tier once at runtime
 * so live TextureView preview streams, ZSL ring buffers, and high-megapixel decodes
 * run smoothly on 2-4 GB budget phones while retaining full quality on flagships.
 */
object DevicePerformanceTier {

    @Volatile
    private var cachedProfile: PerformanceProfile? = null

    fun profile(context: Context): PerformanceProfile {
        cachedProfile?.let { return it }
        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        val hasMemInfo = am != null && runCatching {
            am.getMemoryInfo(memInfo)
            true
        }.getOrDefault(false)

        val isLowRamFlag = am?.isLowRamDevice == true
        val totalRamMb = if (hasMemInfo && memInfo.totalMem > 0L) {
            memInfo.totalMem / (1024L * 1024L)
        } else {
            6144L
        }
        val maxHeapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L)
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

        return fromDeviceMetrics(
            isLowRamDevice = isLowRamFlag,
            totalRamMb = totalRamMb,
            maxHeapMb = maxHeapMb,
            sdkInt = Build.VERSION.SDK_INT,
            cpuCores = cpuCores
        ).also { cachedProfile = it }
    }

    internal fun fromDeviceMetrics(
        isLowRamDevice: Boolean,
        totalRamMb: Long,
        maxHeapMb: Long,
        sdkInt: Int,
        cpuCores: Int
    ): PerformanceProfile {
        val tier = when {
            isLowRamDevice || totalRamMb <= 4200L || maxHeapMb <= 256L || cpuCores <= 4 -> PerformanceClass.LOW
            totalRamMb <= 6400L || maxHeapMb <= 384L || sdkInt <= 29 -> PerformanceClass.STANDARD
            else -> PerformanceClass.HIGH
        }

        return when (tier) {
            PerformanceClass.LOW -> PerformanceProfile(
                tier = PerformanceClass.LOW,
                previewMaxWidth43 = 960,
                previewMaxHeight43 = 720,
                previewMaxWidth169 = 1280,
                previewMaxHeight169 = 720,
                maxPhotoLongEdgeOnMaxSetting = 4096,
                allowZsl = !isLowRamDevice && totalRamMb > 3200L && maxHeapMb > 256L,
                galleryMaxBitmapEdge = 1440,
                settingsPreviewWidth = 720,
                settingsPreviewHeight = 280,
                burstFrameCount = 1
            )
            PerformanceClass.STANDARD -> PerformanceProfile(
                tier = PerformanceClass.STANDARD,
                previewMaxWidth43 = 1280,
                previewMaxHeight43 = 960,
                previewMaxWidth169 = 1600,
                previewMaxHeight169 = 900,
                maxPhotoLongEdgeOnMaxSetting = if (maxHeapMb < 384L) 4096 else 0,
                allowZsl = true,
                galleryMaxBitmapEdge = 1920,
                settingsPreviewWidth = 900,
                settingsPreviewHeight = 350,
                burstFrameCount = 2
            )
            PerformanceClass.HIGH -> PerformanceProfile(
                tier = PerformanceClass.HIGH,
                previewMaxWidth43 = 1440,
                previewMaxHeight43 = 1080,
                previewMaxWidth169 = 1920,
                previewMaxHeight169 = 1080,
                maxPhotoLongEdgeOnMaxSetting = 0,
                allowZsl = true,
                galleryMaxBitmapEdge = 2048,
                settingsPreviewWidth = 1080,
                settingsPreviewHeight = 420,
                burstFrameCount = 3
            )
        }
    }
}
