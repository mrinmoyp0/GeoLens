package com.gpsmapcamera.app.stamp

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.gpsmapcamera.app.location.CoordFormatOption
import com.gpsmapcamera.app.location.CoordinateFormatter
import com.gpsmapcamera.app.location.LocationSnapshot
import com.gpsmapcamera.app.location.StampTemplate
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Draws the GPS Map Camera location card cleanly at the bottom of a photo or video frame.
 * Shared identically by PhotoStampProcessor (full-res JPEG), VideoOverlayEffectManager (MP4 GL overlay),
 * and unit tests.
 */
object StampCardRenderer {

    private val boldTypeface by lazy { Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    private val normalTypeface by lazy { Typeface.create(Typeface.DEFAULT, Typeface.NORMAL) }
    private val monoBoldTypeface by lazy { Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) }

    private class PaintBank {
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        val coordPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val mapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val mapMatrix = Matrix()
        val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    }

    private val threadPaints = ThreadLocal.withInitial { PaintBank() }

    data class DrawnBounds(
        val cardRect: RectF,
        val mapRect: RectF?
    )

    fun drawBottomStamp(
        canvas: Canvas,
        frameWidth: Int,
        frameHeight: Int,
        snapshot: LocationSnapshot,
        mapBitmap: Bitmap?,
        config: StampConfig
    ): DrawnBounds {
        val bank = threadPaints.get() ?: PaintBank()
        val shortEdge = min(frameWidth, frameHeight).toFloat().coerceAtLeast(320f)
        val scale = (shortEdge / 1080f).coerceIn(0.45f, 4.5f)

        val outerMargin = max(12f, shortEdge * 0.024f)
        val innerPad = 20f * scale
        val cornerRadius = 24f * scale
        val cardWidth = (frameWidth - outerMargin * 2f).coerceAtLeast(220f)

        val showMap = config.showMapThumbnail && config.template != StampTemplate.MINIMAL_BAR
        val mapSize = if (showMap) (176f * scale).coerceAtMost(cardWidth * 0.28f) else 0f
        val mapGap = if (showMap) 18f * scale else 0f
        val textWidth = (cardWidth - innerPad * 2f - mapSize - mapGap).roundToInt().coerceAtLeast(100)

        val isLight = config.template == StampTemplate.LIGHT_CARD
        val primaryTextColor = if (isLight) Color.rgb(15, 23, 42) else Color.WHITE
        val secondaryTextColor = if (isLight) Color.rgb(51, 65, 85) else Color.rgb(218, 228, 242)
        val mutedTextColor = if (isLight) Color.rgb(71, 85, 105) else Color.rgb(156, 176, 204)
        val accentColor = if (isLight) Color.rgb(2, 132, 199) else Color.rgb(56, 189, 248)

        val titlePaint = bank.titlePaint.apply {
            color = primaryTextColor
            textSize = 31f * scale
            typeface = boldTypeface
        }
        val bodyPaint = bank.bodyPaint.apply {
            color = secondaryTextColor
            textSize = 23.5f * scale
            typeface = normalTypeface
        }
        val coordPaint = bank.coordPaint.apply {
            color = accentColor
            textSize = 23f * scale
            typeface = monoBoldTypeface
        }
        val metaPaint = bank.metaPaint.apply {
            color = mutedTextColor
            textSize = 20.5f * scale
            typeface = normalTypeface
        }

        val titleText = if (snapshot.hasCoordinates) {
            snapshot.address.title.ifBlank { "GPS Location Locked" }
        } else {
            "Acquiring GPS Signal..."
        }
        val badgeText = when {
            snapshot.hasCoordinates && snapshot.accuracyMeters != null ->
                String.format(Locale.US, "GPS ±%.0fm", snapshot.accuracyMeters)
            snapshot.hasCoordinates -> "GPS FIX"
            else -> "WAIT"
        }

        val badgeTextPaint = bank.badgeTextPaint.apply {
            color = if (snapshot.hasCoordinates) Color.rgb(16, 185, 129) else Color.rgb(245, 158, 11)
            textSize = 19f * scale
            typeface = boldTypeface
        }
        val badgePadH = 12f * scale
        val badgeW = badgeTextPaint.measureText(badgeText) + badgePadH * 2f + 16f * scale
        val titleMaxWidth = (textWidth - badgeW.roundToInt() - (10f * scale).roundToInt()).coerceAtLeast(60)
        val titleLayout = buildLayout(titleText, titlePaint, titleMaxWidth, maxLines = 1)

        val lines = mutableListOf<Pair<StaticLayout, Float>>()
        if (config.showAddress) {
            val addrText = if (snapshot.hasCoordinates) {
                snapshot.address.fullAddress
            } else {
                "Enable device GPS & Google Location Services for exact street address"
            }
            lines += buildLayout(addrText, bodyPaint, textWidth, maxLines = 2) to (6f * scale)
        }

        if (config.showCoordinates) {
            val coordStr = if (snapshot.hasCoordinates) {
                val lat = snapshot.latitude!!
                val lng = snapshot.longitude!!
                when (config.coordFormat) {
                    CoordFormatOption.DECIMAL -> CoordinateFormatter.formatDecimalPair(lat, lng)
                    CoordFormatOption.DMS -> CoordinateFormatter.formatDmsPair(lat, lng)
                }
            } else {
                "Lat --.------°  •  Long --.------°"
            }
            lines += buildLayout(coordStr, coordPaint, textWidth, maxLines = 2) to (6f * scale)
        }

        val metaParts = mutableListOf<String>()
        if (config.showPlusCode && snapshot.address.plusCode.isNotBlank()) {
            metaParts += "Plus Code: ${snapshot.address.plusCode}"
        }
        if (config.showAltitudeAndAccuracy) {
            snapshot.altitudeMeters?.let {
                metaParts += String.format(Locale.US, "Alt: %.1fm", it)
            }
        }
        if (config.showCompassAndSpeed) {
            snapshot.effectiveBearing?.let {
                metaParts += "Dir: ${CoordinateFormatter.formatBearing(it)}"
            }
            snapshot.speedMps?.takeIf { it >= 0.4f }?.let {
                metaParts += String.format(Locale.US, "%.1f km/h", it * 3.6f)
            }
        }
        if (metaParts.isNotEmpty()) {
            lines += buildLayout(metaParts.joinToString("  •  "), metaPaint, textWidth, maxLines = 2) to (5f * scale)
        }

        if (config.showTimestamp) {
            val tsText = CoordinateFormatter.formatTimestamp(snapshot.timestampMillis)
            lines += buildLayout(tsText, metaPaint, textWidth, maxLines = 1) to (5f * scale)
        }

        if (config.customNote.isNotBlank()) {
            lines += buildLayout("Note: ${config.customNote.trim()}", bodyPaint, textWidth, maxLines = 1) to (5f * scale)
        }

        val textBlockHeight = titleLayout.height + lines.sumOf { (layout, gap) ->
            (layout.height + gap).toDouble()
        }.toFloat()
        val contentHeight = max(mapSize, textBlockHeight)
        val cardHeight = contentHeight + innerPad * 2f

        val cardBottom = frameHeight - outerMargin
        val cardTop = (cardBottom - cardHeight).coerceAtLeast(outerMargin)
        val cardRect = RectF(outerMargin, cardTop, outerMargin + cardWidth, cardBottom)

        // Card background
        val bgColor = when (config.template) {
            StampTemplate.DARK_GLASS -> Color.argb(198, 9, 14, 24)
            StampTemplate.LIGHT_CARD -> Color.argb(226, 248, 250, 252)
            StampTemplate.MINIMAL_BAR -> Color.argb(170, 6, 10, 18)
        }
        val borderColor = when (config.template) {
            StampTemplate.DARK_GLASS -> Color.argb(110, 56, 189, 248)
            StampTemplate.LIGHT_CARD -> Color.argb(140, 148, 163, 184)
            StampTemplate.MINIMAL_BAR -> Color.argb(70, 255, 255, 255)
        }

        val cardPaint = bank.cardPaint.apply { color = bgColor }
        canvas.drawRoundRect(cardRect, cornerRadius, cornerRadius, cardPaint)

        val borderPaint = bank.borderPaint.apply {
            color = borderColor
            strokeWidth = max(1.5f, 2f * scale)
        }
        canvas.drawRoundRect(cardRect, cornerRadius, cornerRadius, borderPaint)

        // Left accent bar
        val accentBar = RectF(
            cardRect.left + 4f * scale,
            cardRect.top + 14f * scale,
            cardRect.left + 9f * scale,
            cardRect.bottom - 14f * scale
        )
        val accentPaint = bank.accentPaint.apply { color = accentColor }
        canvas.drawRoundRect(accentBar, 4f * scale, 4f * scale, accentPaint)

        // Left Map Thumbnail
        var drawnMapRect: RectF? = null
        if (showMap) {
            val mapTop = cardRect.top + (cardRect.height() - mapSize) / 2f
            val mapLeft = cardRect.left + innerPad
            val mRect = RectF(mapLeft, mapTop, mapLeft + mapSize, mapTop + mapSize)
            drawnMapRect = mRect
            drawMapThumbnail(canvas, mRect, mapBitmap, cornerRadius * 0.65f, scale, isLight, bank)
        }

        // Right text column
        val textX = cardRect.left + innerPad + mapSize + mapGap
        var curY = cardRect.top + (cardRect.height() - textBlockHeight) / 2f

        // Title + GPS Badge
        canvas.save()
        canvas.translate(textX, curY)
        titleLayout.draw(canvas)
        canvas.restore()

        val badgeH = 30f * scale
        val badgeRect = RectF(
            cardRect.right - innerPad - badgeW,
            curY + 2f * scale,
            cardRect.right - innerPad,
            curY + badgeH
        )
        val badgeBgPaint = bank.badgeBgPaint.apply {
            color = if (isLight) Color.argb(30, 16, 185, 129) else Color.argb(42, 16, 185, 129)
        }
        canvas.drawRoundRect(badgeRect, badgeH / 2f, badgeH / 2f, badgeBgPaint)
        val dotColor = if (snapshot.hasCoordinates) Color.rgb(16, 185, 129) else Color.rgb(245, 158, 11)
        val dotPaint = bank.dotPaint.apply { color = dotColor }
        canvas.drawCircle(badgeRect.left + badgePadH, badgeRect.centerY(), 4.5f * scale, dotPaint)
        val fm = badgeTextPaint.fontMetrics
        val baseline = badgeRect.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(badgeText, badgeRect.left + badgePadH + 10f * scale, baseline, badgeTextPaint)

        curY += titleLayout.height
        for ((layout, gap) in lines) {
            curY += gap
            canvas.save()
            canvas.translate(textX, curY)
            layout.draw(canvas)
            canvas.restore()
            curY += layout.height
        }

        return DrawnBounds(cardRect, drawnMapRect)
    }

    private fun drawMapThumbnail(
        canvas: Canvas,
        rect: RectF,
        bitmap: Bitmap?,
        radius: Float,
        scale: Float,
        isLight: Boolean,
        bank: PaintBank
    ) {
        if (bitmap != null && !bitmap.isRecycled) {
            val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val sx = rect.width() / bitmap.width.toFloat()
            val sy = rect.height() / bitmap.height.toFloat()
            bank.mapMatrix.apply {
                reset()
                setScale(sx, sy)
                postTranslate(rect.left, rect.top)
            }
            shader.setLocalMatrix(bank.mapMatrix)
            val paint = bank.mapPaint.apply { this.shader = shader }
            canvas.drawRoundRect(rect, radius, radius, paint)
            paint.shader = null
        } else {
            val placeholder = bank.placeholderPaint.apply {
                color = if (isLight) Color.rgb(226, 232, 240) else Color.rgb(18, 30, 50)
            }
            canvas.drawRoundRect(rect, radius, radius, placeholder)
            val pinPaint = bank.placeholderPaint.apply { color = Color.rgb(234, 67, 53) }
            canvas.drawCircle(rect.centerX(), rect.centerY(), 14f * scale, pinPaint)
            val inner = bank.placeholderPaint.apply { color = Color.WHITE }
            canvas.drawCircle(rect.centerX(), rect.centerY(), 5.5f * scale, inner)
        }

        val stroke = bank.strokePaint.apply {
            color = if (isLight) Color.argb(130, 100, 116, 139) else Color.argb(140, 255, 255, 255)
            strokeWidth = max(1f, 2f * scale)
        }
        canvas.drawRoundRect(rect, radius, radius, stroke)
    }

    private fun buildLayout(
        text: String,
        paint: TextPaint,
        widthPx: Int,
        maxLines: Int
    ): StaticLayout {
        return StaticLayout.Builder
            .obtain(text, 0, text.length, paint, widthPx.coerceAtLeast(40))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.08f)
            .setMaxLines(maxLines)
            .setEllipsize(android.text.TextUtils.TruncateAt.END)
            .build()
    }
}
