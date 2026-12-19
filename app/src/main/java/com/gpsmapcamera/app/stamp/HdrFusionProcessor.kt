package com.gpsmapcamera.app.stamp

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Single-shot computational iPhone-style Photonic Light & Smart HDR processor.
 *
 * Replaces slow multi-frame capture bracketing (which caused hand-shake blur and shutter delay)
 * with instant single-frame computational light correction, multi-scale Retinex illumination
 * mapping, filmic highlight roll-off, noise-gated luminance micro-sharpening, and perceptual vibrance.
 */
object HdrFusionProcessor {

    internal data class SceneProfile(
        val exposureGain: Float,
        val shadowStrength: Float,
        val highlightCompress: Float,
        val vibranceAmount: Float,
        val sharpenAmount: Float,
        val noiseFloor: Float,
        val wbRed: Float,
        val wbGreen: Float,
        val wbBlue: Float
    )

    private class IlluminationGrid(
        val gridW: Int,
        val gridH: Int,
        val data: FloatArray
    ) {
        fun sampleBilinear(nx: Float, ny: Float): Float {
            if (gridW <= 1 && gridH <= 1) return data.getOrElse(0) { 0.5f }
            val gx = (nx * (gridW - 1)).coerceIn(0f, (gridW - 1).toFloat())
            val gy = (ny * (gridH - 1)).coerceIn(0f, (gridH - 1).toFloat())
            val x0 = gx.toInt().coerceIn(0, gridW - 1)
            val y0 = gy.toInt().coerceIn(0, gridH - 1)
            val x1 = (x0 + 1).coerceAtMost(gridW - 1)
            val y1 = (y0 + 1).coerceAtMost(gridH - 1)
            val fx = gx - x0
            val fy = gy - y0

            val v00 = data[y0 * gridW + x0]
            val v10 = data[y0 * gridW + x1]
            val v01 = data[y1 * gridW + x0]
            val v11 = data[y1 * gridW + x1]

            val top = v00 + (v10 - v00) * fx
            val bot = v01 + (v11 - v01) * fx
            return top + (bot - top) * fy
        }
    }

    /**
     * Enhances a full-resolution mutable ARGB_8888 [bitmap] in-place using bounded horizontal
     * strips so 12MP–50MP photos process quickly with near-zero extra heap allocation.
     */
    fun enhanceBitmap(bitmap: Bitmap, hdrEnabled: Boolean): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 4 || h < 4) return bitmap

        val target = if (bitmap.isMutable && bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            bitmap.copy(Bitmap.Config.ARGB_8888, true)
        }

        val (profile, illGrid) = analyzeScene(w, h, hdrEnabled) { srcY, rowOut ->
            target.getPixels(rowOut, 0, w, 0, srcY, w, 1)
        }

        // Precompute sRGB -> linearized curve & filmic S-curve LUT for speed
        val sCurveLut = buildContrastCurveLut(hdrEnabled)

        val stripRows = 256
        val rowScratch = IntArray(w)
        // One extra bottom lookahead row guarantees exact 3x3 sharpening without double-processing top rows
        val maxBandHeight = min(h, stripRows + 1)
        val bandPixels = IntArray(w * maxBandHeight)
        var prevStripLastLuma: FloatArray? = null

        var yStart = 0
        while (yStart < h) {
            val yEndExclusive = min(h, yStart + stripRows)
            val readBottomExclusive = (yEndExclusive + 1).coerceAtMost(h)
            val readH = readBottomExclusive - yStart

            target.getPixels(bandPixels, 0, w, 0, yStart, w, readH)

            // 1. Apply global + local illumination light correction & filmic tone map in-place once per row
            toneAndColorPass(
                pixels = bandPixels,
                width = w,
                startYInImage = yStart,
                bandHeight = readH,
                fullHeight = h,
                profile = profile,
                illGrid = illGrid,
                sCurveLut = sCurveLut
            )

            // 2. Apply luminance micro-sharpening using exact 3-row tone-mapped luma neighborhood
            val writeCount = yEndExclusive - yStart
            val currentStripLastLuma = extractLumaRow(bandPixels, (writeCount - 1) * w, w)
            applySharpenAndWriteStrip(
                target = target,
                bandPixels = bandPixels,
                width = w,
                readHeight = readH,
                fullHeight = h,
                writeCount = writeCount,
                targetStartY = yStart,
                prevStripLastLuma = prevStripLastLuma,
                sharpenAmount = profile.sharpenAmount,
                noiseFloor = profile.noiseFloor,
                rowScratch = rowScratch
            )
            prevStripLastLuma = currentStripLastLuma

            yStart = yEndExclusive
        }

        return target
    }

    /**
     * Pure pixel-buffer entry point used in unit tests and synthetic image validation.
     */
    internal fun enhancePixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        hdrEnabled: Boolean
    ): IntArray {
        if (width < 4 || height < 4 || pixels.size < width * height) {
            return pixels.copyOf()
        }
        val out = pixels.copyOf()
        val (profile, illGrid) = analyzeScene(width, height, hdrEnabled) { srcY, rowOut ->
            System.arraycopy(out, srcY * width, rowOut, 0, width)
        }
        val sCurveLut = buildContrastCurveLut(hdrEnabled)

        toneAndColorPass(
            pixels = out,
            width = width,
            startYInImage = 0,
            bandHeight = height,
            fullHeight = height,
            profile = profile,
            illGrid = illGrid,
            sCurveLut = sCurveLut
        )

        sharpenArrayInPlace(
            pixels = out,
            width = width,
            height = height,
            sharpenAmount = profile.sharpenAmount,
            noiseFloor = profile.noiseFloor
        )
        return out
    }

    private inline fun analyzeScene(
        w: Int,
        h: Int,
        hdrEnabled: Boolean,
        readRowAtY: (srcY: Int, rowOut: IntArray) -> Unit
    ): Pair<SceneProfile, IlluminationGrid> {
        val maxGrid = 144f
        val scale = min(1f, maxGrid / max(w, h).toFloat())
        val gw = (w * scale).roundToInt().coerceIn(4, 144)
        val gh = (h * scale).roundToInt().coerceIn(4, 144)
        val gridData = FloatArray(gw * gh)

        val hist = IntArray(256)
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var count = 0

        val rowBuf = IntArray(w)
        for (gy in 0 until gh) {
            val srcY = ((gy.toFloat() / (gh - 1).coerceAtLeast(1)) * (h - 1)).roundToInt().coerceIn(0, h - 1)
            readRowAtY(srcY, rowBuf)
            val gridRowOff = gy * gw
            for (gx in 0 until gw) {
                val srcX = ((gx.toFloat() / (gw - 1).coerceAtLeast(1)) * (w - 1)).roundToInt().coerceIn(0, w - 1)
                val p = rowBuf[srcX]
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                val lumInt = ((54 * r + 183 * g + 19 * b) ushr 8).coerceIn(0, 255)
                hist[lumInt]++
                sumR += r
                sumG += g
                sumB += b
                count++
                gridData[gridRowOff + gx] = lumInt / 255f
            }
        }

        val profile = computeSceneProfile(hist, sumR, sumG, sumB, count, hdrEnabled)
        blurGridSeparable(gridData, gw, gh, radius = max(2, min(gw, gh) / 14))
        return profile to IlluminationGrid(gw, gh, gridData)
    }

    internal fun computeSceneProfile(
        hist: IntArray,
        sumR: Long,
        sumG: Long,
        sumB: Long,
        sampleCount: Int,
        hdrEnabled: Boolean
    ): SceneProfile {
        val total = sampleCount.coerceAtLeast(1)
        val p10 = percentileFromHist(hist, total, 0.10f) / 255f
        val p50 = percentileFromHist(hist, total, 0.50f) / 255f
        val p95 = percentileFromHist(hist, total, 0.95f) / 255f

        // iPhone Photonic target midtone: brighter natural look (~0.47-0.52) instead of dim Android metering
        val targetMid = if (hdrEnabled) 0.51f else 0.47f
        val maxGain = if (hdrEnabled) 2.30f else 1.85f
        val rawGain = if (p50 < targetMid) {
            val lift = (targetMid / max(0.08f, p50)).coerceIn(1.0f, maxGain)
            // Taper only gently if bright highlights already occupy p95
            val highlightGuard = if (p95 > 0.88f) 0.86f else 1.0f
            (1.0f + (lift - 1.0f) * highlightGuard).coerceIn(1.0f, maxGain)
        } else {
            1.0f
        }

        // Local Retinex shadow recovery & highlight compression
        val shadowRoom = ((0.38f - p10) / 0.38f).coerceIn(0f, 1f)
        val shadowStrength = if (hdrEnabled) {
            0.34f + 0.34f * shadowRoom
        } else {
            0.16f + 0.22f * shadowRoom
        }

        val highlightCompress = if (hdrEnabled) 0.62f else 0.32f

        // Gentle gray-world neutralization + tiny warm Apple sunlight daylight balance
        val rMean = (sumR.toFloat() / total).coerceAtLeast(1f)
        val gMean = (sumG.toFloat() / total).coerceAtLeast(1f)
        val bMean = (sumB.toFloat() / total).coerceAtLeast(1f)
        val gray = (rMean + gMean + bMean) / 3f

        val neutralR = (1f + ((gray / rMean) - 1f) * 0.22f).coerceIn(0.95f, 1.07f)
        val neutralG = (1f + ((gray / gMean) - 1f) * 0.18f).coerceIn(0.96f, 1.04f)
        val neutralB = (1f + ((gray / bMean) - 1f) * 0.22f).coerceIn(0.95f, 1.07f)
        // Subtle warm iPhone tone (never push further if image is already strongly warm)
        val warmBias = if (rMean <= bMean * 1.16f) 1.022f else 1.0f

        // Reduce sharpening noise amplification in very dim/night scenes to preserve clean dark areas
        val noiseFloor = if (p50 < 0.18f) 8.5f else 3.8f
        val sharpenAmount = if (hdrEnabled) 0.56f else 0.36f
        val vibranceAmount = if (hdrEnabled) 0.18f else 0.11f

        return SceneProfile(
            exposureGain = rawGain,
            shadowStrength = shadowStrength,
            highlightCompress = highlightCompress,
            vibranceAmount = vibranceAmount,
            sharpenAmount = sharpenAmount,
            noiseFloor = noiseFloor,
            wbRed = (neutralR * warmBias).coerceIn(0.95f, 1.09f),
            wbGreen = neutralG,
            wbBlue = (neutralB / if (warmBias > 1f) 1.008f else 1f).coerceIn(0.94f, 1.07f)
        )
    }

    private fun percentileFromHist(hist: IntArray, total: Int, fraction: Float): Int {
        val threshold = (total * fraction).roundToInt().coerceIn(1, total)
        var acc = 0
        for (i in 0 until 256) {
            acc += hist[i]
            if (acc >= threshold) return i
        }
        return 255
    }

    /**
     * Two-pass separable box blur over the coarse illumination grid (fast O(N) sliding window).
     */
    private fun blurGridSeparable(grid: FloatArray, w: Int, h: Int, radius: Int) {
        if (w < 3 || h < 3 || radius < 1) return
        val temp = FloatArray(w * h)
        repeat(2) {
            // Horizontal pass -> temp
            for (y in 0 until h) {
                val off = y * w
                for (x in 0 until w) {
                    var sum = 0f
                    var cnt = 0
                    val x0 = (x - radius).coerceAtLeast(0)
                    val x1 = (x + radius).coerceAtMost(w - 1)
                    for (kx in x0..x1) {
                        sum += grid[off + kx]
                        cnt++
                    }
                    temp[off + x] = sum / cnt
                }
            }
            // Vertical pass -> grid
            for (y in 0 until h) {
                val y0 = (y - radius).coerceAtLeast(0)
                val y1 = (y + radius).coerceAtMost(h - 1)
                val invCnt = 1f / (y1 - y0 + 1)
                val dstOff = y * w
                for (x in 0 until w) {
                    var sum = 0f
                    for (ky in y0..y1) {
                        sum += temp[ky * w + x]
                    }
                    grid[dstOff + x] = sum * invCnt
                }
            }
        }
    }

    private fun buildContrastCurveLut(hdrEnabled: Boolean): FloatArray {
        val contrastBlend = if (hdrEnabled) 0.28f else 0.20f
        val blackLift = if (hdrEnabled) 0.007f else 0.003f
        return FloatArray(256) { i ->
            val x = i / 255f
            val lifted = (x + blackLift * (1f - x) * (1f - x)).coerceIn(0f, 1f)
            val sCurve = lifted * lifted * (3f - 2f * lifted)
            ((1f - contrastBlend) * lifted + contrastBlend * sCurve).coerceIn(0f, 1f)
        }
    }

    private fun toneAndColorPass(
        pixels: IntArray,
        width: Int,
        startYInImage: Int,
        bandHeight: Int,
        fullHeight: Int,
        profile: SceneProfile,
        illGrid: IlluminationGrid,
        sCurveLut: FloatArray
    ) {
        val maxYDenom = (fullHeight - 1).coerceAtLeast(1).toFloat()
        val maxXDenom = (width - 1).coerceAtLeast(1).toFloat()
        val hiThreshold = 0.72f
        val darkPivot = 0.50f
        val clarityGain = if (profile.sharpenAmount > 0.45f) 0.09f else 0.05f

        for (localY in 0 until bandHeight) {
            val imgY = startYInImage + localY
            val ny = imgY / maxYDenom
            val rowOff = localY * width

            for (x in 0 until width) {
                val idx = rowOff + x
                val p = pixels[idx]
                val rawR = ((p ushr 16) and 0xFF) * profile.wbRed
                val rawG = ((p ushr 8) and 0xFF) * profile.wbGreen
                val rawB = (p and 0xFF) * profile.wbBlue

                val lum255 = (0.2126f * rawR + 0.7152f * rawG + 0.0722f * rawB).coerceIn(0f, 255f)
                val lumNorm = lum255 / 255f

                // Multi-scale local illumination gain: lifts shadows while holding bright skies in check
                val localAmbient = illGrid.sampleBilinear(x / maxXDenom, ny)
                val localShadowGain = if (localAmbient < darkPivot) {
                    val d = (darkPivot - localAmbient) / darkPivot
                    1f + profile.shadowStrength * (d * d * 0.4f + d * 0.6f)
                } else if (localAmbient > hiThreshold) {
                    val h = (localAmbient - hiThreshold) / (1f - hiThreshold)
                    1f - profile.highlightCompress * 0.28f * h
                } else {
                    1f
                }

                val combinedGain = (profile.exposureGain * localShadowGain).coerceIn(0.72f, 3.10f)
                // Strictly monotonic normalized rational tone curve: slope=gain in shadows, 1/gain in highlights, f(1)=1
                val rationalLum = ((combinedGain * lumNorm) / (1f + (combinedGain - 1f) * lumNorm))
                    .coerceIn(0f, 1f)
                val baseTarget = sCurveLut[(rationalLum * 255f).roundToInt().coerceIn(0, 255)]
                // Mid-band local clarity micro-contrast (weighted around midtones so highlights/blacks never clip)
                val midWeight = (4f * baseTarget * (1f - baseTarget)).coerceIn(0f, 1f)
                val targetLum = (baseTarget + (baseTarget - localAmbient) * clarityGain * midWeight).coerceIn(0f, 1f)

                val lumScale = if (lumNorm > 0.004f) {
                    (targetLum / lumNorm).coerceIn(0.65f, 3.2f)
                } else {
                    combinedGain
                }

                // Softly attenuate per-channel highlights if a channel was near saturation so sky stays blue/cyan
                var rOut = rawR * lumScale
                var gOut = rawG * lumScale
                var bOut = rawB * lumScale

                if (rOut > 230f) rOut = 230f + (rOut - 230f) / (1f + (rOut - 230f) / 48f)
                if (gOut > 230f) gOut = 230f + (gOut - 230f) / (1f + (gOut - 230f) / 48f)
                if (bOut > 230f) bOut = 230f + (bOut - 230f) / (1f + (bOut - 230f) / 48f)

                // Luma-preserving perceptual vibrance (boosts muted greens/blues gently without clipping skin/reds)
                val maxC = max(rOut, max(gOut, bOut)).coerceAtLeast(1f)
                val minC = min(rOut, min(gOut, bOut))
                val sat = (maxC - minC) / maxC
                val satGain = 1f + profile.vibranceAmount * (1f - sat)
                val outLum = (0.2126f * rOut + 0.7152f * gOut + 0.0722f * bOut)

                val vr = (outLum + (rOut - outLum) * satGain).roundToInt().coerceIn(0, 255)
                val vg = (outLum + (gOut - outLum) * satGain).roundToInt().coerceIn(0, 255)
                val vb = (outLum + (bOut - outLum) * satGain).roundToInt().coerceIn(0, 255)

                pixels[idx] = (0xFF shl 24) or (vr shl 16) or (vg shl 8) or vb
            }
        }
    }

    private fun applySharpenAndWriteStrip(
        target: Bitmap,
        bandPixels: IntArray,
        width: Int,
        readHeight: Int,
        fullHeight: Int,
        writeCount: Int,
        targetStartY: Int,
        prevStripLastLuma: FloatArray?,
        sharpenAmount: Float,
        noiseFloor: Float,
        rowScratch: IntArray
    ) {
        if (fullHeight < 3 || width < 3 || sharpenAmount <= 0.01f) {
            for (i in 0 until writeCount) {
                target.setPixels(bandPixels, i * width, width, 0, targetStartY + i, width, 1)
            }
            return
        }

        // Pre-fill 3 rolling luminance rows anchored seamlessly to previous strip's bottom row
        var prevLum = prevStripLastLuma?.copyOf() ?: FloatArray(width)
        var currLum = extractLumaRow(bandPixels, 0, width)
        var nextLum = if (readHeight > 1) extractLumaRow(bandPixels, width, width) else FloatArray(width)

        for (i in 0 until writeCount) {
            val imgY = targetStartY + i
            System.arraycopy(bandPixels, i * width, rowScratch, 0, width)

            if (imgY > 0 && imgY < fullHeight - 1) {
                sharpenRowFromRollingLuma(
                    dstRow = rowScratch,
                    dstOffset = 0,
                    width = width,
                    prevLum = prevLum,
                    currLum = currLum,
                    nextLum = nextLum,
                    sharpenAmount = sharpenAmount,
                    noiseFloor = noiseFloor
                )
            }

            target.setPixels(rowScratch, 0, width, 0, imgY, width, 1)

            if (i + 1 < writeCount) {
                val nextRowIdx = i + 2
                val recycled = prevLum
                prevLum = currLum
                currLum = nextLum
                if (nextRowIdx < readHeight) {
                    fillLumaRow(bandPixels, nextRowIdx * width, width, recycled)
                }
                nextLum = recycled
            }
        }
    }

    private fun sharpenArrayInPlace(
        pixels: IntArray,
        width: Int,
        height: Int,
        sharpenAmount: Float,
        noiseFloor: Float
    ) {
        if (width < 3 || height < 3 || sharpenAmount <= 0.01f) return
        var prevLum = extractLumaRow(pixels, 0, width)
        var currLum = extractLumaRow(pixels, width, width)
        var nextLum = extractLumaRow(pixels, 2 * width, width)

        for (y in 1 until height - 1) {
            sharpenRowFromRollingLuma(
                dstRow = pixels,
                dstOffset = y * width,
                width = width,
                prevLum = prevLum,
                currLum = currLum,
                nextLum = nextLum,
                sharpenAmount = sharpenAmount,
                noiseFloor = noiseFloor
            )
            if (y + 2 < height) {
                val recycled = prevLum
                prevLum = currLum
                currLum = nextLum
                fillLumaRow(pixels, (y + 2) * width, width, recycled)
                nextLum = recycled
            }
        }
    }

    private fun sharpenRowFromRollingLuma(
        dstRow: IntArray,
        dstOffset: Int,
        width: Int,
        prevLum: FloatArray,
        currLum: FloatArray,
        nextLum: FloatArray,
        sharpenAmount: Float,
        noiseFloor: Float
    ) {
        for (x in 1 until width - 1) {
            // Isotropic 8-neighbor Gaussian blur kernel keeps diagonals crisp without jagged ringing
            val blur8 = (currLum[x - 1] + currLum[x + 1] + prevLum[x] + nextLum[x]) * 0.15f +
                (prevLum[x - 1] + prevLum[x + 1] + nextLum[x - 1] + nextLum[x + 1]) * 0.10f
            val detail = currLum[x] - blur8
            val absD = abs(detail)
            if (absD > noiseFloor) {
                val effectiveDetail = (absD - noiseFloor) * (if (detail >= 0f) 1f else -1f)
                val delta = (effectiveDetail * sharpenAmount).coerceIn(-24f, 24f).roundToInt()
                if (delta != 0) {
                    val idx = dstOffset + x
                    val p = dstRow[idx]
                    val r = (((p ushr 16) and 0xFF) + delta).coerceIn(0, 255)
                    val g = (((p ushr 8) and 0xFF) + delta).coerceIn(0, 255)
                    val b = ((p and 0xFF) + delta).coerceIn(0, 255)
                    dstRow[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
    }

    private fun extractLumaRow(pixels: IntArray, offset: Int, width: Int): FloatArray {
        val out = FloatArray(width)
        fillLumaRow(pixels, offset, width, out)
        return out
    }

    private fun fillLumaRow(pixels: IntArray, offset: Int, width: Int, dest: FloatArray) {
        for (x in 0 until width) {
            val p = pixels[offset + x]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            dest[x] = 0.2126f * r + 0.7152f * g + 0.0722f * b
        }
    }

    /**
     * Legacy helper preserved for backward-compatible test assertions: single-frame bright shadow-lift
     * + highlight roll-off curve.
     */
    internal fun toneMapSingleFrame(pixels: IntArray): IntArray {
        val out = IntArray(pixels.size)
        val lut = IntArray(256) { i ->
            val x = i / 255.0
            val lifted = x.pow(0.76)
            val shoulder = (lifted * 1.15) / (1.0 + lifted * 0.15)
            (shoulder * 255.0).roundToInt().coerceIn(0, 255)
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
