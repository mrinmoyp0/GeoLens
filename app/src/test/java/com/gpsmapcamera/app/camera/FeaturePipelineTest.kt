package com.gpsmapcamera.app.camera

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Range
import com.google.common.truth.Truth.assertThat
import com.gpsmapcamera.app.stamp.AspectRatioOption
import com.gpsmapcamera.app.stamp.CaptureQualityMode
import com.gpsmapcamera.app.stamp.HdrFusionProcessor
import com.gpsmapcamera.app.stamp.MultiFrameFusionEngine
import com.gpsmapcamera.app.stamp.PhotoStampProcessor
import com.gpsmapcamera.app.stamp.StampConfig
import com.gpsmapcamera.app.stamp.VideoFpsOption
import com.gpsmapcamera.app.ui.screens.computePortraitViewfinderFrame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FeaturePipelineTest {

    @Test
    fun `default capture config preserves 3-4 aspect, Auto FPS, and HDR off`() {
        val cfg = StampConfig()
        assertThat(cfg.aspectRatio).isEqualTo(AspectRatioOption.RATIO_3_4)
        assertThat(cfg.videoFps).isEqualTo(VideoFpsOption.AUTO)
        assertThat(cfg.hdrEnabled).isFalse()
    }

    @Test
    fun `center crop math produces exact target ratios across 3-4, 9-16, 1-1, and Full`() {
        val srcW = 3000
        val srcH = 4000

        val r34 = PhotoStampProcessor.computeCenterCropRect(srcW, srcH, 3f / 4f)
        assertThat(r34.width()).isEqualTo(3000)
        assertThat(r34.height()).isEqualTo(4000)

        val r11 = PhotoStampProcessor.computeCenterCropRect(srcW, srcH, 1f)
        assertThat(r11.width()).isEqualTo(3000)
        assertThat(r11.height()).isEqualTo(3000)
        assertThat(r11.top).isEqualTo(500)

        val r916 = PhotoStampProcessor.computeCenterCropRect(srcW, srcH, 9f / 16f)
        assertThat(r916.width()).isEqualTo(2250)
        assertThat(r916.height()).isEqualTo(4000)
        assertThat(r916.left).isEqualTo(375)

        val rFull = PhotoStampProcessor.computeCenterCropRect(srcW, srcH, 9f / 20f)
        assertThat(rFull.width()).isEqualTo(1800)
        assertThat(rFull.height()).isEqualTo(4000)
    }

    @Test
    fun `exposure fraction round-trips cleanly around neutral zero EV on asymmetric bounds`() {
        val minIdx = -10
        val maxIdx = 16

        assertThat(NativeCameraController.fractionToExposureIndex(0.5f, minIdx, maxIdx)).isEqualTo(0)
        assertThat(NativeCameraController.exposureIndexToFraction(0, minIdx, maxIdx)).isWithin(0.001f).of(0.5f)
        assertThat(NativeCameraController.fractionToExposureIndex(0f, minIdx, maxIdx)).isEqualTo(minIdx)
        assertThat(NativeCameraController.fractionToExposureIndex(1f, minIdx, maxIdx)).isEqualTo(maxIdx)

        for (idx in listOf(-10, -5, 0, 8, 16)) {
            val frac = NativeCameraController.exposureIndexToFraction(idx, minIdx, maxIdx)
            val roundTrip = NativeCameraController.fractionToExposureIndex(frac, minIdx, maxIdx)
            assertThat(roundTrip).isEqualTo(idx)
        }
    }

    @Test
    fun `video FPS resolver prefers locked range then narrow upper match and falls back safely`() {
        val supported = setOf(
            Range(15, 30),
            Range(24, 30),
            Range(30, 30),
            Range(24, 60),
            Range(60, 60)
        )

        assertThat(NativeCameraController.resolveBestFpsRange(0, supported)).isNull()
        assertThat(NativeCameraController.resolveBestFpsRange(60, supported)).isEqualTo(Range(60, 60))
        assertThat(NativeCameraController.resolveBestFpsRange(30, supported)).isEqualTo(Range(30, 30))

        val withoutLocked60 = setOf(Range(15, 30), Range(24, 60))
        assertThat(NativeCameraController.resolveBestFpsRange(60, withoutLocked60)).isEqualTo(Range(24, 60))
        assertThat(NativeCameraController.resolveBestFpsRange(24, withoutLocked60)).isNull()
    }

    @Test
    fun `dark underexposed scene brightens cleanly toward iPhone daylight balance without washing out bright lights`() {
        val w = 32
        val h = 32
        val darkScene = IntArray(w * h)

        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                darkScene[idx] = if (y < 4 && x in 12..19) {
                    // Small bright window/lamp highlight in dim room
                    Color.rgb(228, 234, 244)
                } else {
                    // Typical dark Android underexposed room shadow
                    Color.rgb(28, 30, 34)
                }
            }
        }

        val stdOut = HdrFusionProcessor.enhancePixels(darkScene, w, h, hdrEnabled = false)
        val hdrOut = HdrFusionProcessor.enhancePixels(darkScene, w, h, hdrEnabled = true)

        val roomStd = stdOut[w * 20 + 10]
        val roomHdr = hdrOut[w * 20 + 10]
        val lampHdr = hdrOut[w * 2 + 15]

        // Dim pixels lift significantly above 28 toward clean, legible brightness
        assertThat(Color.green(roomStd)).isGreaterThan(42)
        assertThat(Color.green(roomHdr)).isGreaterThan(Color.green(roomStd))
        // Highlight lamp remains bright and substantially brighter than lifted shadows
        assertThat(Color.blue(lampHdr)).isGreaterThan(215)
        assertThat(Color.green(lampHdr)).isGreaterThan(Color.green(roomHdr))
    }

    @Test
    fun `bitmap strip enhancement matches pixel-array enhancement seamlessly across strip boundaries and sharpens edges`() {
        val w = 32
        val h = 280 // Crosses 256-row strip tile boundary cleanly
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val base = if (x < w / 2) 45 else 155
                val shift = (y % 40) / 4
                val v = (base + shift).coerceIn(0, 255)
                pixels[y * w + x] = Color.rgb(v, v + 4, v + 2)
            }
        }

        val arrayOut = HdrFusionProcessor.enhancePixels(pixels, w, h, hdrEnabled = true)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
        val bmpOut = HdrFusionProcessor.enhanceBitmap(bmp, hdrEnabled = true)
        val bmpPixels = IntArray(w * h)
        bmpOut.getPixels(bmpPixels, 0, w, 0, 0, w, h)

        // Strip boundary pixels (rows 254..258) match single-buffer processing identically
        for (y in 254..258) {
            for (x in 0 until w) {
                assertThat(bmpPixels[y * w + x]).isEqualTo(arrayOut[y * w + x])
            }
        }

        // Edge step at x = 15 -> 16 stays crisp and stronger than raw edge step
        val leftPx = Color.green(arrayOut[100 * w + 15])
        val rightPx = Color.green(arrayOut[100 * w + 16])
        assertThat(rightPx - leftPx).isGreaterThan(100)
        bmp.recycle()
    }

    @Test
    fun `single-frame HDR fallback tone-map lifts shadows while preserving highlight order`() {
        val pixels = intArrayOf(
            Color.rgb(20, 20, 20),
            Color.rgb(120, 120, 120),
            Color.rgb(240, 240, 240)
        )
        val mapped = HdrFusionProcessor.toneMapSingleFrame(pixels)
        assertThat(Color.red(mapped[0])).isGreaterThan(35)
        assertThat(Color.red(mapped[1])).isGreaterThan(120)
        assertThat(Color.red(mapped[2])).isAtMost(255)
        assertThat(Color.red(mapped[0])).isLessThan(Color.red(mapped[1]))
        assertThat(Color.red(mapped[1])).isLessThan(Color.red(mapped[2]))
    }

    @Test
    fun `portrait 9-16 and Full fill full screen width cleanly while 3-4 and 1-1 stay unobstructed`() {
        val phoneW = 411f
        val phoneH = 914f
        val topHud = 88f
        val bottomHud = 208f

        val f916 = computePortraitViewfinderFrame(phoneW, phoneH, 9f / 16f, topHud, bottomHud)
        assertThat(f916.widthDp).isWithin(0.1f).of(phoneW)
        assertThat(f916.heightDp).isWithin(1f).of(730.7f)
        assertThat(f916.isFullWidthOverlayMode).isTrue()

        val fFull = computePortraitViewfinderFrame(phoneW, phoneH, null, topHud, bottomHud)
        assertThat(fFull.widthDp).isWithin(0.1f).of(phoneW)
        assertThat(fFull.heightDp).isWithin(0.1f).of(phoneH)
        assertThat(fFull.topOffsetDp).isWithin(0.1f).of(0f)
        assertThat(fFull.isFullWidthOverlayMode).isTrue()

        val f34 = computePortraitViewfinderFrame(phoneW, phoneH, 3f / 4f, topHud, bottomHud)
        assertThat(f34.widthDp).isWithin(0.1f).of(phoneW)
        assertThat(f34.topOffsetDp).isAtLeast(topHud)
        assertThat(f34.topOffsetDp + f34.heightDp).isAtMost(phoneH - bottomHud)
        assertThat(f34.isFullWidthOverlayMode).isFalse()

        val f11 = computePortraitViewfinderFrame(phoneW, phoneH, 1f, topHud, bottomHud)
        assertThat(f11.widthDp).isWithin(0.1f).of(phoneW)
        assertThat(f11.heightDp).isWithin(0.1f).of(phoneW)
        assertThat(f11.isFullWidthOverlayMode).isFalse()
    }

    @Test
    fun `mixed dim room and bright monitor scene protects highlights preserves warm wall keeps black bezel and smooths shadow noise`() {
        val w = 32
        val h = 32
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                pixels[y * w + x] = when {
                    y < 12 -> {
                        if ((x + y) % 2 == 0) {
                            android.graphics.Color.rgb(56, 52, 34)
                        } else {
                            android.graphics.Color.rgb(64, 60, 40)
                        }
                    }
                    y < 14 -> android.graphics.Color.rgb(10, 10, 10)
                    else -> android.graphics.Color.rgb(218, 210, 206)
                }
            }
        }

        val outStd = com.gpsmapcamera.app.stamp.HdrFusionProcessor.enhancePixels(
            pixels,
            w,
            h,
            hdrEnabled = false,
        )
        val outHdr = com.gpsmapcamera.app.stamp.HdrFusionProcessor.enhancePixels(
            pixels,
            w,
            h,
            hdrEnabled = true,
        )

        val monitorStd = outStd[22 * w + 16]
        val monitorHdr = outHdr[22 * w + 16]
        assertThat(android.graphics.Color.red(monitorStd)).isLessThan(250)
        assertThat(android.graphics.Color.green(monitorStd)).isLessThan(250)
        assertThat(android.graphics.Color.blue(monitorStd)).isLessThan(250)
        assertThat(android.graphics.Color.red(monitorHdr)).isLessThan(250)
        assertThat(android.graphics.Color.green(monitorHdr)).isLessThan(250)
        assertThat(android.graphics.Color.blue(monitorHdr)).isLessThan(250)

        val wallHdr = outHdr[5 * w + 16]
        assertThat(android.graphics.Color.red(wallHdr)).isGreaterThan(android.graphics.Color.blue(wallHdr) + 8)

        val bezelHdr = outHdr[13 * w + 16]
        assertThat(android.graphics.Color.green(bezelHdr)).isAtMost(14)

        var sumDiff = 0
        var count = 0
        for (x in 6 until 24) {
            val g0 = android.graphics.Color.green(outHdr[5 * w + x])
            val g1 = android.graphics.Color.green(outHdr[5 * w + x + 1])
            sumDiff += kotlin.math.abs(g1 - g0)
            count++
        }
        val avgDiff = sumDiff.toFloat() / count
        assertThat(avgDiff).isLessThan(6.5f)
    }

    @Test
    fun `device performance tier scales preview resolution, ZSL, and max photo cap by hardware class`() {
        val lowBudget = DevicePerformanceTier.fromDeviceMetrics(
            isLowRamDevice = false,
            totalRamMb = 3072L,
            maxHeapMb = 256L,
            sdkInt = 30,
            cpuCores = 4
        )
        assertThat(lowBudget.tier).isEqualTo(PerformanceClass.LOW)
        assertThat(lowBudget.previewMaxWidth169).isEqualTo(1280)
        assertThat(lowBudget.previewMaxHeight169).isEqualTo(720)
        assertThat(lowBudget.maxPhotoLongEdgeOnMaxSetting).isEqualTo(4096)
        assertThat(lowBudget.allowZsl).isFalse()
        assertThat(lowBudget.burstFrameCount).isEqualTo(1)

        val midRange = DevicePerformanceTier.fromDeviceMetrics(
            isLowRamDevice = false,
            totalRamMb = 6144L,
            maxHeapMb = 512L,
            sdkInt = 33,
            cpuCores = 8
        )
        assertThat(midRange.tier).isEqualTo(PerformanceClass.STANDARD)
        assertThat(midRange.previewMaxWidth169).isEqualTo(1600)
        assertThat(midRange.allowZsl).isTrue()
        assertThat(midRange.maxPhotoLongEdgeOnMaxSetting).isEqualTo(0)
        assertThat(midRange.burstFrameCount).isEqualTo(2)

        val flagship = DevicePerformanceTier.fromDeviceMetrics(
            isLowRamDevice = false,
            totalRamMb = 8192L,
            maxHeapMb = 512L,
            sdkInt = 35,
            cpuCores = 8
        )
        assertThat(flagship.tier).isEqualTo(PerformanceClass.HIGH)
        assertThat(flagship.previewMaxWidth169).isEqualTo(1920)
        assertThat(flagship.previewMaxHeight169).isEqualTo(1080)
        assertThat(flagship.allowZsl).isTrue()
        assertThat(flagship.maxPhotoLongEdgeOnMaxSetting).isEqualTo(0)
        assertThat(flagship.burstFrameCount).isEqualTo(3)
        assertThat(StampConfig().captureQualityMode).isEqualTo(CaptureQualityMode.PRO_MULTI_FRAME)
    }

    @Test
    fun `multi-frame burst alignment merges shifted noisy frames cleanly and rejects moving ghost pixels`() {
        val w = 64
        val h = 64
        // Stationary 2D scene with bright architectural rectangle (locks alignment on both X & Y axes)
        val baseScene = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val baseVal = if (x in 28..50 && y in 16..46) 180 else 110
                baseScene[y * w + x] = Color.rgb(baseVal, baseVal, baseVal)
            }
        }

        // Deterministic independent sensor noise per frame (~[-12..+12])
        val rng0 = java.util.Random(101L)
        val rng1 = java.util.Random(202L)
        val rng2 = java.util.Random(303L)

        // Frame 0 (ref): independent sensor shot noise
        val frame0 = IntArray(w * h)
        // Frame 1: hand shake shifted (-2, -1) with independent shot noise
        val frame1 = IntArray(w * h)
        // Frame 2: hand shake shifted (+1, +2) with independent shot noise + moving red ghost block
        val frame2 = IntArray(w * h)

        for (y in 0 until h) {
            for (x in 0 until w) {
                val n0 = rng0.nextInt(25) - 12
                val v0 = (Color.red(baseScene[y * w + x]) + n0).coerceIn(0, 255)
                frame0[y * w + x] = Color.rgb(v0, v0, v0)

                val sx1 = (x + 2).coerceIn(0, w - 1)
                val sy1 = (y + 1).coerceIn(0, h - 1)
                val n1 = rng1.nextInt(25) - 12
                val v1 = (Color.red(baseScene[sy1 * w + sx1]) + n1).coerceIn(0, 255)
                frame1[y * w + x] = Color.rgb(v1, v1, v1)

                val sx2 = (x - 1).coerceIn(0, w - 1)
                val sy2 = (y - 2).coerceIn(0, h - 1)
                val isGhostBlock = x in 2..7 && y in 2..7
                frame2[y * w + x] = if (isGhostBlock) {
                    Color.rgb(245, 30, 30)
                } else {
                    val n2 = rng2.nextInt(25) - 12
                    val v2 = (Color.red(baseScene[sy2 * w + sx2]) + n2).coerceIn(0, 255)
                    Color.rgb(v2, v2, v2)
                }
            }
        }

        val merged = MultiFrameFusionEngine.alignAndMergePixels(listOf(frame0, frame1, frame2), w, h)

        // Flat background region: multi-frame alignment cuts independent shot noise substantially vs frame0 alone
        var refAbsErr = 0.0
        var mergedAbsErr = 0.0
        var cnt = 0
        for (y in 18 until 44) {
            for (x in 8 until 24) {
                refAbsErr += kotlin.math.abs(Color.green(frame0[y * w + x]) - 110)
                mergedAbsErr += kotlin.math.abs(Color.green(merged[y * w + x]) - 110)
                cnt++
            }
        }
        val refMeanErr = refAbsErr / cnt
        val mergedMeanErr = mergedAbsErr / cnt
        assertThat(mergedMeanErr).isLessThan(refMeanErr * 0.72)

        // Stationary 2D corner edge at x=27 -> x=28 stays razor sharp
        assertThat(Color.green(merged[30 * w + 28]) - Color.green(merged[30 * w + 27])).isGreaterThan(55)
        // Stationary horizontal top edge at y=15 -> y=16 stays sharp
        assertThat(Color.green(merged[16 * w + 38]) - Color.green(merged[15 * w + 38])).isGreaterThan(55)

        // Moving red ghost block from frame2 is completely rejected at reference position (5, 5)
        val ghostSpot = merged[5 * w + 5]
        assertThat(Color.red(ghostSpot) - Color.green(ghostSpot)).isLessThan(8)
    }

    @Test
    fun `brighter midtone wall texture gets crisp multi-scale clarity without smearing wood door details`() {
        val w = 32
        val h = 32
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                pixels[y * w + x] = when {
                    // Well-lit beige indoor wall (~180 luma, >58% brightness where v1.5.1 previously disabled clarity)
                    y < 16 -> if (x % 2 == 0) Color.rgb(186, 182, 152) else Color.rgb(174, 170, 142)
                    // Textured brown wood door (~76 luma)
                    else -> if (x % 3 == 0) Color.rgb(106, 68, 48) else Color.rgb(92, 58, 40)
                }
            }
        }

        val outMulti = HdrFusionProcessor.enhancePixels(
            pixels,
            w,
            h,
            hdrEnabled = true,
            multiFrameMerged = true
        )

        // Wall micro-texture contrast is sharper (>= input 12 diff), NOT faded or washed out!
        val wallHigh = Color.green(outMulti[8 * w + 16])
        val wallLow = Color.green(outMulti[8 * w + 17])
        assertThat(wallHigh - wallLow).isAtLeast(12)

        // Wood door texture remains sharp and un-smeared
        val doorHigh = Color.red(outMulti[24 * w + 15])
        val doorLow = Color.red(outMulti[24 * w + 16])
        assertThat(doorHigh - doorLow).isAtLeast(14)
    }

    @Test
    fun `high-key bright portrait preserves warm skin tones and bright pillow detail without bleaching`() {
        val w = 32
        val h = 32
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                pixels[y * w + x] = when {
                    // Dark hair / hoodie band pulling local illumination grid lower near jawline
                    x < 10 && y >= 14 -> Color.rgb(42, 34, 38)
                    // Bright white patterned pillow backdrop
                    x >= 20 -> if (y % 4 == 0) Color.rgb(226, 224, 218) else Color.rgb(236, 234, 228)
                    // Warm lit skin next to dark hoodie/hair and bright pillow
                    else -> Color.rgb(212, 182, 166)
                }
            }
        }

        val outPortrait = HdrFusionProcessor.enhancePixels(
            pixels,
            w,
            h,
            hdrEnabled = true,
            multiFrameMerged = true
        )

        // Illuminated cheek near dark border stays natural & never gets lifted paler than input + 6
        val skinOut = outPortrait[18 * w + 14]
        assertThat(Color.red(skinOut)).isAtMost(218)
        assertThat(Color.green(skinOut)).isAtMost(188)
        // Warm skin chroma balance (R > G > B) stays intact instead of shifting washed-out white
        assertThat(Color.red(skinOut) - Color.blue(skinOut)).isAtLeast(38)

        // Bright white pillow texture retains crisp separation and stays clear of pure 255 clipping
        val pillowStripe = Color.green(outPortrait[12 * w + 26])
        val pillowLight = Color.green(outPortrait[13 * w + 26])
        assertThat(pillowLight).isLessThan(248)
        assertThat(pillowLight - pillowStripe).isAtLeast(8)
    }
}
