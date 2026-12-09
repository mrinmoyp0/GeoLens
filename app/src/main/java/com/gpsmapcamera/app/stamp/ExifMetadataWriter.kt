package com.gpsmapcamera.app.stamp

import androidx.exifinterface.media.ExifInterface
import com.gpsmapcamera.app.location.CoordinateFormatter
import com.gpsmapcamera.app.location.LocationSnapshot
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/**
 * Writes full GPS & camera metadata into JPEG EXIF headers using AndroidX ExifInterface.
 */
object ExifMetadataWriter {

    fun writeToJpeg(file: File, snapshot: LocationSnapshot) {
        val exif = ExifInterface(file.absolutePath)
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        exif.setAttribute(ExifInterface.TAG_SOFTWARE, "GeoLens GPS Map Camera")

        val exifDate = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
            .format(Date(snapshot.timestampMillis))
        exif.setAttribute(ExifInterface.TAG_DATETIME, exifDate)
        exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, exifDate)
        exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, exifDate)

        val lat = snapshot.latitude
        val lng = snapshot.longitude
        if (lat != null && lng != null) {
            exif.setLatLong(lat, lng)
            exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE, CoordinateFormatter.toExifRational(lat))
            exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, if (lat >= 0) "N" else "S")
            exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, CoordinateFormatter.toExifRational(lng))
            exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, if (lng >= 0) "E" else "W")
            exif.setAttribute(ExifInterface.TAG_GPS_PROCESSING_METHOD, snapshot.provider)

            snapshot.altitudeMeters?.let { alt ->
                exif.setAltitude(alt)
                exif.setAttribute(ExifInterface.TAG_GPS_ALTITUDE_REF, if (alt >= 0) "0" else "1")
                exif.setAttribute(ExifInterface.TAG_GPS_ALTITUDE, "${(abs(alt) * 100).toInt()}/100")
            }

            val utcDate = SimpleDateFormat("yyyy:MM:dd", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date(snapshot.timestampMillis))
            val utcTime = SimpleDateFormat("HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date(snapshot.timestampMillis))
            exif.setAttribute(ExifInterface.TAG_GPS_DATESTAMP, utcDate)
            exif.setAttribute(ExifInterface.TAG_GPS_TIMESTAMP, utcTime)
            exif.setAttribute(
                ExifInterface.TAG_IMAGE_DESCRIPTION,
                "${snapshot.address.fullAddress} (${snapshot.address.plusCode})"
            )
        }

        exif.saveAttributes()
    }
}
