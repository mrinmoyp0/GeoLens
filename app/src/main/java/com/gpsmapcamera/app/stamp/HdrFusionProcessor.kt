package com.gpsmapcamera.app.stamp

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Computational HDR processor performing translation-aligned multi-exposure
 * Mertens-style exposure fusion and adaptive highlight/shadow tone mapping.
 */
object HdrFusionProcessor {

    fun fuseBitmaps(base: Bitmap, dark: Bitmap?, bright: Bitmap?): Bitmap {
        val w = base.width
        val h = base.height
        val basePixels = IntArray(w * h)
        base.getPixels(basePixels, 0, w, 0, 0, w, h)

        val darkAligned = dark?.takeIf { it.width == w && it.height == h }?.let {
            val px = IntArray(w * h)
            it.getPixels(px, 0, w, 0, 0, w, h)
            px
        }
        val brightAligned = bright?.takeIf { it.width == w && it.height == h }?.let {
            val px = IntArray(w * h)
            it.getPixels(px, 0, w, 0, 0, w, h)
            px
        }

        val fused = if (darkAligned != null || brightAligned != null) {
            val (ddx, ddy) = if (darkAligned != null) {
                estimateTranslation(basePixels, darkAligned, w, h)
            } else 0 to 0
            val (bdx, bdy) = if (brightAligned != null) {
                estimateTranslation(basePixels, brightAligned, w, h)
            } else 0 to 0
            fusePixels(basePixels, darkAligned, brightAligned, w, h, ddx, ddy, bdx, bdy)
        } else {
            toneMapSingleFrame(basePixels)
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(fused, 0, w, 0, 0, w, h)
        }
    }

    /**
     * Estimates `(dx, dy)` pixel shift that aligns `candidate` onto `reference`
     * over a strided central ROI so hand-held bracketed exposures stay crisp.
     */
    internal fun estimateTranslation(
        reference: IntArray,
        candidate: IntArray,
        width: Int,
        height: Int,
        maxShift: Int = 12
    ): Pair<Int, Int> {
        if (width < 64 || height < 64) return 0 to 0
        val xStart = width / 4
        val xEnd = (width * 3) / 4
        val yStart = height / 4
        val yEnd = (height * 3) / 4
        val stride = (minOf(width, height) / 72).coerceIn(4, 16)

        fun scoreShift(dx: Int, dy: Int): Long {
            var diffSum = 0L
            var y = yStart
            while (y < yEnd) {
                val cy = (y + dy).coerceIn(0, height - 1)
                val rowRef = y * width
                val rowCand = cy * width
                var x = xStart
                while (x < xEnd) {
                    val cx = (x + dx).coerceIn(0, width - 1)
                    val rp = reference[rowRef + x]
                    val cp = candidate[rowCand + cx]
                    val rl = ((rp ushr 16 and 0xFF) * 3 + (rp ushr 8 and 0xFF) * 6 + (rp and 0xFF)) / 10
                    val cl = ((cp ushr 16 and 0xFF) * 3 + (cp ushr 8 and 0xFF) * 6 + (cp and 0xFF)) / 10
                    diffSum += abs(rl - cl)
                    x += stride
                }
                y += stride
            }
            return diffSum
        }

        var bestDx = 0
        var bestDy = 0
        var bestScore = scoreShift(0, 0)

        for (dy in -maxShift..maxShift step 2) {
            for (dx in -maxShift..maxShift step 2) {
                if (dx == 0 && dy == 0) continue
                val s = scoreShift(dx, dy)
                if (s < bestScore) {
                    bestScore = s
                    bestDx = dx
                    bestDy = dy
                }
            }
        }
        val coarseX = bestDx
        val coarseY = bestDy
        for (dy in (coarseY - 1)..(coarseY + 1)) {
            for (dx in (coarseX - 1)..(coarseX + 1)) {
                val s = scoreShift(dx, dy)
                if (s < bestScore) {
                    bestScore = s
                    bestDx = dx
                    bestDy = dy
                }
            }
        }
        return bestDx to bestDy
    }

    /**
     * Fuses multi-exposure ARGB pixel buffers using Mertens-style Gaussian exposedness weighting
     * plus highlight protection and shadow recovery, followed by gentle Filmic S-curve contrast.
     */
    internal fun fusePixels(
        base: IntArray,
        dark: IntArray?,
        bright: IntArray?,
        width: Int,
        height: Int,
        darkDx: Int = 0,
        darkDy: Int = 0,
        brightDx: Int = 0,
        brightDy: Int = 0
    ): IntArray {
        val total = width * height
        val out = IntArray(total)

        // Precompute well-exposedness LUT W(luma 0..255) = exp(-((y - 0.5)^2) / (2 * 0.24^2))
        val expWeightLut = FloatArray(256) { i ->
            val y = i / 255f
            val d = y - 0.5f
            exp(-(d * d) / (2f * 0.24f * 0.24f)).coerceAtLeast(0.015f)
        }
        val contrastLut = IntArray(256) { i ->
            val x = i / 255f
            // Lift shadows slightly while rolling off highlights cleanly
            val lifted = x.toDouble().pow(0.92).toFloat()
            val sCurve = lifted * lifted * (3f - 2f * lifted)
            val blended = (0.38f * sCurve + 0.62f * lifted)
            (blended * 255f).roundToInt().coerceIn(0, 255)
        }

        for (y in 0 until height) {
            val rowOff = y * width
            val darkRow = (y + darkDy).coerceIn(0, height - 1) * width
            val brightRow = (y + brightDy).coerceIn(0, height - 1) * width
            for (x in 0 until width) {
                val idx = rowOff + x
                val bp = base[idx]
                val br = (bp ushr 16) and 0xFF
                val bg = (bp ushr 8) and 0xFF
                val bb = bp and 0xFF
                val bLum = ((br * 30 + bg * 59 + bb * 11) / 100).coerceIn(0, 255)

                var wb = expWeightLut[bLum] * 1.15f
                var rAcc = br * wb
                var gAcc = bg * wb
                var bAcc = bb * wb
                var wAcc = wb

                if (dark != null) {
                    val dIdx = darkRow + (x + darkDx).coerceIn(0, width - 1)
                    val dp = dark[dIdx]
                    val dr = (dp ushr 16) and 0xFF
                    val dg = (dp ushr 8) and 0xFF
                    val db = dp and 0xFF
                    val dLum = ((dr * 30 + dg * 59 + db * 11) / 100).coerceIn(0, 255)
                    // Favor dark frame strongly where base is clipped bright
                    val hiBoost = if (bLum > 195) 1f + (bLum - 195) / 35f else 1f
                    val wd = expWeightLut[dLum] * hiBoost
                    rAcc += dr * wd
                    gAcc += dg * wd
                    bAcc += db * wd
                    wAcc += wd
                }

                if (bright != null) {
                    val bIdx = brightRow + (x + brightDx).coerceIn(0, width - 1)
                    val lp = bright[bIdx]
                    val lr = (lp ushr 16) and 0xFF
                    val lg = (lp ushr 8) and 0xFF
                    val lb = lp and 0xFF
                    val lLum = ((lr * 30 + lg * 59 + lb * 11) / 100).coerceIn(0, 255)
                    // Favor bright frame strongly where base is crushed dark
                    val shBoost = if (bLum < 60) 1f + (60 - bLum) / 35f else 1f
                    val wl = expWeightLut[lLum] * shBoost
                    rAcc += lr * wl
                    gAcc += lg * wl
                    bAcc += lb * wl
                    wAcc += wl
                }

                val invW = 1f / wAcc
                val outR = contrastLut[(rAcc * invW).roundToInt().coerceIn(0, 255)]
                val outG = contrastLut[(gAcc * invW).roundToInt().coerceIn(0, 255)]
                val outB = contrastLut[(bAcc * invW).roundToInt().coerceIn(0, 255)]
                out[idx] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
        return out
    }

    /**
     * Single-frame adaptive logarithmic shadow-lift + highlight-compression fallback
     * when hardware exposure compensation bracketing is unavailable.
     */
    internal fun toneMapSingleFrame(pixels: IntArray): IntArray {
        val out = IntArray(pixels.size)
        val lut = IntArray(256) { i ->
            val x = i / 255.0
            val logMapped = ln(1.0 + 4.5 * x) / ln(5.5)
            val knee = 0.72 * logMapped + 0.28 * x
            (knee * 255.0).roundToInt().coerceIn(0, 255)
        }
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = lut[(p ushr 16) and 0xFF]
            val g = lut[(p ushr 8) and 0xFF]
            val b = lut[p and 0xFF]
            out[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return out
    }
}
