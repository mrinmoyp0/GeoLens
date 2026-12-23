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
    )

    private class BilinearXTable(
        val x0: IntArray,
        val x1: IntArray,
        val fx: FloatArray
    )

    private fun buildBilinearXTable(width: Int, gridW: Int): BilinearXTable {
        val x0Arr = IntArray(width)
        val x1Arr = IntArray(width)
        val fxArr = FloatArray(width)
        val maxXDenom = (width - 1).coerceAtLeast(1).toFloat()
        if (gridW <= 1) {
            return BilinearXTable(x0Arr, x1Arr, fxArr)
        }
        val maxGx = (gridW - 1).toFloat()
        for (x in 0 until width) {
            val gx = ((x / maxXDenom) * maxGx).coerceIn(0f, maxGx)
            val ix0 = gx.toInt().coerceIn(0, gridW - 1)
            x0Arr[x] = ix0
            x1Arr[x] = (ix0 + 1).coerceAtMost(gridW - 1)
            fxArr[x] = gx - ix0
        }
        return BilinearXTable(x0Arr, x1Arr, fxArr)
    }

    /**
     * Enhances a full-resolution mutable ARGB_8888 [bitmap] in-place using bounded horizontal
     * strips so 12MP-50MP photos process quickly with minimal heap allocation and minimal JNI calls.
     */
    fun enhanceBitmap(bitmap: Bitmap, hdrEnabled: Boolean, multiFrameMerged: Boolean = false): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 4 || h < 4) return bitmap

        val target = if (bitmap.isMutable && bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            bitmap.copy(Bitmap.Config.ARGB_8888, true)
        }

        val (profile, illGrid) = analyzeScene(w, h, hdrEnabled, multiFrameMerged) { srcY, rowOut ->
            target.getPixels(rowOut, 0, w, 0, srcY, w, 1)
        }

        val sCurveLut = buildContrastCurveLut(hdrEnabled)
        val xTable = buildBilinearXTable(w, illGrid.gridW)

        val stripRows = 256
        val maxWriteHeight = min(h, stripRows)
        val maxBandHeight = min(h, stripRows + 1)
        val bandPixels = IntArray(w * maxBandHeight)
        val outBandPixels = IntArray(w * maxWriteHeight)

        var rollPrevRow = IntArray(w)
        var rollCurrRow = IntArray(w)
        var rollNextRow = IntArray(w)
        var rollPrevLum = FloatArray(w)
        var rollCurrLum = FloatArray(w)
        var rollNextLum = FloatArray(w)
        val prevStripLastRow = IntArray(w)
        var hasPrevStripLastRow = false

        var yStart = 0
        while (yStart < h) {
            val yEndExclusive = min(h, yStart + stripRows)
            val readBottomExclusive = (yEndExclusive + 1).coerceAtMost(h)
            val readH = readBottomExclusive - yStart

            target.getPixels(bandPixels, 0, w, 0, yStart, w, readH)

            // 1. Apply highlight-safe light balance, local midtone clarity & contrast tone map once per pixel
            toneAndColorPass(
                pixels = bandPixels,
                width = w,
                startYInImage = yStart,
                bandHeight = readH,
                fullHeight = h,
                profile = profile,
                illGrid = illGrid,
                xTable = xTable,
                sCurveLut = sCurveLut,
                multiFrameMerged = multiFrameMerged
            )

            // 2. Apply shadow-noise smoothing + edge-gated anti-halo luminance sharpening using exact 3-row neighborhood
            val writeCount = yEndExclusive - yStart
            val nextBoundarySrcOff = (writeCount - 1) * w

            if (fullHeightLessThan3OrNarrow(h, w)) {
                System.arraycopy(bandPixels, 0, outBandPixels, 0, writeCount * w)
            } else {
                if (hasPrevStripLastRow) {
                    System.arraycopy(prevStripLastRow, 0, rollPrevRow, 0, w)
                } else {
                    rollPrevRow.fill(0)
                }
                System.arraycopy(bandPixels, 0, rollCurrRow, 0, w)
                if (readH > 1) {
                    System.arraycopy(bandPixels, w, rollNextRow, 0, w)
                } else {
                    rollNextRow.fill(0)
                }

                fillLumaRow(rollPrevRow, 0, w, rollPrevLum)
                fillLumaRow(rollCurrRow, 0, w, rollCurrLum)
                fillLumaRow(rollNextRow, 0, w, rollNextLum)

                for (i in 0 until writeCount) {
                    val imgY = yStart + i
                    val dstOff = i * w
                    System.arraycopy(rollCurrRow, 0, outBandPixels, dstOff, w)

                    if (imgY > 0 && imgY < h - 1) {
                        filterRowFromRollingNeighborhood(
                            dstRow = outBandPixels,
                            dstOffset = dstOff,
                            width = w,
                            prevRow = rollPrevRow,
                            currRow = rollCurrRow,
                            nextRow = rollNextRow,
                            prevLum = rollPrevLum,
                            currLum = rollCurrLum,
                            nextLum = rollNextLum,
                            sharpenAmount = profile.sharpenAmount,
                            noiseFloor = profile.noiseFloor,
                            multiFrameMerged = multiFrameMerged
                        )
                    }

                    if (i + 1 < writeCount) {
                        val nextRowIdx = i + 2
                        val recRow = rollPrevRow
                        val recLum = rollPrevLum
                        rollPrevRow = rollCurrRow
                        rollPrevLum = rollCurrLum
                        rollCurrRow = rollNextRow
                        rollCurrLum = rollNextLum
                        if (nextRowIdx < readH) {
                            System.arraycopy(bandPixels, nextRowIdx * w, recRow, 0, w)
                            fillLumaRow(recRow, 0, w, recLum)
                        }
                        rollNextRow = recRow
                        rollNextLum = recLum
                    }
                }
            }

            // Single batched JNI copy-back per 256-row strip instead of per-row setPixels calls
            target.setPixels(outBandPixels, 0, w, 0, yStart, w, writeCount)
            System.arraycopy(bandPixels, nextBoundarySrcOff, prevStripLastRow, 0, w)
            hasPrevStripLastRow = true

            yStart = yEndExclusive
        }

        return target
    }

    private fun fullHeightLessThan3OrNarrow(fullHeight: Int, width: Int): Boolean =
        fullHeight < 3 || width < 3

    /**
     * Pure pixel-buffer entry point used in unit tests and synthetic image validation.
     */
    internal fun enhancePixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        hdrEnabled: Boolean,
        multiFrameMerged: Boolean = false
    ): IntArray {
        if (width < 4 || height < 4 || pixels.size < width * height) {
            return pixels.copyOf()
        }
        val out = pixels.copyOf()
        val (profile, illGrid) = analyzeScene(width, height, hdrEnabled, multiFrameMerged) { srcY, rowOut ->
            System.arraycopy(out, srcY * width, rowOut, 0, width)
        }
        val sCurveLut = buildContrastCurveLut(hdrEnabled)
        val xTable = buildBilinearXTable(width, illGrid.gridW)

        toneAndColorPass(
            pixels = out,
            width = width,
            startYInImage = 0,
            bandHeight = height,
            fullHeight = height,
            profile = profile,
            illGrid = illGrid,
            xTable = xTable,
            sCurveLut = sCurveLut,
            multiFrameMerged = multiFrameMerged
        )

        filterArrayDetailAndDenoise(
            pixels = out,
            width = width,
            height = height,
            sharpenAmount = profile.sharpenAmount,
            noiseFloor = profile.noiseFloor,
            multiFrameMerged = multiFrameMerged
        )
        return out
    }

    private inline fun analyzeScene(
        w: Int,
        h: Int,
        hdrEnabled: Boolean,
        multiFrameMerged: Boolean,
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

        val profile = computeSceneProfile(hist, sumR, sumG, sumB, count, hdrEnabled, multiFrameMerged)
        blurGridSeparable(gridData, gw, gh, radius = max(2, min(gw, gh) / 14))
        return profile to IlluminationGrid(gw, gh, gridData)
    }

    internal fun computeSceneProfile(
        hist: IntArray,
        sumR: Long,
        sumG: Long,
        sumB: Long,
        sampleCount: Int,
        hdrEnabled: Boolean,
        multiFrameMerged: Boolean = false
    ): SceneProfile {
        val total = sampleCount.coerceAtLeast(1)
        val p10 = percentileFromHist(hist, total, 0.10f) / 255f
        val p50 = percentileFromHist(hist, total, 0.50f) / 255f
        val p75 = percentileFromHist(hist, total, 0.75f) / 255f
        val p92 = percentileFromHist(hist, total, 0.92f) / 255f

        // Detect mixed bright-highlight scenes (screens, windows, skies inside dark rooms) and well-lit high-key portraits:
        // restrain global boost so highlights & bright skin tones never bleach or blow out.
        val hasBrightHighlights = p92 > 0.72f
        val isHighKeyPortrait = p50 >= 0.36f && p75 > 0.62f && p92 > 0.76f
        val targetMid = if (hdrEnabled) 0.44f else 0.40f
        val maxGain = when {
            isHighKeyPortrait && hdrEnabled -> 1.12f
            isHighKeyPortrait -> 1.06f
            hasBrightHighlights && hdrEnabled -> 1.42f
            hasBrightHighlights -> 1.24f
            hdrEnabled -> 1.95f
            else -> 1.58f
        }
        val rawGain = if (p50 < targetMid) {
            val lift = (targetMid / max(0.08f, p50)).coerceIn(1.0f, maxGain)
            val headroom = when {
                isHighKeyPortrait -> 0.45f
                hasBrightHighlights -> 0.72f
                else -> 1.0f
            }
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
        val highlightCompress = when {
            isHighKeyPortrait && hdrEnabled -> 0.72f
            hdrEnabled -> 0.65f
            isHighKeyPortrait -> 0.48f
            else -> 0.40f
        }

        // Trust Camera2 HAL calibrated white balance (avoid gray-world blue shifts on warm indoor rooms)
        val wbRed = 1.0f
        val wbGreen = 1.0f
        val wbBlue = 1.0f

        // Temporal merge lowers sensor shot noise cleanly so micro-detail sharpening can run crisp without grain
        val noiseFloor = when {
            multiFrameMerged && p50 < 0.25f -> 3.4f
            multiFrameMerged -> 2.0f
            p50 < 0.25f -> 5.0f
            else -> 2.8f
        }
        val sharpenAmount = when {
            multiFrameMerged && hdrEnabled -> 0.80f
            multiFrameMerged -> 0.62f
            hdrEnabled -> 0.68f
            else -> 0.52f
        }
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
        xTable: BilinearXTable,
        sCurveLut: FloatArray,
        multiFrameMerged: Boolean = false
    ) {
        val maxYDenom = (fullHeight - 1).coerceAtLeast(1).toFloat()
        val gridW = illGrid.gridW
        val gridH = illGrid.gridH
        val gridData = illGrid.data
        val isSingleCellGrid = gridW <= 1 && gridH <= 1
        val x0Arr = xTable.x0
        val x1Arr = xTable.x1
        val fxArr = xTable.fx

        val hiThreshold = 0.62f
        val darkPivot = 0.48f
        val clarityGain = when {
            multiFrameMerged && profile.sharpenAmount > 0.70f -> 0.17f
            profile.sharpenAmount > 0.60f -> 0.15f
            multiFrameMerged -> 0.13f
            else -> 0.11f
        }

        val profGain = profile.exposureGain
        val shadowStr = profile.shadowStrength
        val hiComp = profile.highlightCompress
        val vibAmt = profile.vibranceAmount
        val wbR = profile.wbRed
        val wbG = profile.wbGreen
        val wbB = profile.wbBlue

        for (localY in 0 until bandHeight) {
            val imgY = startYInImage + localY
            val ny = imgY / maxYDenom
            val rowOff = localY * width

            // Precompute vertical grid lookup once per row instead of per pixel
            val gy = if (gridH > 1) (ny * (gridH - 1)).coerceIn(0f, (gridH - 1).toFloat()) else 0f
            val y0 = gy.toInt().coerceIn(0, gridH - 1)
            val y1 = (y0 + 1).coerceAtMost(gridH - 1)
            val fy = gy - y0
            val row0Off = y0 * gridW
            val row1Off = y1 * gridW

            for (x in 0 until width) {
                val idx = rowOff + x
                val p = pixels[idx]
                val rawR = ((p ushr 16) and 0xFF) * wbR
                val rawG = ((p ushr 8) and 0xFF) * wbG
                val rawB = (p and 0xFF) * wbB

                val lum255 = (0.2126f * rawR + 0.7152f * rawG + 0.0722f * rawB).coerceIn(0f, 255f)
                val lumNorm = lum255 / 255f

                // Anchor deepest blacks smoothly while unlocking full local micro-contrast clarity on walls/tiles/objects
                val blackAnchorTaper = ((lumNorm - 0.03f) / 0.09f).coerceIn(0f, 1f)
                val highlightTaper = (1f - ((lumNorm - 0.34f) / 0.24f).coerceIn(0f, 1f))

                val localAmbient = if (isSingleCellGrid) {
                    gridData.getOrElse(0) { 0.5f }
                } else {
                    val x0 = x0Arr[x]
                    val x1 = x1Arr[x]
                    val fx = fxArr[x]
                    val v00 = gridData[row0Off + x0]
                    val v10 = gridData[row0Off + x1]
                    val v01 = gridData[row1Off + x0]
                    val v11 = gridData[row1Off + x1]
                    val top = v00 + (v10 - v00) * fx
                    val bot = v01 + (v11 - v01) * fx
                    top + (bot - top) * fy
                }

                val localShadowGain = if (localAmbient < darkPivot) {
                    val d = (darkPivot - localAmbient) / darkPivot
                    1f + shadowStr * (d * d * 0.35f + d * 0.65f)
                } else if (localAmbient > hiThreshold) {
                    val h = (localAmbient - hiThreshold) / (1f - hiThreshold)
                    1f - hiComp * 0.26f * h
                } else {
                    1f
                }

                // Bright pixels above midtones never get > 1.0x upward boost (protects displays, faces, sky)
                val boostCandidate = (profGain * localShadowGain).coerceAtLeast(1.0f)
                var combinedGain = if (boostCandidate > 1.0f && lumNorm >= 0.34f) {
                    1f + (boostCandidate - 1f) * highlightTaper
                } else if (lumNorm < 0.12f) {
                    1f + (boostCandidate - 1f) * blackAnchorTaper
                } else {
                    (profGain * localShadowGain).coerceIn(0.76f, 2.55f)
                }
                if (localAmbient > hiThreshold && lumNorm > 0.56f) {
                    combinedGain = min(combinedGain, localShadowGain.coerceIn(0.80f, 1.0f))
                }

                // Monotonic rational curve + filmic contrast + asymmetric highlight-safe local clarity
                val rationalLum = ((combinedGain * lumNorm) / (1f + (combinedGain - 1f) * lumNorm))
                    .coerceIn(0f, 1f)
                val baseTarget = sCurveLut[(rationalLum * 255f).roundToInt().coerceIn(0, 255)]
                val clarityFloor = ((baseTarget - 0.05f) / 0.10f).coerceIn(0f, 1f)
                val rawClarityDelta = baseTarget - localAmbient
                val clarityCeiling = if (rawClarityDelta > 0f) {
                    (1f - ((baseTarget - 0.54f) / 0.14f).coerceIn(0f, 1f))
                } else {
                    (1f - ((baseTarget - 0.76f) / 0.18f).coerceIn(0f, 1f))
                }
                val midWeight = (4f * baseTarget * (1f - baseTarget)).coerceIn(0f, 1f) * clarityFloor * clarityCeiling
                val targetLum = (baseTarget + rawClarityDelta * clarityGain * midWeight).coerceIn(0f, 1f)

                // Guard bright peak channel so warm illuminated skin, red fabrics, and bright pillows never lift toward pale white
                val peakNorm = (max(rawR, max(rawG, rawB)) / 255f).coerceAtLeast(lumNorm)
                val rawLumScale = if (lumNorm > 0.004f) {
                    (targetLum / lumNorm).coerceIn(0.74f, 2.65f)
                } else {
                    1f
                }
                val lumScale = if (rawLumScale > 1f && peakNorm > 0.64f) {
                    val peakHeadroom = (1f - ((peakNorm - 0.64f) / 0.26f).coerceIn(0f, 1f))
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
                val satGain = 1f + vibAmt * (1f - sat) * (1f - (lumNorm * 0.45f))
                val outLum = (0.2126f * rOut + 0.7152f * gOut + 0.0722f * bOut)

                val vr = (outLum + (rOut - outLum) * satGain).roundToInt().coerceIn(0, 255)
                val vg = (outLum + (gOut - outLum) * satGain).roundToInt().coerceIn(0, 255)
                val vb = (outLum + (bOut - outLum) * satGain).roundToInt().coerceIn(0, 255)

                pixels[idx] = (0xFF shl 24) or (vr shl 16) or (vg shl 8) or vb
            }
        }
    }

    private fun filterArrayDetailAndDenoise(
        pixels: IntArray,
        width: Int,
        height: Int,
        sharpenAmount: Float,
        noiseFloor: Float,
        multiFrameMerged: Boolean = false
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
                noiseFloor = noiseFloor,
                multiFrameMerged = multiFrameMerged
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
        noiseFloor: Float,
        multiFrameMerged: Boolean
    ) {
        val smoothMaxLuma = if (multiFrameMerged) 42f else 64f
        val smoothMaxDiff = if (multiFrameMerged) 5.5f else 6.5f
        val smoothBlend = if (multiFrameMerged) 0.18f else 0.22f
        val smoothKeep = 1f - smoothBlend

        for (x in 1 until width - 1) {
            val cL = currLum[x]
            val lL = currLum[x - 1]
            val rL = currLum[x + 1]
            val uL = prevLum[x]
            val dL = nextLum[x]
            val blur8 = (lL + rL + uL + dL) * 0.15f +
                (prevLum[x - 1] + prevLum[x + 1] + nextLum[x - 1] + nextLum[x + 1]) * 0.10f
            val detail = cL - blur8
            val absD = abs(detail)

            val idx = dstOffset + x
            val cp = currRow[x]

            if (cL < smoothMaxLuma && absD < smoothMaxDiff) {
                // Smooth only low-level flat dark shadow grain; real textures >= 6.5f or >= 64 luma stay untouched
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

                val r = (cr * smoothKeep + nr * smoothBlend).roundToInt().coerceIn(0, 255)
                val g = (cg * smoothKeep + ng * smoothBlend).roundToInt().coerceIn(0, 255)
                val b = (cb * smoothKeep + nb * smoothBlend).roundToInt().coerceIn(0, 255)
                dstRow[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            } else if (cL >= 38f && cL <= 236f && absD > noiseFloor && sharpenAmount > 0.01f) {
                // Anti-halo edge-clamped micro-sharpening: boosts real textures without bright outline rings
                val effectiveDetail = (absD - noiseFloor) * (if (detail >= 0f) 1f else -1f)
                val rawDelta = effectiveDetail * sharpenAmount
                val minN = min(min(lL, rL), min(uL, dL))
                val maxN = max(max(lL, rL), max(uL, dL))
                val maxUp = ((maxN + 12f) - cL).coerceAtLeast(0f)
                val maxDown = ((minN - 12f) - cL).coerceAtMost(0f)
                val clampedDelta = rawDelta.coerceIn(maxDown, maxUp).coerceIn(-26f, 26f)
                val delta = clampedDelta.roundToInt()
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
