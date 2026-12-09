package com.gpsmapcamera.app.stamp

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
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

data class CapturedMediaResult(
    val uri: Uri,
    val displayName: String,
    val isVideo: Boolean
)

/**
 * Decodes full-resolution CameraX JPEG frames, rotates upright per EXIF orientation,
 * burns the bottom GPS Map card via [StampCardRenderer], writes EXIF GPS metadata,
 * and saves to MediaStore Pictures/GPS Map Camera.
 */
object PhotoStampProcessor {

    suspend fun processAndSave(
        context: Context,
        imageProxy: ImageProxy,
        snapshot: LocationSnapshot,
        mapBitmap: Bitmap?,
        config: StampConfig,
        mirrorHorizontally: Boolean = false
    ): Result<CapturedMediaResult> = withContext(Dispatchers.IO) {
        var uprightBitmap: Bitmap? = null
        var tempFile: File? = null
        try {
            val buffer = imageProxy.planes[0].buffer
            val jpegBytes = ByteArray(buffer.remaining())
            buffer.get(jpegBytes)

            val exif = ExifInterface(ByteArrayInputStream(jpegBytes))
            val orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )

            val rawBitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
                ?: return@withContext Result.failure(IllegalStateException("Failed to decode captured JPEG"))

            uprightBitmap = applyExifOrientation(rawBitmap, orientation, mirrorHorizontally)
            if (uprightBitmap !== rawBitmap) {
                rawBitmap.recycle()
            }

            val canvas = Canvas(uprightBitmap)
            StampCardRenderer.drawBottomStamp(
                canvas = canvas,
                frameWidth = uprightBitmap.width,
                frameHeight = uprightBitmap.height,
                snapshot = snapshot,
                mapBitmap = mapBitmap,
                config = config
            )

            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                .format(Date(snapshot.timestampMillis))
            val displayName = "GEOLENS_IMG_$timestamp.jpg"

            tempFile = File.createTempFile("gps_stamp_", ".jpg", context.cacheDir)
            FileOutputStream(tempFile).use { fos ->
                uprightBitmap.compress(Bitmap.CompressFormat.JPEG, 95, fos)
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
            tempFile?.delete()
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
