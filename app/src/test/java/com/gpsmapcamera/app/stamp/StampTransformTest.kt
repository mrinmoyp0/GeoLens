package com.gpsmapcamera.app.stamp

import android.graphics.Matrix
import android.graphics.Rect
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StampTransformTest {

    @Test
    fun `outputSize swaps dimensions on 90 and 270 degree rotations`() {
        val crop = Rect(120, 40, 1800, 1040) // 1680 x 1000
        assertThat(StampTransform.outputSize(crop, 0).width).isEqualTo(1680)
        assertThat(StampTransform.outputSize(crop, 0).height).isEqualTo(1000)
        assertThat(StampTransform.outputSize(crop, 180).width).isEqualTo(1680)
        assertThat(StampTransform.outputSize(crop, 90).width).isEqualTo(1000)
        assertThat(StampTransform.outputSize(crop, 90).height).isEqualTo(1680)
        assertThat(StampTransform.outputSize(crop, 270).width).isEqualTo(1000)
        assertThat(StampTransform.outputSize(crop, 270).height).isEqualTo(1680)
    }

    @Test
    fun `upright bottom points round-trip accurately across all rotations and mirroring`() {
        val crop = Rect(100, 50, 1820, 1030) // 1720 x 980 off-center crop

        for (rotation in listOf(0, 90, 180, 270)) {
            for (mirroring in listOf(false, true)) {
                val outSize = StampTransform.outputSize(crop, rotation)
                // Bottom-left and bottom-right points of our bottom GPS stamp card
                val testPoints = listOf(
                    40f to (outSize.height - 30f),
                    (outSize.width - 40f) to (outSize.height - 30f),
                    (outSize.width / 2f) to (outSize.height - 120f)
                )

                // Forward pipeline transform applied by CameraX SurfaceProcessor output:
                // 1) translate buffer crop center to origin, 2) rotate +rotation CW,
                // 3) optional horizontal mirror, 4) translate to output frame center
                val forward = Matrix().apply {
                    postTranslate(-crop.exactCenterX(), -crop.exactCenterY())
                    postRotate(rotation.toFloat())
                    if (mirroring) postScale(-1f, 1f)
                    postTranslate(outSize.width / 2f, outSize.height / 2f)
                }

                for ((ox, oy) in testPoints) {
                    val (bx, by) = StampTransform.mapUprightPointToBuffer(ox, oy, crop, rotation, mirroring)
                    // Mapped buffer point must lie strictly inside cropRect
                    assertThat(bx).isAtLeast(crop.left.toFloat() - 0.1f)
                    assertThat(bx).isAtMost(crop.right.toFloat() + 0.1f)
                    assertThat(by).isAtLeast(crop.top.toFloat() - 0.1f)
                    assertThat(by).isAtMost(crop.bottom.toFloat() + 0.1f)

                    // Forward pipeline transform must return the exact upright output point
                    val outPts = floatArrayOf(bx, by)
                    forward.mapPoints(outPts)
                    assertThat(outPts[0]).isWithin(0.05f).of(ox)
                    assertThat(outPts[1]).isWithin(0.05f).of(oy)
                }
            }
        }
    }
}
