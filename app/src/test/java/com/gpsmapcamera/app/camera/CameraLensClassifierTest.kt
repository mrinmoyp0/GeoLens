package com.gpsmapcamera.app.camera

import androidx.camera.core.CameraSelector
import com.google.common.truth.Truth.assertThat
import com.gpsmapcamera.app.location.CoordFormatOption
import com.gpsmapcamera.app.location.MapTypeOption
import com.gpsmapcamera.app.stamp.PhotoResolutionOption
import com.gpsmapcamera.app.stamp.StampConfig
import com.gpsmapcamera.app.stamp.VideoResolutionOption
import org.junit.Test

class CameraLensClassifierTest {

    @Test
    fun `default stamp config uses Satellite map, DMS coords, and sensible capture resolutions`() {
        val defaults = StampConfig()
        assertThat(defaults.mapType).isEqualTo(MapTypeOption.SATELLITE)
        assertThat(defaults.coordFormat).isEqualTo(CoordFormatOption.DMS)
        assertThat(defaults.photoResolution).isEqualTo(PhotoResolutionOption.MAX)
        assertThat(defaults.videoResolution).isEqualTo(VideoResolutionOption.FHD_1080P)
    }

    @Test
    fun `classifies ultra-wide primary and telephoto while omitting dedicated macro sensor`() {
        val raw = listOf(
            RawLensDescriptor(
                cameraId = "0",
                lensFacing = CameraSelector.LENS_FACING_BACK,
                focalLengthMm = 4.7f,
                sensorWidthMm = 6.4f,
                sensorHeightMm = 4.8f,
                minFocusDistanceDiopters = 5.0f,
                intrinsicZoomRatio = 1.0f,
                minZoomRatio = 1.0f,
                maxZoomRatio = 8.0f
            ),
            RawLensDescriptor(
                cameraId = "2",
                lensFacing = CameraSelector.LENS_FACING_BACK,
                focalLengthMm = 1.6f,
                sensorWidthMm = 4.0f,
                sensorHeightMm = 3.0f,
                minFocusDistanceDiopters = 4.0f,
                intrinsicZoomRatio = 0.55f,
                minZoomRatio = 1.0f,
                maxZoomRatio = 2.0f
            ),
            RawLensDescriptor(
                cameraId = "3",
                lensFacing = CameraSelector.LENS_FACING_BACK,
                focalLengthMm = 9.0f,
                sensorWidthMm = 4.0f,
                sensorHeightMm = 3.0f,
                minFocusDistanceDiopters = 2.0f,
                intrinsicZoomRatio = 2.5f,
                minZoomRatio = 1.0f,
                maxZoomRatio = 10.0f
            ),
            RawLensDescriptor(
                cameraId = "4",
                lensFacing = CameraSelector.LENS_FACING_BACK,
                focalLengthMm = 2.5f,
                sensorWidthMm = 3.2f,
                sensorHeightMm = 2.4f,
                minFocusDistanceDiopters = 25.0f,
                intrinsicZoomRatio = 1.0f,
                minZoomRatio = 1.0f,
                maxZoomRatio = 2.0f
            )
        )

        val lenses = CameraLensClassifier.classifyBackLenses(raw)
        assertThat(lenses.map { it.role }).containsExactly(
            LensRole.ULTRA_WIDE,
            LensRole.PRIMARY,
            LensRole.TELEPHOTO
        ).inOrder()

        val uw = lenses.first { it.role == LensRole.ULTRA_WIDE }
        assertThat(uw.isVirtualZoomStop).isFalse()
        assertThat(uw.cameraId).isEqualTo("2")

        val tele = lenses.first { it.role == LensRole.TELEPHOTO }
        assertThat(tele.nominalZoom).isWithin(0.05f).of(2.5f)
        assertThat(tele.cameraId).isEqualTo("3")
    }

    @Test
    fun `zoom out and zoom in automatically switch discrete cameras with hysteresis`() {
        val raw = listOf(
            RawLensDescriptor(
                cameraId = "0",
                lensFacing = CameraSelector.LENS_FACING_BACK,
                focalLengthMm = 4.7f,
                sensorWidthMm = 6.4f,
                sensorHeightMm = 4.8f,
                minFocusDistanceDiopters = 5.0f,
                intrinsicZoomRatio = 1.0f,
                minZoomRatio = 1.0f,
                maxZoomRatio = 8.0f
            ),
            RawLensDescriptor(
                cameraId = "2",
                lensFacing = CameraSelector.LENS_FACING_BACK,
                focalLengthMm = 1.6f,
                sensorWidthMm = 4.0f,
                sensorHeightMm = 3.0f,
                minFocusDistanceDiopters = 4.0f,
                intrinsicZoomRatio = 0.6f,
                minZoomRatio = 1.0f,
                maxZoomRatio = 2.0f
            ),
            RawLensDescriptor(
                cameraId = "3",
                lensFacing = CameraSelector.LENS_FACING_BACK,
                focalLengthMm = 9.0f,
                sensorWidthMm = 4.0f,
                sensorHeightMm = 3.0f,
                minFocusDistanceDiopters = 2.0f,
                intrinsicZoomRatio = 3.0f,
                minZoomRatio = 1.0f,
                maxZoomRatio = 10.0f
            )
        )
        val lenses = CameraLensClassifier.classifyBackLenses(raw)
        val primary = lenses.first { it.role == LensRole.PRIMARY }
        val uw = lenses.first { it.role == LensRole.ULTRA_WIDE }
        val tele = lenses.first { it.role == LensRole.TELEPHOTO }

        val toUw = CameraLensClassifier.planForZoom(0.7f, primary, lenses)
        assertThat(toUw.targetLens.id).isEqualTo(uw.id)
        assertThat(toUw.requiresRebind).isTrue()

        val toTele = CameraLensClassifier.planForZoom(4.5f, primary, lenses)
        assertThat(toTele.targetLens.id).isEqualTo(tele.id)
        assertThat(toTele.requiresRebind).isTrue()
        assertThat(toTele.hardwareZoomRatio).isWithin(0.05f).of(1.5f)

        val stayTele = CameraLensClassifier.planForZoom(2.8f, tele, lenses)
        assertThat(stayTele.targetLens.id).isEqualTo(tele.id)
        assertThat(stayTele.requiresRebind).isFalse()

        val backToPrimary = CameraLensClassifier.planForZoom(2.2f, tele, lenses)
        assertThat(backToPrimary.targetLens.id).isEqualTo(primary.id)
        assertThat(backToPrimary.requiresRebind).isTrue()
        assertThat(backToPrimary.hardwareZoomRatio).isWithin(0.05f).of(2.2f)
    }

    @Test
    fun `logarithmic zoom scale round-trips evenly across wide and telephoto range`() {
        val minZ = 0.6f
        val maxZ = 10.0f
        for (z in listOf(0.6f, 1.0f, 2.5f, 5.0f, 10.0f)) {
            val frac = ZoomScaleMath.zoomToFraction(z, minZ, maxZ)
            val roundTrip = ZoomScaleMath.fractionToZoom(frac, minZ, maxZ)
            assertThat(roundTrip).isWithin(0.01f).of(z)
        }
        assertThat(ZoomScaleMath.zoomToFraction(0.6f, minZ, maxZ)).isWithin(0.001f).of(0f)
        assertThat(ZoomScaleMath.zoomToFraction(10.0f, minZ, maxZ)).isWithin(0.001f).of(1f)
    }

    @Test
    fun `logical multi-camera 3x physical telephoto snaps to 3x and triggers explicit switch`() {
        val raw = listOf(
            RawLensDescriptor(
                cameraId = "0",
                physicalCameraId = null,
                lensFacing = CameraSelector.LENS_FACING_BACK,
                focalLengthMm = 4.7f,
                sensorWidthMm = 6.4f,
                sensorHeightMm = 4.8f,
                intrinsicZoomRatio = 1.0f,
                minZoomRatio = 0.7f,
                maxZoomRatio = 15.0f,
                isLogicalMultiCamera = true
            ),
            RawLensDescriptor(
                cameraId = "0",
                physicalCameraId = "2",
                lensFacing = CameraSelector.LENS_FACING_BACK,
                focalLengthMm = 1.6f,
                sensorWidthMm = 4.0f,
                sensorHeightMm = 3.0f,
                intrinsicZoomRatio = 0.7f,
                minZoomRatio = 1.0f,
                maxZoomRatio = 15.0f
            ),
            // Real 3x optical telephoto sensors often report ~2.7x uncropped FOV ratio
            RawLensDescriptor(
                cameraId = "0",
                physicalCameraId = "3",
                lensFacing = CameraSelector.LENS_FACING_BACK,
                focalLengthMm = 11.5f,
                sensorWidthMm = 4.8f,
                sensorHeightMm = 3.6f,
                intrinsicZoomRatio = 2.74f,
                minZoomRatio = 1.0f,
                maxZoomRatio = 15.0f
            )
        )

        val lenses = CameraLensClassifier.classifyBackLenses(raw)
        val primary = lenses.first { it.role == LensRole.PRIMARY }
        val tele = lenses.first { it.role == LensRole.TELEPHOTO }

        assertThat(tele.nominalZoom).isEqualTo(3.0f)
        assertThat(tele.shortLabel).isEqualTo("3x")
        assertThat(tele.physicalCameraId).isEqualTo("3")
        assertThat(tele.isVirtualZoomStop).isFalse()

        val plan = CameraLensClassifier.planForZoom(3.2f, primary, lenses)
        assertThat(plan.targetLens.id).isEqualTo(tele.id)
        assertThat(plan.requiresRebind).isTrue()
        assertThat(plan.hardwareZoomRatio).isWithin(0.05f).of(3.2f / 3.0f)
    }

    @Test
    fun `standalone telephoto camera id wins over physical sub-camera duplicate`() {
        val raw = listOf(
            RawLensDescriptor(
                cameraId = "0",
                physicalCameraId = null,
                lensFacing = CameraSelector.LENS_FACING_BACK,
                focalLengthMm = 4.7f,
                sensorWidthMm = 6.4f,
                sensorHeightMm = 4.8f,
                intrinsicZoomRatio = 1.0f,
                minZoomRatio = 0.6f,
                maxZoomRatio = 10.0f,
                isLogicalMultiCamera = true
            ),
            RawLensDescriptor(
                cameraId = "0",
                physicalCameraId = "3",
                lensFacing = CameraSelector.LENS_FACING_BACK,
                focalLengthMm = 12.0f,
                sensorWidthMm = 4.0f,
                sensorHeightMm = 3.0f,
                intrinsicZoomRatio = 3.0f,
                minZoomRatio = 1.0f,
                maxZoomRatio = 10.0f
            ),
            RawLensDescriptor(
                cameraId = "3",
                physicalCameraId = null,
                lensFacing = CameraSelector.LENS_FACING_BACK,
                focalLengthMm = 12.0f,
                sensorWidthMm = 4.0f,
                sensorHeightMm = 3.0f,
                intrinsicZoomRatio = 3.0f,
                minZoomRatio = 1.0f,
                maxZoomRatio = 5.0f
            )
        )

        val lenses = CameraLensClassifier.classifyBackLenses(raw)
        val tele = lenses.first { it.role == LensRole.TELEPHOTO }

        assertThat(tele.cameraId).isEqualTo("3")
        assertThat(tele.physicalCameraId).isNull()
        assertThat(tele.isVirtualZoomStop).isFalse()
    }
}
