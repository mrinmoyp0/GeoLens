package com.gpsmapcamera.app.stamp

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import com.google.common.truth.Truth.assertThat
import com.gpsmapcamera.app.location.AddressDetails
import com.gpsmapcamera.app.location.CoordFormatOption
import com.gpsmapcamera.app.location.LocationSnapshot
import com.gpsmapcamera.app.location.StampTemplate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StampCardRendererTest {

    private val sampleSnapshot = LocationSnapshot(
        latitude = 28.613939,
        longitude = 77.209021,
        altitudeMeters = 216.4,
        accuracyMeters = 4.2f,
        speedMps = 3.5f,
        compassDegrees = 42f,
        provider = "Fused + GPS",
        satellitesUsed = 11,
        satellitesTotal = 16,
        address = AddressDetails(
            title = "New Delhi, Delhi, India",
            fullAddress = "Kartavya Path, India Gate, New Delhi, Delhi 110001",
            plusCode = "7JWVW675+HJ",
            source = "Google Geocoder"
        ),
        timestampMillis = 1_700_000_000_000L,
        isLiveFix = true
    )

    @Test
    fun `bottom stamp renders in bottom region across templates and orientations`() {
        val mapThumb = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(20, 110, 180))
        }

        for ((w, h) in listOf(1080 to 1920, 1920 to 1080)) {
            for (template in StampTemplate.entries) {
                val frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                frame.eraseColor(Color.TRANSPARENT)
                val canvas = Canvas(frame)

                val config = StampConfig(
                    template = template,
                    coordFormat = CoordFormatOption.DMS,
                    customNote = "Field Inspection"
                )
                val bounds = StampCardRenderer.drawBottomStamp(
                    canvas = canvas,
                    frameWidth = w,
                    frameHeight = h,
                    snapshot = sampleSnapshot,
                    mapBitmap = mapThumb,
                    config = config
                )

                // Must sit cleanly at the bottom of the picture/video
                assertThat(bounds.cardRect.bottom).isGreaterThan(h * 0.90f)
                assertThat(bounds.cardRect.bottom).isAtMost(h.toFloat())
                assertThat(bounds.cardRect.top).isGreaterThan(h * 0.50f)
                assertThat(bounds.cardRect.left).isGreaterThan(0f)
                assertThat(bounds.cardRect.right).isLessThan(w.toFloat())

                if (template == StampTemplate.MINIMAL_BAR) {
                    assertThat(bounds.mapRect).isNull()
                } else {
                    assertThat(bounds.mapRect).isNotNull()
                }

                // Top of frame must remain untouched (transparent), bottom card center must be painted
                assertThat(frame.getPixel(w / 2, 10)).isEqualTo(Color.TRANSPARENT)
                val cardCenterColor = frame.getPixel(
                    bounds.cardRect.centerX().toInt(),
                    bounds.cardRect.centerY().toInt()
                )
                assertThat(Color.alpha(cardCenterColor)).isGreaterThan(150)
                frame.recycle()
            }
        }
        mapThumb.recycle()
    }

    @Test
    fun `exif metadata writer round-trips exact gps coordinates and altitude`() {
        val tempFile = File.createTempFile("exif_test_", ".jpg")
        try {
            val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            FileOutputStream(tempFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            }
            bmp.recycle()

            ExifMetadataWriter.writeToJpeg(tempFile, sampleSnapshot)

            val readBack = ExifInterface(tempFile.absolutePath)
            val latLong = readBack.latLong
            assertThat(latLong).isNotNull()
            assertThat(latLong!![0]).isWithin(0.0001).of(28.613939)
            assertThat(latLong[1]).isWithin(0.0001).of(77.209021)
            assertThat(readBack.getAltitude(0.0)).isWithin(0.5).of(216.4)
            assertThat(readBack.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION))
                .contains("7JWVW675+HJ")
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `iso 6709 mp4 location parser extracts positive and negative coordinates`() {
        val pos = com.gpsmapcamera.app.media.MediaStoreRepository.parseIso6709Location("+28.6139+077.2090/")
        assertThat(pos.first).isWithin(0.0001).of(28.6139)
        assertThat(pos.second).isWithin(0.0001).of(77.2090)

        val neg = com.gpsmapcamera.app.media.MediaStoreRepository.parseIso6709Location("+37.4220-122.0841+015.00/")
        assertThat(neg.first).isWithin(0.0001).of(37.4220)
        assertThat(neg.second).isWithin(0.0001).of(-122.0841)
    }
}
