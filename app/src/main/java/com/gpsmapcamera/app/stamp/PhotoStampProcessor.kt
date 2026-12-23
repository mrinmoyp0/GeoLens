package com.gpsmapcamera.app.stamp

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.provider.MediaStore
import androidx.camera.core.ImageProxy
import androidx.exifinterface.media.ExifInterface
import com.gpsmapcamera.app.location.LocationSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

data class CapturedMediaResult(
    val uri: Uri,
    val displayName: String,
    val isVideo: Boolean
)

/**
 * Decodes CameraX JPEG frames, applies upright EXIF orientation and target aspect crop,
 * runs fast single-shot iPhone-style light balance and Smart HDR enhancement via [HdrFusionProcessor],
 * burns the bottom GPS Map card via [StampCardRenderer], writes EXIF GPS metadata, and saves to MediaStore.
 */
object PhotoStampProcessor {

    // Low-contention serial photo worker running below UI/Camera priority so low-end SoCs stay responsive
    private val photoWorkerDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread {
            runCatching {
                Process.setThreadPriority(
                    Process.THREAD_PRIORITY_BACKGROUND + Process.THREAD_PRIORITY_MORE_FAVORABLE
                )
            }
            runnable.run()
        }.apply {
            name = "GeoLensPhotoWorker"
            isDaemon = true
        }
    }.asCoroutineDispatcher()

    suspend fun processAndSave(
        context: Context,
        imageProxy: ImageProxy,
        snapshot: LocationSnapshot,
        mapBitmap: Bitmap?,
        config: StampConfig,
        mirrorHorizontally: Boolean = false,
        targetAspectRatio: Float? = null
    ): Result<CapturedMediaResult> {
        val jpegBytes = try {
            extractJpegBytes(imageProxy)
        } finally {
            runCatching { imageProxy.close() }
        }
        return processAndSaveBytes(
            context = context,
            jpegBytes = jpegBytes,
            snapshot = snapshot,
            mapBitmap = mapBitmap,
            config = config,
            mirrorHorizontally = mirrorHorizontally,
            targetAspectRatio = targetAspectRatio
        )
    }

    /**
     * Decodes raw JPEG bytes off-thread, applies aspect crop + crisp iPhone-style light/HDR enhancement,
     * burns the bottom GPS card, preserves high JPEG quality (97), and writes EXIF + MediaStore.
     */
    suspend fun processAndSaveBytes(
        context: Context,
        jpegBytes: ByteArray,
        snapshot: LocationSnapshot,
        mapBitmap: Bitmap?,
        config: StampConfig,
        mirrorHorizontally: Boolean = false,
        targetAspectRatio: Float? = null,
        maxLongEdgePx: Int = 0
    ): Result<CapturedMediaResult> = processAndSaveBurst(
        context = context,
        burstFrames = listOf(jpegBytes),
        snapshot = snapshot,
        mapBitmap = mapBitmap,
        config = config,
        mirrorHorizontally = mirrorHorizontally,
        targetAspectRatio = targetAspectRatio,
        maxLongEdgePx = maxLongEdgePx
    )

    /**
     * Merges a multi-frame burst (when > 1 frame is captured) via [MultiFrameFusionEngine],
     * runs multi-scale local clarity & highlight-safe light optimization via [HdrFusionProcessor],
     * burns the bottom GPS card, preserves high JPEG quality (98), and writes EXIF + MediaStore.
     */
    suspend fun processAndSaveBurst(
        context: Context,
        burstFrames: List<ByteArray>,
        snapshot: LocationSnapshot,
        mapBitmap: Bitmap?,
        config: StampConfig,
        mirrorHorizontally: Boolean = false,
        targetAspectRatio: Float? = null,
        maxLongEdgePx: Int = 0
    ): Result<CapturedMediaResult> = withContext(photoWorkerDispatcher) {
        var mergedBitmap: Bitmap? = null
        var stampedBitmap: Bitmap? = null
        var tempFile: File? = null
        try {
            val mergeResult = MultiFrameFusionEngine.mergeJpegBurst(
                burstFrames = burstFrames,
                mirrorHorizontally = mirrorHorizontally,
                targetAspectRatio = targetAspectRatio,
                maxLongEdgePx = maxLongEdgePx
            ) ?: return@withContext Result.failure(IllegalStateException("Failed to decode captured JPEG"))
            mergedBitmap = mergeResult.bitmap

            // Multi-scale local clarity, texture recovery & highlight-safe tone balance
            val enhanced = HdrFusionProcessor.enhanceBitmap(
                bitmap = mergeResult.bitmap,
                hdrEnabled = config.hdrEnabled,
                multiFrameMerged = mergeResult.framesMerged >= 2
            )
            if (enhanced !== mergeResult.bitmap) {
                mergeResult.bitmap.recycle()
            }
            mergedBitmap = null
            stampedBitmap = enhanced

            val canvas = Canvas(enhanced)
            StampCardRenderer.drawBottomStamp(
                canvas = canvas,
                frameWidth = enhanced.width,
                frameHeight = enhanced.height,
                snapshot = snapshot,
                mapBitmap = mapBitmap,
                config = config
            )

            withContext(Dispatchers.IO) {
                val displayName = "GEOLENS_IMG_${SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(snapshot.timestampMillis))}.jpg"
                val outFile = File.createTempFile("gps_stamp_", ".jpg", context.cacheDir)
                tempFile = outFile
                BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { bos ->
                    enhanced.compress(Bitmap.CompressFormat.JPEG, 98, bos)
                }

                ExifMetadataWriter.writeToJpeg(outFile, snapshot)

                val uri = insertIntoMediaStore(context, outFile, displayName, snapshot.timestampMillis)
                    ?: throw IllegalStateException("MediaStore insert failed")

                Result.success(CapturedMediaResult(uri = uri, displayName = displayName, isVideo = false))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            mergedBitmap?.recycle()
            stampedBitmap?.recycle()
            tempFile?.delete()
        }
    }

    internal fun decodeAndCropSingleFrame(
        jpegBytes: ByteArray,
        mirrorHorizontally: Boolean,
        targetAspectRatio: Float?,
        maxLongEdgePx: Int
    ): Bitmap? {
        val rawUpright = decodeUprightBitmapFromBytes(
            jpegBytes = jpegBytes,
            mirrorHorizontally = mirrorHorizontally,
            maxLongEdgePx = maxLongEdgePx
        ) ?: return null
        val cropped = cropToAspectRatioIfNeeded(rawUpright, targetAspectRatio)
        if (cropped !== rawUpright) {
            rawUpright.recycle()
        }
        return cropped
    }

    fun extractJpegBytes(imageProxy: ImageProxy): ByteArray {
        val buffer = imageProxy.planes[0].buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        return bytes
    }

    private fun decodeUprightBitmapFromBytes(
        jpegBytes: ByteArray,
        mirrorHorizontally: Boolean,
        maxLongEdgePx: Int
    ): Bitmap? {

        val exif = ExifInterface(ByteArrayInputStream(jpegBytes))
        val orientation = exif.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )

        val opts = BitmapFactory.Options().apply {
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        if (maxLongEdgePx > 0) {
            opts.inJustDecodeBounds = true
            BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, opts)
            val longEdge = maxOf(opts.outWidth, opts.outHeight)
            var sampleSize = 1
            while (longEdge / (sampleSize * 2) >= maxLongEdgePx) {
                sampleSize *= 2
            }
            opts.inJustDecodeBounds = false
            opts.inSampleSize = sampleSize
        }

        val rawBitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, opts) ?: return null
        val upright = applyExifOrientation(rawBitmap, orientation, mirrorHorizontally)
        if (upright !== rawBitmap) {
            rawBitmap.recycle()
        }
        return if (maxLongEdgePx > 0 && maxOf(upright.width, upright.height) > maxLongEdgePx) {
            val scale = maxLongEdgePx.toFloat() / maxOf(upright.width, upright.height).toFloat()
            val nw = (upright.width * scale).roundToInt().coerceAtLeast(1)
            val nh = (upright.height * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(upright, nw, nh, true).also {
                if (it !== upright) upright.recycle()
            }
        } else {
            upright
        }
    }

    internal fun computeCenterCropRect(width: Int, height: Int, targetAspectRatio: Float): Rect {
        if (width <= 0 || height <= 0 || targetAspectRatio <= 0f) {
            return Rect(0, 0, width.coerceAtLeast(1), height.coerceAtLeast(1))
        }
        val currentAspect = width.toFloat() / height.toFloat()
        if (abs(currentAspect - targetAspectRatio) < 0.01f) {
            return Rect(0, 0, width, height)
        }
        return if (currentAspect > targetAspectRatio) {
            val cropW = (height * targetAspectRatio).roundToInt().coerceIn(1, width)
            val left = ((width - cropW) / 2).coerceAtLeast(0)
            Rect(left, 0, left + cropW, height)
        } else {
            val cropH = (width / targetAspectRatio).roundToInt().coerceIn(1, height)
            val top = ((height - cropH) / 2).coerceAtLeast(0)
            Rect(0, top, width, top + cropH)
        }
    }

    private fun cropToAspectRatioIfNeeded(source: Bitmap, targetAspectRatio: Float?): Bitmap {
        if (targetAspectRatio == null || targetAspectRatio <= 0f) return source
        val rect = computeCenterCropRect(source.width, source.height, targetAspectRatio)
        if (rect.width() == source.width && rect.height() == source.height) return source
        val cropped = Bitmap.createBitmap(source, rect.left, rect.top, rect.width(), rect.height())
        return if (cropped.isMutable && cropped.config == Bitmap.Config.ARGB_8888) {
            cropped
        } else {
            cropped.copy(Bitmap.Config.ARGB_8888, true).also {
                if (it !== cropped) cropped.recycle()
            }
        }
    }

    internal fun populateExifMatrix(
        matrix: Matrix,
        orientation: Int,
        mirrorHorizontally: Boolean
    ) {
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
        }
        if (mirrorHorizontally) {
            matrix.postScale(-1f, 1f)
        }
    }

    private fun applyExifOrientation(
        source: Bitmap,
        orientation: Int,
        mirrorHorizontally: Boolean
    ): Bitmap {
        val matrix = Matrix()
        populateExifMatrix(matrix, orientation, mirrorHorizontally)

        val transformed = if (matrix.isIdentity) {
            if (source.isMutable && source.config == Bitmap.Config.ARGB_8888) {
                source
            } else {
                source.copy(Bitmap.Config.ARGB_8888, true)
            }
        } else {
            val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            if (rotated.isMutable && rotated.config == Bitmap.Config.ARGB_8888) {
                rotated
            } else {
                rotated.copy(Bitmap.Config.ARGB_8888, true).also {
                    if (rotated !== source) rotated.recycle()
                }
            }
        }
        return transformed
    }

    private fun insertIntoMediaStore(
        context: Context,
        sourceFile: File,
        displayName: String,
        timestampMillis: Long
    ): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.DATE_TAKEN, timestampMillis)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/GeoLens"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }
            return uri
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }
    }
}
