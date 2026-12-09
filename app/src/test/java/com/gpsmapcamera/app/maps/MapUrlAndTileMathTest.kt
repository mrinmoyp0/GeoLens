package com.gpsmapcamera.app.maps

import com.google.common.truth.Truth.assertThat
import com.gpsmapcamera.app.location.MapTypeOption
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MapUrlAndTileMathTest {

    @Test
    fun `google static map url includes center zoom maptype marker and key`() {
        val url = MapUrlAndTileMath.buildGoogleStaticMapUrl(
            latitude = 28.613939,
            longitude = 77.209021,
            zoom = 17,
            widthPx = 300,
            heightPx = 300,
            mapType = MapTypeOption.HYBRID,
            apiKey = "TEST_KEY_123"
        )
        assertThat(url).contains("center=28.613939,77.209021")
        assertThat(url).contains("zoom=17")
        assertThat(url).contains("size=300x300")
        assertThat(url).contains("maptype=hybrid")
        assertThat(url).contains("key=TEST_KEY_123")
    }

    @Test
    fun `lat lon to tile fraction computes mercator center at zoom 1`() {
        val center = MapUrlAndTileMath.latLonToTileFraction(0.0, 0.0, zoom = 1)
        assertThat(center.tileX).isEqualTo(1)
        assertThat(center.tileY).isEqualTo(1)
        assertThat(center.pixelInTileX).isWithin(0.01f).of(0f)
        assertThat(center.pixelInTileY).isWithin(0.01f).of(0f)
    }

    @Test
    fun `parseGoogleGeocodeResponse extracts full address and components`() {
        val json = """
            {
              "status": "OK",
              "plus_code": { "global_code": "7JWVW675+HJ" },
              "results": [
                {
                  "formatted_address": "Kartavya Path, India Gate, New Delhi, Delhi 110001, India",
                  "address_components": [
                    { "long_name": "New Delhi", "types": ["locality", "political"] },
                    { "long_name": "Delhi", "types": ["administrative_area_level_1", "political"] },
                    { "long_name": "India", "types": ["country", "political"] },
                    { "long_name": "110001", "types": ["postal_code"] }
                  ]
                }
              ]
            }
        """.trimIndent()

        val parsed = ReverseGeocoder.parseGoogleGeocodeResponse(json, "FALLBACK")
        assertThat(parsed).isNotNull()
        assertThat(parsed!!.title).isEqualTo("New Delhi, Delhi, India")
        assertThat(parsed.fullAddress).contains("Kartavya Path")
        assertThat(parsed.plusCode).isEqualTo("7JWVW675+HJ")
        assertThat(parsed.postalCode).isEqualTo("110001")
        assertThat(parsed.source).isEqualTo("Google Maps API")
    }

    @Test
    fun `parseNominatimResponse extracts fallback display address`() {
        val json = """
            {
              "display_name": "1600 Amphitheatre Parkway, Mountain View, California, United States",
              "address": {
                "city": "Mountain View",
                "state": "California",
                "country": "United States",
                "postcode": "94043"
              }
            }
        """.trimIndent()
        val parsed = ReverseGeocoder.parseNominatimResponse(json, "849VCWC8+Q9")
        assertThat(parsed).isNotNull()
        assertThat(parsed!!.title).isEqualTo("Mountain View, California, United States")
        assertThat(parsed.plusCode).isEqualTo("849VCWC8+Q9")
        assertThat(parsed.source).isEqualTo("Map Lookup")
    }
}
