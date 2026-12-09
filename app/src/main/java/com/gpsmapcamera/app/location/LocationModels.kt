package com.gpsmapcamera.app.location

enum class MapTypeOption(val label: String, val googleStaticParam: String) {
    NORMAL("Google Street", "roadmap"),
    SATELLITE("Satellite", "satellite"),
    HYBRID("Hybrid", "hybrid"),
    TERRAIN("Terrain", "terrain")
}

enum class CoordFormatOption(val label: String) {
    DECIMAL("Decimal (DD)"),
    DMS("Deg Min Sec (DMS)")
}

enum class StampTemplate(val label: String) {
    DARK_GLASS("Dark Glass"),
    LIGHT_CARD("Light Card"),
    MINIMAL_BAR("Compact Bar")
}

data class AddressDetails(
    val title: String = "Locating...",
    val fullAddress: String = "Waiting for GPS & map lookup...",
    val city: String = "",
    val state: String = "",
    val country: String = "",
    val postalCode: String = "",
    val plusCode: String = "",
    val source: String = "Pending"
)

data class LocationSnapshot(
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitudeMeters: Double? = null,
    val accuracyMeters: Float? = null,
    val speedMps: Float? = null,
    val bearingDegrees: Float? = null,
    val compassDegrees: Float? = null,
    val provider: String = "Acquiring GPS...",
    val satellitesUsed: Int = 0,
    val satellitesTotal: Int = 0,
    val address: AddressDetails = AddressDetails(),
    val timestampMillis: Long = System.currentTimeMillis(),
    val isLiveFix: Boolean = false
) {
    val hasCoordinates: Boolean
        get() = latitude != null && longitude != null

    val effectiveBearing: Float?
        get() = compassDegrees ?: bearingDegrees
}
