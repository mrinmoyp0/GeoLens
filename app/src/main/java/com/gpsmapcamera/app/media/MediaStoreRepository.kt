package com.gpsmapcamera.app.media

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class CapturedMediaItem(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val isVideo: Boolean,
    val dateTakenMs: Long,
    val sizeBytes: Long,
    val durationMs: Long = 0L,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val description: String = ""
)

/**
 * Loads photos and videos stamped by GPS Map Camera from Android MediaStore.
 */
object MediaStoreRepository {

    suspend fun loadCapturedMedia(context: Context): List<CapturedMediaItem> =
        withContext(Dispatchers.IO) {
            val items = mutableListOf<CapturedMediaItem>()
            items += queryImages(context)
            items += queryVideos(context)
            items.sortedByDescending { it.dateTakenMs }
        }

    suspend fun readPhotoExifDetails(context: Context, uri: Uri): Pair<Double?, Double?> =
        withContext(Dispatchers.IO) {
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val exif = ExifInterface(input)
                    val latLong = exif.latLong
                    if (latLong != null) latLong[0] to latLong[1] else null to null
                } ?: (null to null)
            } catch (_: Exception) {
                null to null
            }
        }

    suspend fun readVideoLocationDetails(context: Context, uri: Uri): Pair<Double?, Double?> =
        withContext(Dispatchers.IO) {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(context, uri)
                val raw = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)
                parseIso6709Location(raw)
            } catch (_: Exception) {
                null to null
            } finally {
                runCatching { mmr.release() }
            }
        }

    internal fun parseIso6709Location(raw: String?): Pair<Double?, Double?> {
        if (raw.isNullOrBlank()) return null to null
        val match = Regex("""^([+-]\d+(?:\.\d+)?)([+-]\d+(?:\.\d+)?)""").find(raw.trim())
            ?: return null to null
        val lat = match.groupValues[1].toDoubleOrNull()
        val lon = match.groupValues[2].toDoubleOrNull()
        return lat to lon
    }

    suspend fun deleteMedia(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.delete(uri, null, null) > 0
        } catch (_: Exception) {
            false
        }
    }

    private fun queryImages(context: Context): List<CapturedMediaItem> {
        val list = mutableListOf<CapturedMediaItem>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.RELATIVE_PATH
        )
        val selection = "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ? OR ${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("GEOLENS_IMG_%", "GPS_IMG_%")
        val sort = "${MediaStore.Images.Media.DATE_ADDED} DESC"

        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            args,
            sort
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val takenCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
            val addedCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                val taken = cursor.getLong(takenCol).takeIf { it > 0L }
                    ?: (cursor.getLong(addedCol) * 1000L)
                list += CapturedMediaItem(
                    id = id,
                    uri = uri,
                    displayName = cursor.getString(nameCol).orEmpty(),
                    isVideo = false,
                    dateTakenMs = taken,
                    sizeBytes = cursor.getLong(sizeCol)
                )
            }
        }
        return list
    }

    private fun queryVideos(context: Context): List<CapturedMediaItem> {
        val list = mutableListOf<CapturedMediaItem>()
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DATE_TAKEN,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DURATION
        )
        val selection = "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ? OR ${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("GEOLENS_VID_%", "GPS_VID_%")
        val sort = "${MediaStore.Video.Media.DATE_ADDED} DESC"

        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            args,
            sort
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val takenCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_TAKEN)
            val addedCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
            val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                val taken = cursor.getLong(takenCol).takeIf { it > 0L }
                    ?: (cursor.getLong(addedCol) * 1000L)
                list += CapturedMediaItem(
                    id = id,
                    uri = uri,
                    displayName = cursor.getString(nameCol).orEmpty(),
                    isVideo = true,
                    dateTakenMs = taken,
                    sizeBytes = cursor.getLong(sizeCol),
                    durationMs = cursor.getLong(durCol)
                )
            }
        }
        return list
    }
}
