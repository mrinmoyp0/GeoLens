package com.gpsmapcamera.app.maps

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import com.gpsmapcamera.app.location.AddressDetails
import com.gpsmapcamera.app.location.CoordinateFormatter
import com.gpsmapcamera.app.location.PlusCodeGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Resolves exact street address, city, state, country, and Google Plus Code from GPS coordinates.
 * Priority:
 * 1. Google Maps Geocoding REST API (if an API key is configured)
 * 2. Android platform Geocoder (backed by Google Location Services on GMS devices — zero API key)
 * 3. OpenStreetMap Nominatim HTTPS fallback (for AOSP / emulators without Play Services)
 */
class ReverseGeocoder(private val context: Context) {

    suspend fun resolve(
        latitude: Double,
        longitude: Double,
        googleApiKey: String
    ): AddressDetails {
        val plusCode = PlusCodeGenerator.encode(latitude, longitude)

        if (googleApiKey.isNotBlank()) {
            queryGoogleGeocodingApi(latitude, longitude, googleApiKey, plusCode)?.let { return it }
        }

        queryAndroidGeocoder(latitude, longitude, plusCode)?.let { return it }

        queryNominatim(latitude, longitude, plusCode)?.let { return it }

        return AddressDetails(
            title = "GPS Fix Acquired",
            fullAddress = CoordinateFormatter.formatDecimalCompact(latitude, longitude),
            plusCode = plusCode,
            source = "GPS Coordinates"
        )
    }

    private suspend fun queryGoogleGeocodingApi(
        latitude: Double,
        longitude: Double,
        apiKey: String,
        fallbackPlusCode: String
    ): AddressDetails? = withContext(Dispatchers.IO) {
        try {
            val url = URL(MapUrlAndTileMath.buildGoogleGeocodingUrl(latitude, longitude, apiKey))
            val body = httpGetString(url) ?: return@withContext null
            parseGoogleGeocodeResponse(body, fallbackPlusCode)
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun queryAndroidGeocoder(
        latitude: Double,
        longitude: Double,
        plusCode: String
    ): AddressDetails? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.getDefault())
        val address: Address? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            suspendCancellableCoroutine { cont ->
                try {
                    geocoder.getFromLocation(latitude, longitude, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) {
                            if (cont.isActive) cont.resume(addresses.firstOrNull())
                        }

                        override fun onError(errorMessage: String?) {
                            if (cont.isActive) cont.resume(null)
                        }
                    })
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        } else {
            withContext(Dispatchers.IO) {
                try {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocation(latitude, longitude, 1)?.firstOrNull()
                } catch (_: Exception) {
                    null
                }
            }
        }

        if (address == null) return null
        val line0 = (0..address.maxAddressLineIndex).joinToString(", ") {
            address.getAddressLine(it).orEmpty()
        }.trim()
        val city = address.locality ?: address.subAdminArea ?: ""
        val state = address.adminArea ?: ""
        val country = address.countryName ?: ""
        val postal = address.postalCode ?: ""
        val title = listOf(city, state, country)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(", ")
            .ifBlank { address.featureName ?: "Current Location" }

        return AddressDetails(
            title = title,
            fullAddress = line0.ifBlank { title },
            city = city,
            state = state,
            country = country,
            postalCode = postal,
            plusCode = plusCode,
            source = "Google Geocoder"
        )
    }

    private suspend fun queryNominatim(
        latitude: Double,
        longitude: Double,
        plusCode: String
    ): AddressDetails? = withContext(Dispatchers.IO) {
        try {
            val url = URL(MapUrlAndTileMath.buildNominatimUrl(latitude, longitude))
            val body = httpGetString(url) ?: return@withContext null
            parseNominatimResponse(body, plusCode)
        } catch (_: Exception) {
            null
        }
    }

    private fun httpGetString(url: URL): String? {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 5000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "GpsMapCameraAndroid/1.0")
        }
        return try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        internal fun parseGoogleGeocodeResponse(
            jsonText: String,
            fallbackPlusCode: String
        ): AddressDetails? {
            val root = JSONObject(jsonText)
            if (root.optString("status") != "OK") return null
            val results = root.optJSONArray("results") ?: return null
            if (results.length() == 0) return null

            val first = results.getJSONObject(0)
            val formatted = first.optString("formatted_address")
            val plusCode = root.optJSONObject("plus_code")?.optString("global_code")
                ?.takeIf { it.isNotBlank() } ?: fallbackPlusCode

            var city = ""
            var state = ""
            var country = ""
            var postal = ""
            val components = first.optJSONArray("address_components")
            if (components != null) {
                for (i in 0 until components.length()) {
                    val comp = components.getJSONObject(i)
                    val types = comp.optJSONArray("types") ?: continue
                    val typeSet = (0 until types.length()).map { types.optString(it) }.toSet()
                    val longName = comp.optString("long_name")
                    when {
                        "locality" in typeSet && city.isBlank() -> city = longName
                        "administrative_area_level_2" in typeSet && city.isBlank() -> city = longName
                        "administrative_area_level_1" in typeSet -> state = longName
                        "country" in typeSet -> country = longName
                        "postal_code" in typeSet -> postal = longName
                    }
                }
            }

            val title = listOf(city, state, country)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(", ")
                .ifBlank { formatted.substringBefore(",") }

            return AddressDetails(
                title = title.ifBlank { "Google Maps Location" },
                fullAddress = formatted.ifBlank { title },
                city = city,
                state = state,
                country = country,
                postalCode = postal,
                plusCode = plusCode,
                source = "Google Maps API"
            )
        }

        internal fun parseNominatimResponse(
            jsonText: String,
            plusCode: String
        ): AddressDetails? {
            val root = JSONObject(jsonText)
            val display = root.optString("display_name")
            if (display.isBlank()) return null
            val addr = root.optJSONObject("address")
            val city = addr?.optString("city")
                ?.ifBlank { addr.optString("town") }
                ?.ifBlank { addr.optString("village") }
                ?.ifBlank { addr.optString("county") }
                .orEmpty()
            val state = addr?.optString("state").orEmpty()
            val country = addr?.optString("country").orEmpty()
            val postal = addr?.optString("postcode").orEmpty()
            val title = listOf(city, state, country)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(", ")
                .ifBlank { display.substringBefore(",") }

            return AddressDetails(
                title = title,
                fullAddress = display,
                city = city,
                state = state,
                country = country,
                postalCode = postal,
                plusCode = plusCode,
                source = "Map Lookup"
            )
        }
    }
}
