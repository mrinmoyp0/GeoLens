package com.gpsmapcamera.app.maps

import com.gpsmapcamera.app.location.MapTypeOption
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

data class TileCoordinate(
    val zoom: Int,
    val tileX: Int,
    val tileY: Int,
    val pixelInTileX: Float,
    val pixelInTileY: Float
)

/**
 * Pure-Kotlin URL builder and Web Mercator tile math for Google Static Maps and tile stitching.
 */
object MapUrlAndTileMath {
    const val TILE_SIZE_PX = 256

    fun buildGoogleStaticMapUrl(
        latitude: Double,
        longitude: Double,
        zoom: Int,
        widthPx: Int,
        heightPx: Int,
        mapType: MapTypeOption,
        apiKey: String
    ): String {
        val marker = java.net.URLEncoder.encode(
            String.format(Locale.US, "color:red|%.6f,%.6f", latitude, longitude),
            "UTF-8"
        )
        return String.format(
            Locale.US,
            "https://maps.googleapis.com/maps/api/staticmap?center=%.6f,%.6f&zoom=%d&size=%dx%d&scale=2&maptype=%s&markers=%s&key=%s",
            latitude,
            longitude,
            zoom.coerceIn(1, 21),
            widthPx.coerceIn(64, 640),
            heightPx.coerceIn(64, 640),
            mapType.googleStaticParam,
            marker,
            java.net.URLEncoder.encode(apiKey.trim(), "UTF-8")
        )
    }

    fun buildGoogleGeocodingUrl(latitude: Double, longitude: Double, apiKey: String): String =
        String.format(
            Locale.US,
            "https://maps.googleapis.com/maps/api/geocode/json?latlng=%.6f,%.6f&key=%s",
            latitude,
            longitude,
            java.net.URLEncoder.encode(apiKey.trim(), "UTF-8")
        )

    fun buildNominatimUrl(latitude: Double, longitude: Double): String =
        String.format(
            Locale.US,
            "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=%.6f&lon=%.6f&zoom=18&addressdetails=1",
            latitude,
            longitude
        )

    fun latLonToTileFraction(latitude: Double, longitude: Double, zoom: Int): TileCoordinate {
        val clampedLat = latitude.coerceIn(-85.05112878, 85.05112878)
        val n = 2.0.pow(zoom)
        val xFloat = ((longitude + 180.0) / 360.0) * n
        val latRad = clampedLat * PI / 180.0
        val yFloat = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n

        val maxIndex = n.toInt() - 1
        val tileX = floor(xFloat).toInt().coerceIn(0, maxIndex)
        val tileY = floor(yFloat).toInt().coerceIn(0, maxIndex)

        val pxX = ((xFloat - tileX) * TILE_SIZE_PX).toFloat()
        val pxY = ((yFloat - tileY) * TILE_SIZE_PX).toFloat()
        return TileCoordinate(zoom, tileX, tileY, pxX, pxY)
    }

    fun wrapTileX(tileX: Int, zoom: Int): Int {
        val count = 1 shl zoom
        return ((tileX % count) + count) % count
    }

    fun buildTileUrl(mapType: MapTypeOption, zoom: Int, tileX: Int, tileY: Int): String {
        val wrappedX = wrapTileX(tileX, zoom)
        return when (mapType) {
            MapTypeOption.SATELLITE, MapTypeOption.HYBRID ->
                "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/$zoom/$tileY/$wrappedX"
            MapTypeOption.TERRAIN ->
                "https://tile.opentopomap.org/$zoom/$wrappedX/$tileY.png"
            MapTypeOption.NORMAL ->
                "https://basemaps.cartocdn.com/rastertiles/voyager/$zoom/$wrappedX/$tileY.png"
        }
    }

    fun buildHybridLabelOverlayUrl(zoom: Int, tileX: Int, tileY: Int): String {
        val wrappedX = wrapTileX(tileX, zoom)
        return "https://basemaps.cartocdn.com/light_only_labels/$zoom/$wrappedX/$tileY.png"
    }
}
