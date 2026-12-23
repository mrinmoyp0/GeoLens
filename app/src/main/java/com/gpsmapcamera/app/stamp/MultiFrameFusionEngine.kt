package com.gpsmapcamera.app.stamp

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Rect
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Custom on-device Multi-Frame Burst Alignment & Temporal Merge Engine (Option 2).
 *
 * Selects the sharpest reference frame ("lucky frame") from a burst, estimates sub-pixel
 * 2D alignment across coarse thumbnails + 5 full-resolution anchor patches, interpolates
 * aligned samples cleanly, and performs motion-ghost-rejected temporal averaging to reduce
 * sensor noise while preserving true edge micro-texture without spatial blur.
 */
object MultiFrameFusionEngine {

    data class MergeResult(
        val bitmap: Bitmap,
        val framesMerged: Int
    )

    internal data class ThumbFrame(
        val index: Int,
        val width: Int,
        val height: Int,
        val luma: IntArray,
        val sharpnessScore: Double
    )

    internal data class SubPixelShift(
        val dx: Float,
        val dy: Float
    )

    fun mergeJpegBurst(
        burstFrames: List<ByteArray>,
        mirrorHorizontally: Boolean,
        targetAspectRatio: Float?,
        maxLongEdgePx: Int
    ): MergeResult? {
        if (burstFrames.isEmpty()) return null
        if (burstFrames.size == 1) {
            val single = PhotoStampProcessor.decodeAndCropSingleFrame(
                jpegBytes = burstFrames[0],
                mirrorHorizontally = mirrorHorizontally,
                targetAspectRatio = targetAspectRatio,
                maxLongEdgePx = maxLongEdgePx
            ) ?: return null
            return MergeResult(single, framesMerged = 1)
        }

        // 1. Fast low-memory thumbnail probe across all burst frames to select the sharpest reference
        val thumbs = ArrayList<ThumbFrame>(burstFrames.size)
        for (i in burstFrames.indices) {
            decodeThumbLuma(burstFrames[i], i, mirrorHorizontally, targetAspectRatio)?.let { thumbs.add(it) }
        }
        val refIdx = pickReferenceFrameIndex(thumbs.map { it.index to it.sharpnessScore }) ?: 0
        val refThumb = thumbs.firstOrNull { it.index == refIdx }

        val refBitmap = PhotoStampProcessor.decodeAndCropSingleFrame(
            jpegBytes = burstFrames[refIdx],
            mirrorHorizontally = mirrorHorizontally,
            targetAspectRatio = targetAspectRatio,
            maxLongEdgePx = maxLongEdgePx
        ) ?: return null

        val w = refBitmap.width
        val h = refBitmap.height
        if (w < 16 || h < 16) return MergeResult(refBitmap, framesMerged = 1)

        val refPixels = IntArray(w * h)
        refBitmap.getPixels(refPixels, 0, w, 0, 0, w, h)
        // Quantized per-pixel running weight accumulator (32 = 1.0 reference weight)
        val weightAcc = ByteArray(w * h) { 32 }

        var mergedCount = 1
        val stripRows = 256
        val altStripBuf = IntArray(w * (stripRows + 2))
        val altRow0 = IntArray(w)
        val altRow1 = IntArray(w)

        for (k in burstFrames.indices) {
            if (k == refIdx) continue
            val altBitmap = PhotoStampProcessor.decodeAndCropSingleFrame(
                jpegBytes = burstFrames[k],
                mirrorHorizontally = mirrorHorizontally,
                targetAspectRatio = targetAspectRatio,
                maxLongEdgePx = maxLongEdgePx
            ) ?: continue

            try {
                if (altBitmap.width != w || altBitmap.height != h) {
                    continue
                }

                // 2. Coarse thumbnail alignment -> full-res 5-patch sub-pixel refinement
                val altThumb = thumbs.firstOrNull { it.index == k }
                val coarse = if (refThumb != null && altThumb != null &&
                    refThumb.width == altThumb.width && refThumb.height == altThumb.height
                ) {
                    estimateCoarseShift(refThumb, altThumb, w, h)
                } else {
                    0 to 0
                }
                val refined = refineSubPixelShift(
                    refPixels = refPixels,
                    width = w,
                    height = h,
                    coarseDx = coarse.first,
                    coarseDy = coarse.second,
                    sampleAltRect = { rx, ry, rw, rh, dst ->
                        altBitmap.getPixels(dst, 0, rw, rx, ry, rw, rh)
                    }
                )

                // 3. Reject badly shaken outlier frames (> 8% frame width drift) cleanly
                if (abs(refined.dx) > w * 0.08f || abs(refined.dy) > h * 0.08f) {
                    continue
                }

                // 4. Strip-by-strip temporal merge with motion-ghost rejection
                val dyFloor = floor(refined.dy.toDouble()).toInt()
                val dyNext = dyFloor + 1
                val fy = refined.dy - dyFloor
                val useBilinear = abs(refined.dx - refined.dx.roundToInt()) > 0.08f ||
                    abs(refined.dy - refined.dy.roundToInt()) > 0.08f

                var yStart = 0
                while (yStart < h) {
                    val yEnd = min(h, yStart + stripRows)
                    val writeH = yEnd - yStart

                    val minSrcY = (yStart + dyFloor).coerceIn(0, h - 1)
                    val maxSrcY = (yEnd - 1 + dyNext).coerceIn(0, h - 1)
                    val readH = (maxSrcY - minSrcY + 1).coerceIn(1, h - minSrcY)

                    if (readH <= stripRows + 2) {
                        altBitmap.getPixels(altStripBuf, 0, w, 0, minSrcY, w, readH)
                        mergeStrip(
                            refPixels = refPixels,
                            weightAcc = weightAcc,
                            width = w,
                            height = h,
                            yStart = yStart,
                            writeH = writeH,
                            shift = refined,
                            useBilinear = useBilinear,
                            altSrc = altStripBuf,
                            altSrcStartY = minSrcY,
                            altSrcStride = w
                        )
                    } else {
                        for (y in yStart until yEnd) {
                            val sy0 = (y + dyFloor).coerceIn(0, h - 1)
                            val sy1 = (y + dyNext).coerceIn(0, h - 1)
                            altBitmap.getPixels(altRow0, 0, w, 0, sy0, w, 1)
                            if (sy1 != sy0) {
                                altBitmap.getPixels(altRow1, 0, w, 0, sy1, w, 1)
                            } else {
                                System.arraycopy(altRow0, 0, altRow1, 0, w)
                            }
                            mergeSingleRow(
                                refPixels = refPixels,
                                weightAcc = weightAcc,
                                width = w,
                                y = y,
                                dx = refined.dx,
                                fy = fy,
                                useBilinear = useBilinear,
                                altRow0 = altRow0,
                                altRow1 = altRow1
                            )
                        }
                    }

                    yStart = yEnd
                }
                mergedCount++
            } finally {
                altBitmap.recycle()
            }
        }

        if (mergedCount > 1) {
            refBitmap.setPixels(refPixels, 0, w, 0, 0, w, h)
        }
        return MergeResult(refBitmap, framesMerged = mergedCount)
    }

    /**
     * Pure pixel-array burst alignment + ghost-safe temporal merge helper used in unit tests
     * and synthetic frame verification.
     */
    internal fun alignAndMergePixels(
        frames: List<IntArray>,
        width: Int,
        height: Int
    ): IntArray {
        if (frames.isEmpty()) return IntArray(0)
        if (frames.size == 1 || width < 16 || height < 16) return frames[0].copyOf()

        // Pick frame 0 unless a later burst frame is meaningfully sharper (> 8% higher gradient)
        val scores = DoubleArray(frames.size) { idx -> computeArrayGradientScore(frames[idx], width, height) }
        val refIdx = pickReferenceFrameIndex(scores.indices.map { it to scores[it] }) ?: 0
        val out = frames[refIdx].copyOf()
        val weightAcc = ByteArray(width * height) { 32 }

        for (k in frames.indices) {
            if (k == refIdx) continue
            val alt = frames[k]
            if (alt.size < width * height) continue

            val coarse = estimateArrayCoarseShift(out, alt, width, height)
            val refined = refineSubPixelShift(
                refPixels = out,
                width = width,
                height = height,
                coarseDx = coarse.first,
                coarseDy = coarse.second,
                sampleAltRect = { rx, ry, rw, rh, dst ->
                    for (py in 0 until rh) {
                        System.arraycopy(alt, (ry + py) * width + rx, dst, py * rw, rw)
                    }
                }
            )
            val useBilinear = abs(refined.dx - refined.dx.roundToInt()) > 0.08f ||
                abs(refined.dy - refined.dy.roundToInt()) > 0.08f

            mergeStrip(
                refPixels = out,
                weightAcc = weightAcc,
                width = width,
                height = height,
                yStart = 0,
                writeH = height,
                shift = refined,
                useBilinear = useBilinear,
                altSrc = alt,
                altSrcStartY = 0,
                altSrcStride = width
            )
        }
        return out
    }

    private fun mergeStrip(
        refPixels: IntArray,
        weightAcc: ByteArray,
        width: Int,
        height: Int,
        yStart: Int,
        writeH: Int,
        shift: SubPixelShift,
        useBilinear: Boolean,
        altSrc: IntArray,
        altSrcStartY: Int,
        altSrcStride: Int
    ) {
        val dxFloor = floor(shift.dx.toDouble()).toInt()
        val dyFloor = floor(shift.dy.toDouble()).toInt()
        val fx = ((shift.dx - dxFloor) * 256f).roundToInt().coerceIn(0, 255)
        val fy = ((shift.dy - dyFloor) * 256f).roundToInt().coerceIn(0, 255)
        val dxRound = shift.dx.roundToInt()
        val dyRound = shift.dy.roundToInt()
        val maxAltY = altSrc.size / altSrcStride - 1

        for (localY in 0 until writeH) {
            val y = yStart + localY
            val refRowOff = y * width

            if (!useBilinear) {
                val sy = (y + dyRound).coerceIn(0, height - 1)
                val bufY = (sy - altSrcStartY).coerceIn(0, maxAltY)
                val altOff = bufY * altSrcStride
                for (x in 0 until width) {
                    val sx = (x + dxRound).coerceIn(0, width - 1)
                    mergePixel(refPixels, weightAcc, refRowOff + x, altSrc[altOff + sx])
                }
            } else {
                val sy0 = (y + dyFloor).coerceIn(0, height - 1)
                val sy1 = (y + dyFloor + 1).coerceIn(0, height - 1)
                val bufY0 = (sy0 - altSrcStartY).coerceIn(0, maxAltY) * altSrcStride
                val bufY1 = (sy1 - altSrcStartY).coerceIn(0, maxAltY) * altSrcStride
                val invFx = 256 - fx
                val invFy = 256 - fy
                val w00 = (invFx * invFy) ushr 8
                val w10 = (fx * invFy) ushr 8
                val w01 = (invFx * fy) ushr 8
                val w11 = (256 - w00 - w10 - w01).coerceAtLeast(0)

                for (x in 0 until width) {
                    val sx0 = (x + dxFloor).coerceIn(0, width - 1)
                    val sx1 = (x + dxFloor + 1).coerceIn(0, width - 1)
                    val p00 = altSrc[bufY0 + sx0]
                    val p10 = altSrc[bufY0 + sx1]
                    val p01 = altSrc[bufY1 + sx0]
                    val p11 = altSrc[bufY1 + sx1]

                    val ar = (((p00 ushr 16 and 0xFF) * w00 + (p10 ushr 16 and 0xFF) * w10 +
                        (p01 ushr 16 and 0xFF) * w01 + (p11 ushr 16 and 0xFF) * w11 + 128) ushr 8).coerceIn(0, 255)
                    val ag = (((p00 ushr 8 and 0xFF) * w00 + (p10 ushr 8 and 0xFF) * w10 +
                        (p01 ushr 8 and 0xFF) * w01 + (p11 ushr 8 and 0xFF) * w11 + 128) ushr 8).coerceIn(0, 255)
                    val ab = (((p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 +
                        (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11 + 128) ushr 8).coerceIn(0, 255)

                    val altSample = (0xFF shl 24) or (ar shl 16) or (ag shl 8) or ab
                    mergePixel(refPixels, weightAcc, refRowOff + x, altSample)
                }
            }
        }
    }

    private fun mergeSingleRow(
        refPixels: IntArray,
        weightAcc: ByteArray,
        width: Int,
        y: Int,
        dx: Float,
        fy: Float,
        useBilinear: Boolean,
        altRow0: IntArray,
        altRow1: IntArray
    ) {
        val refRowOff = y * width
        if (!useBilinear) {
            val dxRound = dx.roundToInt()
            for (x in 0 until width) {
                val sx = (x + dxRound).coerceIn(0, width - 1)
                mergePixel(refPixels, weightAcc, refRowOff + x, altRow0[sx])
            }
            return
        }
        val dxFloor = floor(dx.toDouble()).toInt()
        val fx = ((dx - dxFloor) * 256f).roundToInt().coerceIn(0, 255)
        val fyInt = (fy * 256f).roundToInt().coerceIn(0, 255)
        val invFx = 256 - fx
        val invFy = 256 - fyInt
        val w00 = (invFx * invFy) ushr 8
        val w10 = (fx * invFy) ushr 8
        val w01 = (invFx * fyInt) ushr 8
        val w11 = (256 - w00 - w10 - w01).coerceAtLeast(0)

        for (x in 0 until width) {
            val sx0 = (x + dxFloor).coerceIn(0, width - 1)
            val sx1 = (x + dxFloor + 1).coerceIn(0, width - 1)
            val p00 = altRow0[sx0]
            val p10 = altRow0[sx1]
            val p01 = altRow1[sx0]
            val p11 = altRow1[sx1]

            val ar = (((p00 ushr 16 and 0xFF) * w00 + (p10 ushr 16 and 0xFF) * w10 +
                (p01 ushr 16 and 0xFF) * w01 + (p11 ushr 16 and 0xFF) * w11 + 128) ushr 8).coerceIn(0, 255)
            val ag = (((p00 ushr 8 and 0xFF) * w00 + (p10 ushr 8 and 0xFF) * w10 +
                (p01 ushr 8 and 0xFF) * w01 + (p11 ushr 8 and 0xFF) * w11 + 128) ushr 8).coerceIn(0, 255)
            val ab = (((p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 +
                (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11 + 128) ushr 8).coerceIn(0, 255)

            mergePixel(refPixels, weightAcc, refRowOff + x, (0xFF shl 24) or (ar shl 16) or (ag shl 8) or ab)
        }
    }

    private fun mergePixel(
        refPixels: IntArray,
        weightAcc: ByteArray,
        idx: Int,
        altPx: Int
    ) {
        val rp = refPixels[idx]
        val rr = (rp ushr 16) and 0xFF
        val rg = (rp ushr 8) and 0xFF
        val rb = rp and 0xFF

        val ar = (altPx ushr 16) and 0xFF
        val ag = (altPx ushr 8) and 0xFF
        val ab = altPx and 0xFF

        val refL = (54 * rr + 183 * rg + 19 * rb) ushr 8
        val altL = (54 * ar + 183 * ag + 19 * ab) ushr 8
        val maxChromaDiff = max(abs(ar - rr), abs(ab - rb)) ushr 1
        val diff = max(abs(altL - refL), maxChromaDiff)

        // Ghost guard: merge matching stationary surfaces/edges firmly while rejecting moved pixels
        val w = when {
            diff <= 14 -> 26
            diff < 32 -> ((32 - diff) * 26) / 18
            else -> 0
        }
        if (w <= 0) return

        val wPrev = weightAcc[idx].toInt() and 0xFF
        val wTot = wPrev + w
        val mr = ((rr * wPrev + ar * w + (wTot ushr 1)) / wTot).coerceIn(0, 255)
        val mg = ((rg * wPrev + ag * w + (wTot ushr 1)) / wTot).coerceIn(0, 255)
        val mb = ((rb * wPrev + ab * w + (wTot ushr 1)) / wTot).coerceIn(0, 255)

        refPixels[idx] = (0xFF shl 24) or (mr shl 16) or (mg shl 8) or mb
        weightAcc[idx] = wTot.coerceAtMost(255).toByte()
    }

    private fun pickReferenceFrameIndex(indexedScores: List<Pair<Int, Double>>): Int? {
        if (indexedScores.isEmpty()) return null
        val first = indexedScores.first()
        val best = indexedScores.maxByOrNull { it.second } ?: return first.first
        return if (best.second > first.second * 1.08) best.first else first.first
    }

    private fun decodeThumbLuma(
        jpegBytes: ByteArray,
        index: Int,
        mirrorHorizontally: Boolean,
        targetAspectRatio: Float?
    ): ThumbFrame? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null

        val exif = runCatching { ExifInterface(ByteArrayInputStream(jpegBytes)) }.getOrNull()
        val orientation = exif?.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        ) ?: ExifInterface.ORIENTATION_NORMAL

        val longEdge = maxOf(opts.outWidth, opts.outHeight)
        var sampleSize = 1
        while (longEdge / (sampleSize * 2) >= 320) {
            sampleSize *= 2
        }
        val decOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, decOpts) ?: return null
        var upright = raw
        val matrix = Matrix()
        PhotoStampProcessor.populateExifMatrix(matrix, orientation, mirrorHorizontally)
        if (!matrix.isIdentity) {
            upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
            if (upright !== raw) raw.recycle()
        }
        if (targetAspectRatio != null && targetAspectRatio > 0f) {
            val crop = PhotoStampProcessor.computeCenterCropRect(upright.width, upright.height, targetAspectRatio)
            if (crop.width() < upright.width || crop.height() < upright.height) {
                val cropped = Bitmap.createBitmap(upright, crop.left, crop.top, crop.width(), crop.height())
                if (cropped !== upright) upright.recycle()
                upright = cropped
            }
        }

        val w = upright.width
        val h = upright.height
        val px = IntArray(w * h)
        upright.getPixels(px, 0, w, 0, 0, w, h)
        upright.recycle()

        val luma = IntArray(w * h)
        for (i in px.indices) {
            val p = px[i]
            luma[i] = (54 * ((p ushr 16) and 0xFF) + 183 * ((p ushr 8) and 0xFF) + 19 * (p and 0xFF)) ushr 8
        }
        val score = computeLumaGradientScore(luma, w, h)
        return ThumbFrame(index = index, width = w, height = h, luma = luma, sharpnessScore = score)
    }

    private fun computeArrayGradientScore(pixels: IntArray, w: Int, h: Int): Double {
        if (w < 4 || h < 4) return 0.0
        val luma = IntArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            luma[i] = (54 * ((p ushr 16) and 0xFF) + 183 * ((p ushr 8) and 0xFF) + 19 * (p and 0xFF)) ushr 8
        }
        return computeLumaGradientScore(luma, w, h)
    }

    private fun computeLumaGradientScore(luma: IntArray, w: Int, h: Int): Double {
        if (w < 8 || h < 8) return 0.0
        val x0 = (w / 6).coerceAtLeast(1)
        val x1 = ((w * 5) / 6).coerceAtMost(w - 3)
        val y0 = (h / 6).coerceAtLeast(1)
        val y1 = ((h * 5) / 6).coerceAtMost(h - 3)
        var sum = 0L
        var cnt = 0L
        // 2x1 local-mean structural gradient: ignores single-pixel sensor noise while measuring true focus crispness
        for (y in y0 until y1 step 2) {
            val off = y * w
            for (x in x0 until x1 step 2) {
                val c2 = luma[off + x] + luma[off + x + 1] + luma[off + w + x] + luma[off + w + x + 1]
                val r2 = luma[off + x + 2] + luma[off + x + 3.coerceAtMost(w - 1 - x)] +
                    luma[off + w + x + 2] + luma[off + w + x + 3.coerceAtMost(w - 1 - x)]
                sum += abs(r2 - c2)
                cnt++
            }
        }
        return if (cnt > 0L) sum.toDouble() / (cnt * 4.0) else 0.0
    }

    private fun estimateCoarseShift(
        ref: ThumbFrame,
        alt: ThumbFrame,
        fullWidth: Int,
        fullHeight: Int
    ): Pair<Int, Int> {
        val tw = ref.width
        val th = ref.height
        val searchR = 14
        val roiX0 = (tw / 5).coerceAtLeast(searchR)
        val roiX1 = ((tw * 4) / 5).coerceAtMost(tw - searchR - 1)
        val roiY0 = (th / 5).coerceAtLeast(searchR)
        val roiY1 = ((th * 4) / 5).coerceAtMost(th - searchR - 1)
        if (roiX1 <= roiX0 || roiY1 <= roiY0) return 0 to 0

        var bestDx = 0
        var bestDy = 0
        var bestSad = Long.MAX_VALUE

        for (dy in -searchR..searchR step 2) {
            for (dx in -searchR..searchR step 2) {
                val sad = evalThumbSad(ref.luma, alt.luma, tw, roiX0, roiX1, roiY0, roiY1, dx, dy, step = 2)
                if (sad < bestSad) {
                    bestSad = sad
                    bestDx = dx
                    bestDy = dy
                }
            }
        }

        val rDx = bestDx
        val rDy = bestDy
        for (dy in (rDy - 1)..(rDy + 1)) {
            for (dx in (rDx - 1)..(rDx + 1)) {
                val sad = evalThumbSad(ref.luma, alt.luma, tw, roiX0, roiX1, roiY0, roiY1, dx, dy, step = 1)
                if (sad < bestSad) {
                    bestSad = sad
                    bestDx = dx
                    bestDy = dy
                }
            }
        }

        val scaleX = fullWidth.toFloat() / tw.coerceAtLeast(1)
        val scaleY = fullHeight.toFloat() / th.coerceAtLeast(1)
        return (bestDx * scaleX).roundToInt() to (bestDy * scaleY).roundToInt()
    }

    private fun estimateArrayCoarseShift(ref: IntArray, alt: IntArray, w: Int, h: Int): Pair<Int, Int> {
        val searchR = min(8, min(w, h) / 6).coerceAtLeast(1)
        val roiX0 = searchR
        val roiX1 = w - searchR - 1
        val roiY0 = searchR
        val roiY1 = h - searchR - 1
        var bestDx = 0
        var bestDy = 0
        var bestSad = Long.MAX_VALUE
        for (dy in -searchR..searchR) {
            for (dx in -searchR..searchR) {
                var sad = 0L
                val xStart = roiX0
                val yStart = roiY0
                for (y in yStart..roiY1 step 3) {
                    val rOff = y * w
                    val aOff = (y + dy) * w + dx
                    for (x in xStart..roiX1 step 3) {
                        val rp = ref[rOff + x]
                        val ap = alt[aOff + x]
                        val rl = ((rp ushr 16 and 0xFF) * 54 + (rp ushr 8 and 0xFF) * 183 + (rp and 0xFF) * 19) ushr 8
                        val al = ((ap ushr 16 and 0xFF) * 54 + (ap ushr 8 and 0xFF) * 183 + (ap and 0xFF) * 19) ushr 8
                        sad += abs(al - rl)
                    }
                }
                if (sad < bestSad) {
                    bestSad = sad
                    bestDx = dx
                    bestDy = dy
                }
            }
        }
        return bestDx to bestDy
    }

    private fun evalThumbSad(
        ref: IntArray,
        alt: IntArray,
        w: Int,
        x0: Int,
        x1: Int,
        y0: Int,
        y1: Int,
        dx: Int,
        dy: Int,
        step: Int
    ): Long {
        var sad = 0L
        for (y in y0..y1 step step) {
            val rOff = y * w
            val aOff = (y + dy) * w + dx
            for (x in x0..x1 step step) {
                sad += abs(alt[aOff + x] - ref[rOff + x])
            }
        }
        return sad
    }

    private fun refineSubPixelShift(
        refPixels: IntArray,
        width: Int,
        height: Int,
        coarseDx: Int,
        coarseDy: Int,
        sampleAltRect: (rx: Int, ry: Int, rw: Int, rh: Int, dst: IntArray) -> Unit
    ): SubPixelShift {
        val patchSize = min(48, min(width, height) / 3).coerceAtLeast(12)
        val searchR = min(8, min(width, height) / 6).coerceAtLeast(2)
        val pad = searchR + 2
        val margin = pad + max(abs(coarseDx), abs(coarseDy)) + 2
        if (width < patchSize + margin * 2 || height < patchSize + margin * 2) {
            return SubPixelShift(coarseDx.toFloat(), coarseDy.toFloat())
        }

        val anchors = arrayOf(
            ((width - patchSize) / 2) to ((height - patchSize) / 2),
            (width / 3 - patchSize / 2) to (height / 3 - patchSize / 2),
            ((width * 2) / 3 - patchSize / 2) to (height / 3 - patchSize / 2),
            (width / 3 - patchSize / 2) to ((height * 2) / 3 - patchSize / 2),
            ((width * 2) / 3 - patchSize / 2) to ((height * 2) / 3 - patchSize / 2)
        ).filter { (px, py) ->
            px >= margin && py >= margin &&
                px + patchSize + margin < width &&
                py + patchSize + margin < height
        }
        if (anchors.isEmpty()) return SubPixelShift(coarseDx.toFloat(), coarseDy.toFloat())

        val boxW = patchSize + pad * 2
        val boxH = patchSize + pad * 2
        val altBoxes = anchors.map { (px, py) ->
            val buf = IntArray(boxW * boxH)
            val readX = (px + coarseDx - pad).coerceIn(0, width - boxW)
            val readY = (py + coarseDy - pad).coerceIn(0, height - boxH)
            sampleAltRect(readX, readY, boxW, boxH, buf)
            Triple(px, py, buf to (readX to readY))
        }

        fun evalFullSad(dx: Int, dy: Int): Long {
            var sad = 0L
            for ((px, py, boxInfo) in altBoxes) {
                val (buf, readXY) = boxInfo
                val (readX, readY) = readXY
                val baseX = (px + dx) - readX
                val baseY = (py + dy) - readY
                if (baseX < 0 || baseY < 0 || baseX + patchSize > boxW || baseY + patchSize > boxH) {
                    return Long.MAX_VALUE / 4
                }
                for (oy in 0 until patchSize step 3) {
                    val rRow = (py + oy) * width + px
                    val aRow = (baseY + oy) * boxW + baseX
                    for (ox in 0 until patchSize step 3) {
                        val rp = refPixels[rRow + ox]
                        val ap = buf[aRow + ox]
                        val rl = ((rp ushr 16 and 0xFF) * 54 + (rp ushr 8 and 0xFF) * 183 + (rp and 0xFF) * 19) ushr 8
                        val al = ((ap ushr 16 and 0xFF) * 54 + (ap ushr 8 and 0xFF) * 183 + (ap and 0xFF) * 19) ushr 8
                        sad += abs(al - rl)
                    }
                }
            }
            return sad
        }

        var bestDx = coarseDx
        var bestDy = coarseDy
        var bestSad = Long.MAX_VALUE
        for (ddy in -searchR..searchR step 2) {
            for (ddx in -searchR..searchR step 2) {
                val s = evalFullSad(coarseDx + ddx, coarseDy + ddy)
                if (s < bestSad) {
                    bestSad = s
                    bestDx = coarseDx + ddx
                    bestDy = coarseDy + ddy
                }
            }
        }

        val cDx = bestDx
        val cDy = bestDy
        for (dy in (cDy - 1)..(cDy + 1)) {
            for (dx in (cDx - 1)..(cDx + 1)) {
                val s = evalFullSad(dx, dy)
                if (s < bestSad) {
                    bestSad = s
                    bestDx = dx
                    bestDy = dy
                }
            }
        }

        // Parabolic 3-point sub-pixel refinement
        val maxValidSad = Long.MAX_VALUE / 8
        val sLeft = evalFullSad(bestDx - 1, bestDy)
        val sRight = evalFullSad(bestDx + 1, bestDy)
        val denomX = 2.0 * (sLeft - 2.0 * bestSad + sRight)
        val subX = if (sLeft < maxValidSad && sRight < maxValidSad && denomX > 1.0) {
            ((sLeft - sRight) / denomX).toFloat().coerceIn(-0.49f, 0.49f)
        } else {
            0f
        }

        val sUp = evalFullSad(bestDx, bestDy - 1)
        val sDown = evalFullSad(bestDx, bestDy + 1)
        val denomY = 2.0 * (sUp - 2.0 * bestSad + sDown)
        val subY = if (sUp < maxValidSad && sDown < maxValidSad && denomY > 1.0) {
            ((sUp - sDown) / denomY).toFloat().coerceIn(-0.49f, 0.49f)
        } else {
            0f
        }

        return SubPixelShift(bestDx + subX, bestDy + subY)
    }
}
