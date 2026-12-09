package com.gpsmapcamera.app.location

import kotlin.math.floor

/**
 * Pure-Kotlin Open Location Code (Google Plus Code) encoder.
 * Follows the official OLC base-20 grid specification (10-character precision ~14m x 14m).
 */
object PlusCodeGenerator {
    private const val CODE_ALPHABET = "23456789CFGHJMPQRVWX"
    private const val ENCODING_BASE = 20
    private const val PAIR_CODE_LENGTH = 10
    private const val SEPARATOR_POSITION = 8
    private const val SEPARATOR = '+'
    private const val LATITUDE_MAX = 90.0
    private const val LONGITUDE_MAX = 180.0

    fun encode(latitude: Double, longitude: Double, codeLength: Int = PAIR_CODE_LENGTH): String {
        val clampedLength = codeLength.coerceIn(2, PAIR_CODE_LENGTH)
        var lat = latitude.coerceIn(-LATITUDE_MAX, LATITUDE_MAX)
        if (lat == LATITUDE_MAX) {
            lat -= 1e-12
        }
        var lng = normalizeLongitude(longitude)

        lat += LATITUDE_MAX
        lng += LONGITUDE_MAX

        val code = StringBuilder()
        var digitCount = 0
        var latPlaceValue = 400.0
        var lngPlaceValue = 400.0

        while (digitCount < clampedLength) {
            latPlaceValue /= ENCODING_BASE
            lngPlaceValue /= ENCODING_BASE

            val latDigit = floor(lat / latPlaceValue).toInt().coerceIn(0, ENCODING_BASE - 1)
            val lngDigit = floor(lng / lngPlaceValue).toInt().coerceIn(0, ENCODING_BASE - 1)

            lat -= latDigit * latPlaceValue
            lng -= lngDigit * lngPlaceValue

            code.append(CODE_ALPHABET[latDigit])
            code.append(CODE_ALPHABET[lngDigit])
            digitCount += 2

            if (digitCount == SEPARATOR_POSITION) {
                code.append(SEPARATOR)
            }
        }

        while (code.length < SEPARATOR_POSITION) {
            code.append('0')
        }
        if (code.length == SEPARATOR_POSITION) {
            code.append(SEPARATOR)
        }
        return code.toString()
    }

    private fun normalizeLongitude(longitude: Double): Double {
        var lng = longitude
        while (lng < -LONGITUDE_MAX) lng += 360.0
        while (lng >= LONGITUDE_MAX) lng -= 360.0
        return lng
    }
}
