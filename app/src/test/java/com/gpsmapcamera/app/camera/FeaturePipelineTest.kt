package com.gpsmapcamera.app.camera

import android.graphics.Color
import android.util.Range
import com.google.common.truth.Truth.assertThat
import com.gpsmapcamera.app.stamp.AspectRatioOption
import com.gpsmapcamera.app.stamp.HdrFusionProcessor
import com.gpsmapcamera.app.stamp.PhotoStampProcessor
import com.gpsmapcamera.app.stamp.StampConfig
import com.gpsmapcamera.app.stamp.VideoFpsOption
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
    fun `multi-exposure HDR fusion recovers clipped highlights and lifts dark shadows`() {
        val w = 16
        val h = 16
        val base = IntArray(w * h)
        val dark = IntArray(w * h)
        val bright = IntArray(w * h)

        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                if (y < h / 2) {
                    // Upper half: blown-out bright sky in base, detailed blue-cyan sky in dark frame
                    base[idx] = Color.rgb(255, 255, 255)
                    dark[idx] = Color.rgb(120, 185, 235)
                    bright[idx] = Color.rgb(255, 255, 255)
                } else {
                    // Lower half: crushed dark shadows in base, crisp foliage detail in bright frame
                    base[idx] = Color.rgb(8, 10, 8)
                    dark[idx] = Color.rgb(0, 0, 0)
                    bright[idx] = Color.rgb(90, 145, 95)
                }
            }
        }

        val fused = HdrFusionProcessor.fusePixels(base, dark, bright, w, h)
        val skyPx = fused[w * 2 + 4]
        val shadowPx = fused[w * 12 + 4]

        // Highlight recovery: sky blue channel pulls well below pure blown-out 255 white
        assertThat(Color.red(skyPx)).isLessThan(Color.blue(skyPx))
        assertThat(Color.red(skyPx)).isLessThan(215)

        // Shadow lift: foliage pixel rises significantly above crushed near-black base
        assertThat(Color.green(shadowPx)).isGreaterThan(55)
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
}
