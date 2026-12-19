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
        // One extra bottom lookahead row guarantees exact 3x3 neighborhood parity without double-tonemapping top rows
        val maxBandHeight = min(h, stripRows + 1)
        val bandPixels = IntArray(w * maxBandHeight)
        var prevStripLastRow: IntArray? = null

        var yStart = 0
        while (yStart < h) {
            val yEndExclusive = min(h, yStart + stripRows)
            val readBottomExclusive = (yEndExclusive + 1).coerceAtMost(h)
            val readH = readBottomExclusive - yStart

            target.getPixels(bandPixels, 0, w, 0, yStart, w, readH)

            // 1. Apply highlight-safe light balance & contrast tone map once per pixel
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

            // 2. Apply shadow-noise smoothing + edge-gated luminance sharpening using exact 3-row neighborhood
            val writeCount = yEndExclusive - yStart
            val nextStripBoundaryRow = bandPixels.copyOfRange((writeCount - 1) * w, writeCount * w)
            applyDetailAndDenoiseStrip(
                target = target,
                bandPixels = bandPixels,
                width = w,
                readHeight = readH,
                fullHeight = h,
                writeCount = writeCount,
                targetStartY = yStart,
                prevStripLastRow = prevStripLastRow,
                sharpenAmount = profile.sharpenAmount,
                noiseFloor = profile.noiseFloor,
                rowScratch = rowScratch
            )
            prevStripLastRow = nextStripBoundaryRow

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

        filterArrayDetailAndDenoise(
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
        val p92 = percentileFromHist(hist, total, 0.92f) / 255f

        // Detect mixed bright-highlight scenes (screens, windows, skies inside dark rooms):
        // restrain global boost so highlights never blow out, letting shadow lift do the heavy lifting.
        val hasBrightHighlights = p92 > 0.72f
        val targetMid = if (hdrEnabled) 0.44f else 0.40f
        val maxGain = when {
            hasBrightHighlights && hdrEnabled -> 1.42f
            hasBrightHighlights -> 1.24f
            hdrEnabled -> 1.95f
            else -> 1.58f
        }
        val rawGain = if (p50 < targetMid) {
            val lift = (targetMid / max(0.08f, p50)).coerceIn(1.0f, maxGain)
            val headroom = if (hasBrightHighlights) 0.72f else 1.0f
            (1.0f + (lift - 1.0f) * headroom).coerceIn(1.0f, maxGain)
        } else {
            1.0f
        }

        // Local Retinex shadow recovery & highlight protection
        val shadowRoom = ((0.36f - p10) / 0.36f).coerceIn(0f, 1f)
        val shadowStrength = if (hdrEnabled) {
            0.28f + 0.32f * shadowRoom
        } else {
            0.14f + 0.18f * shadowRoom
        }
        val highlightCompress = if (hdrEnabled) 0.65f else 0.40f

        // Trust Camera2 HAL calibrated white balance (avoid gray-world blue shifts on warm indoor rooms)
        val wbRed = 1.0f
        val wbGreen = 1.0f
        val wbBlue = 1.0f

        // Gate sharpening harder in dim scenes so flat painted walls remain smooth and clean
        val noiseFloor = if (p50 < 0.25f) 7.5f else 4.5f
        val sharpenAmount = if (hdrEnabled) 0.46f else 0.32f
        val vibranceAmount = if (hdrEnabled) 0.14f else 0.08f

        return SceneProfile(
            exposureGain = rawGain,
            shadowStrength = shadowStrength,
            highlightCompress = highlightCompress,
            vibranceAmount = vibranceAmount,
            sharpenAmount = sharpenAmount,
            noiseFloor = noiseFloor,
            wbRed = wbRed,
            wbGreen = wbGreen,
            wbBlue = wbBlue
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
        val contrastBlend = if (hdrEnabled) 0.26f else 0.18f
        // Zero uniform black-lift keeps deep blacks (bezels, speakers, shadows) rich and contrasty
        return FloatArray(256) { i ->
            val x = i / 255f
            val sCurve = x * x * (3f - 2f * x)
            ((1f - contrastBlend) * x + contrastBlend * sCurve).coerceIn(0f, 1f)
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
        val hiThreshold = 0.62f
        val darkPivot = 0.48f
        val clarityGain = if (profile.sharpenAmount > 0.40f) 0.08f else 0.045f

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

                // Anchor deepest blacks (lum < 0.08 -> 20) smoothly so dark speakers/bezels stay rich black,
                // while ramping lift cleanly through mid-shadows (0.08..0.48) and strictly zeroing boost on highlights (>= 0.54)
                val blackAnchorTaper = ((lumNorm - 0.03f) / 0.09f).coerceIn(0f, 1f)
                val highlightTaper = (1f - ((lumNorm - 0.34f) / 0.24f).coerceIn(0f, 1f))
                val effectiveShadowWindow = blackAnchorTaper * highlightTaper

                val localAmbient = illGrid.sampleBilinear(x / maxXDenom, ny)
                val localShadowGain = if (localAmbient < darkPivot) {
                    val d = (darkPivot - localAmbient) / darkPivot
                    1f + profile.shadowStrength * (d * d * 0.35f + d * 0.65f)
                } else if (localAmbient > hiThreshold) {
                    val h = (localAmbient - hiThreshold) / (1f - hiThreshold)
                    1f - profile.highlightCompress * 0.26f * h
                } else {
                    1f
                }

                // Bright pixels above midtones never get > 1.0x upward boost (protects displays, faces, sky)
                val boostCandidate = (profile.exposureGain * localShadowGain).coerceAtLeast(1.0f)
                val combinedGain = if (boostCandidate > 1.0f && lumNorm >= 0.34f) {
                    1f + (boostCandidate - 1f) * highlightTaper
                } else if (lumNorm < 0.12f) {
                    1f + (boostCandidate - 1f) * blackAnchorTaper
                } else {
                    (profile.exposureGain * localShadowGain).coerceIn(0.76f, 2.55f)
                }.let { g ->
                    // In bright local highlight regions (>0.62), apply gentle downward highlight pull
                    if (localAmbient > hiThreshold && lumNorm > 0.56f) {
                        min(g, localShadowGain.coerceIn(0.80f, 1.0f))
                    } else {
                        g
                    }
                }

                // Monotonic rational curve + filmic contrast
                val rationalLum = ((combinedGain * lumNorm) / (1f + (combinedGain - 1f) * lumNorm))
                    .coerceIn(0f, 1f)
                val baseTarget = sCurveLut[(rationalLum * 255f).roundToInt().coerceIn(0, 255)]
                val midWeight = (4f * baseTarget * (1f - baseTarget)).coerceIn(0f, 1f) * effectiveShadowWindow
                val targetLum = (baseTarget + (baseTarget - localAmbient) * clarityGain * midWeight).coerceIn(0f, 1f)

                // Guard bright peak channel so colorful highlights (skin, red clothing, neon) never clip red/green channels separately
                val peakNorm = (max(rawR, max(rawG, rawB)) / 255f).coerceAtLeast(lumNorm)
                val rawLumScale = if (lumNorm > 0.004f) {
                    (targetLum / lumNorm).coerceIn(0.74f, 2.65f)
                } else {
                    1f
                }
                val lumScale = if (rawLumScale > 1f && peakNorm > 0.72f) {
                    val peakHeadroom = (1f - ((peakNorm - 0.72f) / 0.24f).coerceIn(0f, 1f))
                    1f + (rawLumScale - 1f) * peakHeadroom
                } else {
                    rawLumScale
                }

                var rOut = rawR * lumScale
                var gOut = rawG * lumScale
                var bOut = rawB * lumScale

                if (rOut > 235f) rOut = 235f + (rOut - 235f) / (1f + (rOut - 235f) / 40f)
                if (gOut > 235f) gOut = 235f + (gOut - 235f) / (1f + (gOut - 235f) / 40f)
                if (bOut > 235f) bOut = 235f + (bOut - 235f) / (1f + (bOut - 235f) / 40f)

                // Luma-preserving perceptual vibrance (muted tones pop cleanly without oversaturating skin/highlights)
                val maxC = max(rOut, max(gOut, bOut)).coerceAtLeast(1f)
                val minC = min(rOut, min(gOut, bOut))
                val sat = (maxC - minC) / maxC
                val satGain = 1f + profile.vibranceAmount * (1f - sat) * (1f - (lumNorm * 0.45f))
                val outLum = (0.2126f * rOut + 0.7152f * gOut + 0.0722f * bOut)

                val vr = (outLum + (rOut - outLum) * satGain).roundToInt().coerceIn(0, 255)
                val vg = (outLum + (gOut - outLum) * satGain).roundToInt().coerceIn(0, 255)
                val vb = (outLum + (bOut - outLum) * satGain).roundToInt().coerceIn(0, 255)

                pixels[idx] = (0xFF shl 24) or (vr shl 16) or (vg shl 8) or vb
            }
        }
    }

    private fun applyDetailAndDenoiseStrip(
        target: Bitmap,
        bandPixels: IntArray,
        width: Int,
        readHeight: Int,
        fullHeight: Int,
        writeCount: Int,
        targetStartY: Int,
        prevStripLastRow: IntArray?,
        sharpenAmount: Float,
        noiseFloor: Float,
        rowScratch: IntArray
    ) {
        if (fullHeight < 3 || width < 3) {
            for (i in 0 until writeCount) {
                target.setPixels(bandPixels, i * width, width, 0, targetStartY + i, width, 1)
            }
            return
        }

        var prevRow = prevStripLastRow?.copyOf() ?: IntArray(width)
        var currRow = bandPixels.copyOfRange(0, width)
        var nextRow = if (readHeight > 1) bandPixels.copyOfRange(width, width * 2) else IntArray(width)

        var prevLum = extractLumaRow(prevRow, 0, width)
        var currLum = extractLumaRow(currRow, 0, width)
        var nextLum = extractLumaRow(nextRow, 0, width)

        for (i in 0 until writeCount) {
            val imgY = targetStartY + i
            System.arraycopy(currRow, 0, rowScratch, 0, width)

            if (imgY > 0 && imgY < fullHeight - 1) {
                filterRowFromRollingNeighborhood(
                    dstRow = rowScratch,
                    dstOffset = 0,
                    width = width,
                    prevRow = prevRow,
                    currRow = currRow,
                    nextRow = nextRow,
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
                val recRow = prevRow
                val recLum = prevLum
                prevRow = currRow
                prevLum = currLum
                currRow = nextRow
                currLum = nextLum
                if (nextRowIdx < readHeight) {
                    System.arraycopy(bandPixels, nextRowIdx * width, recRow, 0, width)
                    fillLumaRow(recRow, 0, width, recLum)
                }
                nextRow = recRow
                nextLum = recLum
            }
        }
    }

    private fun filterArrayDetailAndDenoise(
        pixels: IntArray,
        width: Int,
        height: Int,
        sharpenAmount: Float,
        noiseFloor: Float
    ) {
        if (width < 3 || height < 3) return
        var prevRow = pixels.copyOfRange(0, width)
        var currRow = pixels.copyOfRange(width, width * 2)
        var nextRow = pixels.copyOfRange(width * 2, width * 3)

        var prevLum = extractLumaRow(prevRow, 0, width)
        var currLum = extractLumaRow(currRow, 0, width)
        var nextLum = extractLumaRow(nextRow, 0, width)

        for (y in 1 until height - 1) {
            filterRowFromRollingNeighborhood(
                dstRow = pixels,
                dstOffset = y * width,
                width = width,
                prevRow = prevRow,
                currRow = currRow,
                nextRow = nextRow,
                prevLum = prevLum,
                currLum = currLum,
                nextLum = nextLum,
                sharpenAmount = sharpenAmount,
                noiseFloor = noiseFloor
            )
            if (y + 2 < height) {
                val recRow = prevRow
                val recLum = prevLum
                prevRow = currRow
                prevLum = currLum
                currRow = nextRow
                currLum = nextLum
                System.arraycopy(pixels, (y + 2) * width, recRow, 0, width)
                fillLumaRow(recRow, 0, width, recLum)
                nextRow = recRow
                nextLum = recLum
            }
        }
    }

    private fun filterRowFromRollingNeighborhood(
        dstRow: IntArray,
        dstOffset: Int,
        width: Int,
        prevRow: IntArray,
        currRow: IntArray,
        nextRow: IntArray,
        prevLum: FloatArray,
        currLum: FloatArray,
        nextLum: FloatArray,
        sharpenAmount: Float,
        noiseFloor: Float
    ) {
        for (x in 1 until width - 1) {
            val cL = currLum[x]
            val blur8 = (currLum[x - 1] + currLum[x + 1] + prevLum[x] + nextLum[x]) * 0.15f +
                (prevLum[x - 1] + prevLum[x + 1] + nextLum[x - 1] + nextLum[x + 1]) * 0.10f
            val detail = cL - blur8
            val absD = abs(detail)

            val idx = dstOffset + x
            val cp = currRow[x]

            if (cL < 74f && absD < 13f) {
                // Edge-preserving gentle smooth for flat dim wall/shadow grain (leaves real edges >= 13 crisp)
                val up = prevRow[x]
                val dn = nextRow[x]
                val lf = currRow[x - 1]
                val rt = currRow[x + 1]
                val cr = (cp ushr 16) and 0xFF
                val cg = (cp ushr 8) and 0xFF
                val cb = cp and 0xFF

                val nr = ((up ushr 16 and 0xFF) + (dn ushr 16 and 0xFF) + (lf ushr 16 and 0xFF) + (rt ushr 16 and 0xFF)) * 0.25f
                val ng = ((up ushr 8 and 0xFF) + (dn ushr 8 and 0xFF) + (lf ushr 8 and 0xFF) + (rt ushr 8 and 0xFF)) * 0.25f
                val nb = ((up and 0xFF) + (dn and 0xFF) + (lf and 0xFF) + (rt and 0xFF)) * 0.25f

                // Blend 28% toward neighbor mean in flat dim areas -> cleaner walls with zero smear on edges
                val r = (cr * 0.72f + nr * 0.28f).roundToInt().coerceIn(0, 255)
                val g = (cg * 0.72f + ng * 0.28f).roundToInt().coerceIn(0, 255)
                val b = (cb * 0.72f + nb * 0.28f).roundToInt().coerceIn(0, 255)
                dstRow[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            } else if (cL >= 52f && cL <= 232f && absD > noiseFloor && sharpenAmount > 0.01f) {
                // Luma-gated sharpening: crisp midtone edges/text without adding shadow grain or bright-edge halos
                val effectiveDetail = (absD - noiseFloor) * (if (detail >= 0f) 1f else -1f)
                val delta = (effectiveDetail * sharpenAmount).coerceIn(-22f, 22f).roundToInt()
                if (delta != 0) {
                    val r = (((cp ushr 16) and 0xFF) + delta).coerceIn(0, 255)
                    val g = (((cp ushr 8) and 0xFF) + delta).coerceIn(0, 255)
                    val b = ((cp and 0xFF) + delta).coerceIn(0, 255)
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
