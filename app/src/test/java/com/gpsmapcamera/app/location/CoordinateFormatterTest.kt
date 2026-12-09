package com.gpsmapcamera.app.location

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.util.TimeZone

class CoordinateFormatterTest {

    @Test
    fun `plus code generator matches known reference coordinates`() {
        assertThat(PlusCodeGenerator.encode(37.4219999, -122.0840575)).isEqualTo("849VCWC8+Q9")
        assertThat(PlusCodeGenerator.encode(40.6892494, -74.0445004)).isEqualTo("87G7MXQ4+M5")
        assertThat(PlusCodeGenerator.encode(0.0, 0.0)).isEqualTo("6FG22222+22")
    }

    @Test
    fun `decimal and dms formatting handle all hemispheres`() {
        val northEast = CoordinateFormatter.formatDecimalPair(28.613939, 77.209021)
        assertThat(northEast).contains("28.613939° N")
        assertThat(northEast).contains("77.209021° E")

        val southWest = CoordinateFormatter.formatDecimalPair(-33.868820, -151.209290)
        assertThat(southWest).contains("33.868820° S")
        assertThat(southWest).contains("151.209290° W")

        val dmsLat = CoordinateFormatter.toDms(-23.550520, isLatitude = true)
        assertThat(dmsLat).startsWith("23°33'")
        assertThat(dmsLat).endsWith("\"S")
    }

    @Test
    fun `exif rational encodes degree minute second cleanly`() {
        val rational = CoordinateFormatter.toExifRational(28.613939)
        assertThat(rational).startsWith("28/1,36/1,")
        val secPart = rational.substringAfterLast(",").substringBefore("/1000").toInt()
        // 0.613939 * 60 = 36.83634 min -> 0.83634 * 60 = 50.1804 sec -> 50180 millis
        assertThat(secPart).isIn(50179..50181)
    }

    @Test
    fun `bearing wraps negative and over-360 degrees`() {
        assertThat(CoordinateFormatter.formatBearing(0f)).isEqualTo("N 0°")
        assertThat(CoordinateFormatter.formatBearing(44f)).isEqualTo("NE 44°")
        assertThat(CoordinateFormatter.formatBearing(-45f)).isEqualTo("NW 315°")
        assertThat(CoordinateFormatter.formatBearing(null)).isEqualTo("--")
    }

    @Test
    fun `timestamp formats with explicit timezone offset`() {
        val tz = TimeZone.getTimeZone("GMT+05:30")
        val formatted = CoordinateFormatter.formatTimestamp(1_700_000_000_000L, tz)
        assertThat(formatted).endsWith("GMT+05:30")
    }

    @Test
    fun `google maps url and geo uri embed exact coordinates`() {
        assertThat(CoordinateFormatter.googleMapsWebUrl(28.613939, 77.209021))
            .isEqualTo("https://maps.google.com/?q=28.613939,77.209021")
        val geo = CoordinateFormatter.googleMapsGeoUri(28.613939, 77.209021, "India Gate")
        assertThat(geo).startsWith("geo:28.613939,77.209021?q=28.613939,77.209021(")
    }
}
