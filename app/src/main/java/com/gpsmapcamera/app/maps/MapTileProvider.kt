package com.gpsmapcamera.app.maps

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import com.gpsmapcamera.app.location.MapTypeOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Fetches and caches mini-map thumbnails for the bottom GPS stamp.
 * Uses Google Static Maps API when an API key is configured, and falls back
 * seamlessly to stitched Esri Satellite / Voyager / Topo map tiles + vector pin,
 * or a crisp offline radar grid card if there is no internet connection.
 */
class MapTileProvider {
    private val cache = LruCache<String, Bitmap>(24)

    suspend fun getMapThumbnail(
        latitude: Double,
        longitude: Double,
        mapType: MapTypeOption,
        googleApiKey: String,
        sizePx: Int = 360
    ): Bitmap {
        val latBucket = (latitude * 4000.0).roundToInt()
        val lonBucket = (longitude * 4000.0).roundToInt()
        val keyPresent = googleApiKey.isNotBlank()
        val cacheKey = "${latBucket}_${lonBucket}_${mapType.name}_$keyPresent"
        cache.get(cacheKey)?.let { return it }

        val bitmap = withContext(Dispatchers.IO) {
            if (keyPresent) {
                fetchGoogleStaticMap(latitude, longitude, mapType, googleApiKey, sizePx)
            } else {
                null
            } ?: fetchStitchedMapTile(latitude, longitude, mapType, sizePx)
            ?: renderOfflineFallbackTile(latitude, longitude, mapType, sizePx)
        }

        cache.put(cacheKey, bitmap)
        return bitmap
    }

    private fun fetchGoogleStaticMap(
        latitude: Double,
        longitude: Double,
        mapType: MapTypeOption,
        apiKey: String,
        sizePx: Int
    ): Bitmap? {
        return try {
            val reqSize = (sizePx / 2).coerceIn(120, 320)
            val url = URL(
                MapUrlAndTileMath.buildGoogleStaticMapUrl(
                    latitude = latitude,
                    longitude = longitude,
                    zoom = 17,
                    widthPx = reqSize,
                    heightPx = reqSize,
                    mapType = mapType,
                    apiKey = apiKey
                )
            )
            val raw = downloadBitmap(url) ?: return null
            val out = Bitmap.createScaledBitmap(raw, sizePx, sizePx, true)
            if (out !== raw) raw.recycle()
            out
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchStitchedMapTile(
        latitude: Double,
        longitude: Double,
        mapType: MapTypeOption,
        sizePx: Int
    ): Bitmap? {
        return try {
            val zoom = 16
            val coord = MapUrlAndTileMath.latLonToTileFraction(latitude, longitude, zoom)
            val tileSize = MapUrlAndTileMath.TILE_SIZE_PX
            val maxTile = (1 shl zoom) - 1

            // Stitch a 3x3 neighborhood centered around (coord.tileX, coord.tileY)
            // so a sizePx crop centered on the coordinate never clips at tile edges.
            val gridBitmap = Bitmap.createBitmap(tileSize * 3, tileSize * 3, Bitmap.Config.ARGB_8888)
            val gridCanvas = Canvas(gridBitmap)
            var downloadedAny = false

            for (dy in -1..1) {
                val ty = (coord.tileY + dy).coerceIn(0, maxTile)
                for (dx in -1..1) {
                    val tx = coord.tileX + dx
                    val baseTile = downloadBitmap(
                        URL(MapUrlAndTileMath.buildTileUrl(mapType, zoom, tx, ty))
                    )
                    if (baseTile != null) {
                        downloadedAny = true
                        val left = (dx + 1) * tileSize
                        val top = (dy + 1) * tileSize
                        val dst = Rect(left, top, left + tileSize, top + tileSize)
                        gridCanvas.drawBitmap(baseTile, null, dst, null)
                        baseTile.recycle()

                        if (mapType == MapTypeOption.HYBRID) {
                            val labelTile = downloadBitmap(
                                URL(MapUrlAndTileMath.buildHybridLabelOverlayUrl(zoom, tx, ty))
                            )
                            if (labelTile != null) {
                                gridCanvas.drawBitmap(labelTile, null, dst, null)
                                labelTile.recycle()
                            }
                        }
                    }
                }
            }

            if (!downloadedAny) {
                gridBitmap.recycle()
                return null
            }

            val centerX = tileSize + coord.pixelInTileX
            val centerY = tileSize + coord.pixelInTileY
            val cropSpan = 260f
            val left = (centerX - cropSpan / 2f).roundToInt().coerceIn(0, gridBitmap.width - cropSpan.toInt())
            val top = (centerY - cropSpan / 2f).roundToInt().coerceIn(0, gridBitmap.height - cropSpan.toInt())

            val result = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(result)
            val srcRect = Rect(left, top, left + cropSpan.toInt(), top + cropSpan.toInt())
            val dstRect = Rect(0, 0, sizePx, sizePx)
            canvas.drawBitmap(gridBitmap, srcRect, dstRect, Paint(Paint.FILTER_BITMAP_FLAG))
            gridBitmap.recycle()

            drawPinAndBadge(canvas, sizePx, isOffline = false)
            result
        } catch (_: Exception) {
            null
        }
    }

    fun renderOfflineFallbackTile(
        latitude: Double,
        longitude: Double,
        mapType: MapTypeOption,
        sizePx: Int
    ): Bitmap {
        val result = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                0f,
                sizePx.toFloat(),
                sizePx.toFloat(),
                Color.rgb(19, 34, 56),
                Color.rgb(11, 20, 34),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), bgPaint)

        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(48, 56, 189, 248)
            strokeWidth = sizePx * 0.006f
        }
        val step = sizePx / 6f
        for (i in 1..5) {
            canvas.drawLine(i * step, 0f, i * step, sizePx.toFloat(), gridPaint)
            canvas.drawLine(0f, i * step, sizePx.toFloat(), i * step, gridPaint)
        }

        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(80, 56, 189, 248)
            strokeWidth = sizePx * 0.008f
        }
        canvas.drawCircle(sizePx / 2f, sizePx / 2f, sizePx * 0.24f, ringPaint)
        canvas.drawCircle(sizePx / 2f, sizePx / 2f, sizePx * 0.38f, ringPaint)

        drawPinAndBadge(canvas, sizePx, isOffline = true, subtitle = String.format(Locale.US, "%.3f, %.3f", latitude, longitude))
        return result
    }

    private fun drawPinAndBadge(
        canvas: Canvas,
        sizePx: Int,
        isOffline: Boolean,
        subtitle: String? = null
    ) {
        val cx = sizePx / 2f
        val cy = sizePx / 2f

        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(65, 239, 68, 68)
        }
        canvas.drawCircle(cx, cy, sizePx * 0.14f, haloPaint)

        // Classic Google-Maps-style teardrop marker
        val pinRadius = sizePx * 0.082f
        val pinTopY = cy - sizePx * 0.10f
        val pinPath = Path().apply {
            addCircle(cx, pinTopY, pinRadius, Path.Direction.CW)
            moveTo(cx - pinRadius * 0.85f, pinTopY + pinRadius * 0.45f)
            lineTo(cx, cy + sizePx * 0.03f)
            lineTo(cx + pinRadius * 0.85f, pinTopY + pinRadius * 0.45f)
            close()
        }
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(110, 0, 0, 0)
        }
        canvas.drawOval(
            RectF(cx - pinRadius * 0.6f, cy, cx + pinRadius * 0.6f, cy + sizePx * 0.03f),
            shadowPaint
        )
        val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(234, 67, 53)
        }
        canvas.drawPath(pinPath, pinPaint)

        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
        }
        canvas.drawCircle(cx, pinTopY, pinRadius * 0.38f, dotPaint)

        val label = subtitle ?: if (isOffline) "GPS" else "Maps"
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(185, 10, 15, 26)
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = sizePx * 0.072f
            isFakeBoldText = true
        }
        val textW = textPaint.measureText(label)
        val padH = sizePx * 0.035f
        val padV = sizePx * 0.02f
        val rect = RectF(
            sizePx * 0.04f,
            sizePx - textPaint.textSize - padV * 2f - sizePx * 0.03f,
            sizePx * 0.04f + textW + padH * 2f,
            sizePx - sizePx * 0.03f
        )
        canvas.drawRoundRect(rect, sizePx * 0.025f, sizePx * 0.025f, badgePaint)
        canvas.drawText(label, rect.left + padH, rect.bottom - padV * 1.1f, textPaint)
    }

    private fun downloadBitmap(url: URL): Bitmap? {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 6000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "GpsMapCameraAndroid/1.0")
        }
        return try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.use { BitmapFactory.decodeStream(it) }
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }
}
