package com.gpsmapcamera.app.location

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Formats coordinates, compass bearings, timestamps, Google Maps links, and EXIF rationals.
 */
object CoordinateFormatter {

    fun formatDecimalPair(latitude: Double, longitude: Double): String {
        val latDir = if (latitude >= 0) "N" else "S"
        val lonDir = if (longitude >= 0) "E" else "W"
        return String.format(
            Locale.US,
            "Lat %.6f° %s  •  Long %.6f° %s",
            abs(latitude),
            latDir,
            abs(longitude),
            lonDir
        )
    }

    fun formatDecimalCompact(latitude: Double, longitude: Double): String {
        return String.format(Locale.US, "%.6f, %.6f", latitude, longitude)
    }

    fun formatDmsPair(latitude: Double, longitude: Double): String {
        val lat = toDms(latitude, isLatitude = true)
        val lon = toDms(longitude, isLatitude = false)
        return "$lat  •  $lon"
    }

    fun toDms(decimal: Double, isLatitude: Boolean): String {
        val hemi = if (isLatitude) {
            if (decimal >= 0) "N" else "S"
        } else {
            if (decimal >= 0) "E" else "W"
        }
        val absVal = abs(decimal)
        val degrees = floor(absVal).toInt()
        val minutesFull = (absVal - degrees) * 60.0
        val minutes = floor(minutesFull).toInt()
        val seconds = (minutesFull - minutes) * 60.0
        return String.format(Locale.US, "%d°%02d'%05.2f\"%s", degrees, minutes, seconds, hemi)
    }

    /**
     * Converts decimal coordinate into EXIF rational format `deg/1,min/1,sec*1000/1000`.
     */
    fun toExifRational(decimal: Double): String {
        val absVal = abs(decimal)
        val degrees = floor(absVal).toInt()
        val minutesFull = (absVal - degrees) * 60.0
        val minutes = floor(minutesFull).toInt()
        val secondsMillis = (((minutesFull - minutes) * 60.0) * 1000.0).roundToInt()
        return "$degrees/1,$minutes/1,$secondsMillis/1000"
    }

    fun formatBearing(degrees: Float?): String {
        if (degrees == null || degrees.isNaN()) return "--"
        val normalized = ((degrees % 360f) + 360f) % 360f
        val directions = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val idx = ((normalized + 22.5f) / 45f).toInt() % 8
        return "${directions[idx]} ${normalized.roundToInt()}°"
    }

    private val timestampFormatter = ThreadLocal.withInitial {
        SimpleDateFormat("dd MMM yyyy, hh:mm:ss a", Locale.US)
    }

    fun formatTimestamp(millis: Long, timeZone: TimeZone = TimeZone.getDefault()): String {
        val sdf = timestampFormatter.get() ?: SimpleDateFormat("dd MMM yyyy, hh:mm:ss a", Locale.US)
        sdf.timeZone = timeZone
        val offsetMin = timeZone.getOffset(millis) / 60_000
        val sign = if (offsetMin >= 0) "+" else "-"
        val absMin = abs(offsetMin)
        val tzText = String.format(Locale.US, "GMT%s%02d:%02d", sign, absMin / 60, absMin % 60)
        return "${sdf.format(Date(millis))} $tzText"
    }

    fun googleMapsWebUrl(latitude: Double, longitude: Double): String =
        String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", latitude, longitude)

    fun googleMapsGeoUri(latitude: Double, longitude: Double, label: String): String {
        val cleanLabel = label.replace("(", "").replace(")", "").take(60)
        val encoded = java.net.URLEncoder.encode(cleanLabel, "UTF-8").replace("+", "%20")
        return String.format(
            Locale.US,
            "geo:%.6f,%.6f?q=%.6f,%.6f(%s)",
            latitude,
            longitude,
            latitude,
            longitude,
            encoded
        )
    }
}
