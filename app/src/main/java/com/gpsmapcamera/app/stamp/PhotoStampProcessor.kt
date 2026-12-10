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
import android.provider.MediaStore
import androidx.camera.core.ImageProxy
import androidx.exifinterface.media.ExifInterface
import com.gpsmapcamera.app.location.LocationSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class CapturedMediaResult(
    val uri: Uri,
    val displayName: String,
    val isVideo: Boolean
)

/**
 * Decodes CameraX JPEG frames, applies upright EXIF orientation and target aspect crop,
 * optionally runs computational HDR fusion across exposure brackets, burns the bottom
 * GPS Map card via [StampCardRenderer], writes EXIF GPS metadata, and saves to MediaStore.
 */
object PhotoStampProcessor {

    suspend fun processAndSave(
        context: Context,
        imageProxy: ImageProxy,
        snapshot: LocationSnapshot,
        mapBitmap: Bitmap?,
        config: StampConfig,
        mirrorHorizontally: Boolean = false,
        targetAspectRatio: Float? = null
    ): Result<CapturedMediaResult> = withContext(Dispatchers.IO) {
        var uprightBitmap: Bitmap? = null
        var stampedBitmap: Bitmap? = null
        var tempFile: File? = null
        try {
            val rawUpright = decodeUprightBitmap(imageProxy, mirrorHorizontally, maxLongEdgePx = 0)
                ?: return@withContext Result.failure(IllegalStateException("Failed to decode captured JPEG"))
            uprightBitmap = rawUpright

            val cropped = cropToAspectRatioIfNeeded(rawUpright, targetAspectRatio)
            if (cropped !== rawUpright) {
                rawUpright.recycle()
                uprightBitmap = null
            }
            stampedBitmap = cropped

            val canvas = Canvas(cropped)
            StampCardRenderer.drawBottomStamp(
                canvas = canvas,
                frameWidth = cropped.width,
                frameHeight = cropped.height,
                snapshot = snapshot,
                mapBitmap = mapBitmap,
                config = config
            )

            val displayName = "GEOLENS_IMG_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(snapshot.timestampMillis))}.jpg"
            tempFile = File.createTempFile("gps_stamp_", ".jpg", context.cacheDir)
            FileOutputStream(tempFile).use { fos ->
                cropped.compress(Bitmap.CompressFormat.JPEG, 95, fos)
            }

            ExifMetadataWriter.writeToJpeg(tempFile, snapshot)

            val uri = insertIntoMediaStore(context, tempFile, displayName, snapshot.timestampMillis)
                ?: return@withContext Result.failure(IllegalStateException("MediaStore insert failed"))

            Result.success(CapturedMediaResult(uri = uri, displayName = displayName, isVideo = false))
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            imageProxy.close()
            uprightBitmap?.recycle()
            stampedBitmap?.recycle()
            tempFile?.delete()
        }
    }

    suspend fun processAndSaveHdr(
        context: Context,
        baseImage: ImageProxy,
        darkImage: ImageProxy?,
        brightImage: ImageProxy?,
        snapshot: LocationSnapshot,
        mapBitmap: Bitmap?,
        config: StampConfig,
        mirrorHorizontally: Boolean = false,
        targetAspectRatio: Float? = null
    ): Result<CapturedMediaResult> = withContext(Dispatchers.Default) {
        var baseBmp: Bitmap? = null
        var darkBmp: Bitmap? = null
        var brightBmp: Bitmap? = null
        var fusedBmp: Bitmap? = null
        var finalBmp: Bitmap? = null
        var tempFile: File? = null
        try {
            // Cap HDR working resolution (~2400px long edge) for responsive, OOM-safe 3-frame fusion
            baseBmp = decodeUprightBitmap(baseImage, mirrorHorizontally, maxLongEdgePx = 2400)
                ?: return@withContext Result.failure(IllegalStateException("Failed to decode HDR base JPEG"))

            darkBmp = darkImage?.let { img ->
                decodeUprightBitmap(img, mirrorHorizontally, maxLongEdgePx = 2400)?.let { d ->
                    if (d.width != baseBmp.width || d.height != baseBmp.height) {
                        Bitmap.createScaledBitmap(d, baseBmp.width, baseBmp.height, true).also {
                            if (it !== d) d.recycle()
                        }
                    } else d
                }
            }

            brightBmp = brightImage?.let { img ->
                decodeUprightBitmap(img, mirrorHorizontally, maxLongEdgePx = 2400)?.let { b ->
                    if (b.width != baseBmp.width || b.height != baseBmp.height) {
                        Bitmap.createScaledBitmap(b, baseBmp.width, baseBmp.height, true).also {
                            if (it !== b) b.recycle()
                        }
                    } else b
                }
            }

            fusedBmp = HdrFusionProcessor.fuseBitmaps(baseBmp, darkBmp, brightBmp)
            baseBmp.recycle(); baseBmp = null
            darkBmp?.recycle(); darkBmp = null
            brightBmp?.recycle(); brightBmp = null

            val cropped = cropToAspectRatioIfNeeded(fusedBmp, targetAspectRatio)
            if (cropped !== fusedBmp) {
                fusedBmp.recycle()
                fusedBmp = null
            }
            finalBmp = cropped

            val canvas = Canvas(cropped)
            StampCardRenderer.drawBottomStamp(
                canvas = canvas,
                frameWidth = cropped.width,
                frameHeight = cropped.height,
                snapshot = snapshot,
                mapBitmap = mapBitmap,
                config = config
            )

            withContext(Dispatchers.IO) {
                val displayName = "GEOLENS_IMG_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(snapshot.timestampMillis))}.jpg"
                val outFile = File.createTempFile("gps_hdr_", ".jpg", context.cacheDir)
                tempFile = outFile
                FileOutputStream(outFile).use { fos ->
                    cropped.compress(Bitmap.CompressFormat.JPEG, 95, fos)
                }

                ExifMetadataWriter.writeToJpeg(outFile, snapshot)

                val uri = insertIntoMediaStore(context, outFile, displayName, snapshot.timestampMillis)
                    ?: throw IllegalStateException("MediaStore insert failed")

                Result.success(CapturedMediaResult(uri = uri, displayName = displayName, isVideo = false))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching { baseImage.close() }
            runCatching { darkImage?.close() }
            runCatching { brightImage?.close() }
            baseBmp?.recycle()
            darkBmp?.recycle()
            brightBmp?.recycle()
            fusedBmp?.recycle()
            finalBmp?.recycle()
            tempFile?.delete()
        }
    }

    private fun decodeUprightBitmap(
        imageProxy: ImageProxy,
        mirrorHorizontally: Boolean,
        maxLongEdgePx: Int
    ): Bitmap? {
        val buffer = imageProxy.planes[0].buffer
        val jpegBytes = ByteArray(buffer.remaining())
        buffer.get(jpegBytes)

        val exif = ExifInterface(ByteArrayInputStream(jpegBytes))
        val orientation = exif.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )

        val opts = BitmapFactory.Options()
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

    private fun applyExifOrientation(
        source: Bitmap,
        orientation: Int,
        mirrorHorizontally: Boolean
    ): Bitmap {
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
        }
        if (mirrorHorizontally) {
            matrix.postScale(-1f, 1f)
        }

        val transformed = if (matrix.isIdentity) {
            source.copy(Bitmap.Config.ARGB_8888, true)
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
