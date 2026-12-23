package com.gpsmapcamera.app.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.gpsmapcamera.app.maps.MapTileProvider
import com.gpsmapcamera.app.maps.ReverseGeocoder
import com.gpsmapcamera.app.stamp.StampConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Combines Google Play Services FusedLocationProviderClient, native Android GPS_PROVIDER,
 * GnssStatus satellite tracking, compass SensorManager, reverse geocoding, and map tiles.
 */
class LocationEngine(
    private val context: Context,
    private val reverseGeocoder: ReverseGeocoder,
    val mapTileProvider: MapTileProvider
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val fusedClient: FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(context)
    private val locationManager: LocationManager? =
        context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val sensorManager: SensorManager? =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    private val _snapshot = MutableStateFlow(LocationSnapshot())
    val snapshot: StateFlow<LocationSnapshot> = _snapshot.asStateFlow()

    private val _mapBitmap = MutableStateFlow<Bitmap?>(null)
    val mapBitmap: StateFlow<Bitmap?> = _mapBitmap.asStateFlow()

    private var currentConfig: StampConfig = StampConfig()
    private var bestRawLocation: Location? = null
    private var lastGeocodedLocation: Location? = null
    private var lastGeocodeTimeMs: Long = 0L
    private var lastMapKey: String = ""

    private var isStarted = false
    private var clockJob: Job? = null
    private var geocodeJob: Job? = null
    private var mapJob: Job? = null

    private var smoothedCompassDeg: Float? = null
    private var lastSensorProcessMs: Long = 0L
    private var lastCompassEmitMs: Long = 0L
    private val accelValues = FloatArray(3)
    private val magValues = FloatArray(3)
    private var hasAccel = false
    private var hasMag = false

    private val fusedCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let { handleIncomingLocation(it, sourceTag = "Fused + GPS") }
        }
    }

    private val nativeGpsListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val tag = if (location.provider == LocationManager.GPS_PROVIDER) "Device GPS" else "Network"
            handleIncomingLocation(location, sourceTag = tag)
        }

        @Deprecated("Deprecated in Java")
        @Suppress("OVERRIDE_DEPRECATION")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    private val gnssCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            var used = 0
            val total = status.satelliteCount
            for (i in 0 until total) {
                if (status.usedInFix(i)) used++
            }
            val cur = _snapshot.value
            if (cur.satellitesUsed != used || cur.satellitesTotal != total) {
                _snapshot.value = cur.copy(
                    satellitesUsed = used,
                    satellitesTotal = total
                )
            }
        }
    }

    private val sensorListener = object : SensorEventListener {
        private val rotationMatrix = FloatArray(9)
        private val orientationAngles = FloatArray(3)

        override fun onSensorChanged(event: SensorEvent) {
            val now = android.os.SystemClock.elapsedRealtime()
            when (event.sensor.type) {
                Sensor.TYPE_ROTATION_VECTOR -> {
                    if (now - lastSensorProcessMs < 150L) return
                    lastSensorProcessMs = now
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    SensorManager.getOrientation(rotationMatrix, orientationAngles)
                    updateCompass(Math.toDegrees(orientationAngles[0].toDouble()).toFloat(), now)
                }
                Sensor.TYPE_ACCELEROMETER -> {
                    System.arraycopy(event.values, 0, accelValues, 0, 3)
                    hasAccel = true
                    if (hasMag && now - lastSensorProcessMs >= 150L) {
                        lastSensorProcessMs = now
                        computeFallbackCompass(now)
                    }
                }
                Sensor.TYPE_MAGNETIC_FIELD -> {
                    System.arraycopy(event.values, 0, magValues, 0, 3)
                    hasMag = true
                    if (hasAccel && now - lastSensorProcessMs >= 150L) {
                        lastSensorProcessMs = now
                        computeFallbackCompass(now)
                    }
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

        private fun computeFallbackCompass(nowMs: Long) {
            if (!hasAccel || !hasMag) return
            if (SensorManager.getRotationMatrix(rotationMatrix, null, accelValues, magValues)) {
                SensorManager.getOrientation(rotationMatrix, orientationAngles)
                updateCompass(Math.toDegrees(orientationAngles[0].toDouble()).toFloat(), nowMs)
            }
        }

        private fun updateCompass(rawDeg: Float, nowMs: Long) {
            val deg = ((rawDeg % 360f) + 360f) % 360f
            val prev = smoothedCompassDeg
            val next = if (prev == null) {
                deg
            } else {
                var diff = deg - prev
                if (diff > 180f) diff -= 360f
                if (diff < -180f) diff += 360f
                (((prev + 0.22f * diff) % 360f) + 360f) % 360f
            }
            val angularDelta = if (prev == null) {
                360f
            } else {
                var d = abs(next - prev)
                if (d > 180f) d = 360f - d
                d
            }
            if (prev == null || (angularDelta >= 3.0f && nowMs - lastCompassEmitMs >= 300L)) {
                smoothedCompassDeg = next
                lastCompassEmitMs = nowMs
                _snapshot.value = _snapshot.value.copy(compassDegrees = next)
            }
        }
    }

    fun updateStampConfig(config: StampConfig) {
        val mapChanged = config.mapType != currentConfig.mapType ||
            config.effectiveGoogleApiKey != currentConfig.effectiveGoogleApiKey
        currentConfig = config
        if (mapChanged) {
            bestRawLocation?.let { loc ->
                fetchMapTile(loc.latitude, loc.longitude, force = true)
                triggerReverseGeocode(loc, force = true)
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (isStarted) return
        if (!hasLocationPermission()) return
        isStarted = true

        // 1 Hz clock tick so live overlay timestamp stays accurate to the second
        clockJob?.cancel()
        clockJob = scope.launch {
            while (isActive) {
                _snapshot.value = _snapshot.value.copy(timestampMillis = System.currentTimeMillis())
                delay(1000L)
            }
        }

        // Fused Location Provider (Google Play Services)
        runCatching {
            fusedClient.lastLocation.addOnSuccessListener { loc ->
                loc?.let { handleIncomingLocation(it, "Fused Cached") }
            }
            val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L)
                .setMinUpdateIntervalMillis(1000L)
                .build()
            fusedClient.requestLocationUpdates(req, fusedCallback, Looper.getMainLooper())
        }

        // Native LocationManager GPS_PROVIDER + NETWORK_PROVIDER + GnssStatus
        runCatching {
            locationManager?.let { lm ->
                if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let {
                        handleIncomingLocation(it, "Device GPS")
                    }
                    lm.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER,
                        2000L,
                        1.0f,
                        nativeGpsListener,
                        Looper.getMainLooper()
                    )
                }
                if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    lm.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER,
                        5000L,
                        10f,
                        nativeGpsListener,
                        Looper.getMainLooper()
                    )
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    lm.registerGnssStatusCallback(ContextCompat.getMainExecutor(context), gnssCallback)
                } else {
                    @Suppress("DEPRECATION")
                    lm.registerGnssStatusCallback(gnssCallback)
                }
            }
        }

        // Compass sensors throttled to ~8 Hz hardware sampling to avoid Main-Thread flood on 60Hz sensors
        sensorManager?.let { sm ->
            val rotSensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            if (rotSensor != null) {
                sm.registerListener(sensorListener, rotSensor, 120_000)
            } else {
                sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                    sm.registerListener(sensorListener, it, 120_000)
                }
                sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.let {
                    sm.registerListener(sensorListener, it, 120_000)
                }
            }
        }
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        clockJob?.cancel()
        runCatching { fusedClient.removeLocationUpdates(fusedCallback) }
        runCatching {
            locationManager?.removeUpdates(nativeGpsListener)
            locationManager?.unregisterGnssStatusCallback(gnssCallback)
        }
        sensorManager?.unregisterListener(sensorListener)
    }

    @SuppressLint("MissingPermission")
    fun forceRefresh() {
        if (!hasLocationPermission()) return
        runCatching {
            fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { loc ->
                    if (loc != null) {
                        handleIncomingLocation(loc, "Fused + GPS", forceLookup = true)
                    }
                }
        }
        bestRawLocation?.let {
            triggerReverseGeocode(it, force = true)
            fetchMapTile(it.latitude, it.longitude, force = true)
        }
    }

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }

    private fun handleIncomingLocation(
        incoming: Location,
        sourceTag: String,
        forceLookup: Boolean = false
    ) {
        if (!isBetterLocation(incoming, bestRawLocation)) return
        bestRawLocation = incoming

        val cur = _snapshot.value
        val plusCode = PlusCodeGenerator.encode(incoming.latitude, incoming.longitude)
        val updatedAddress = cur.address.copy(plusCode = plusCode)

        _snapshot.value = cur.copy(
            latitude = incoming.latitude,
            longitude = incoming.longitude,
            altitudeMeters = if (incoming.hasAltitude()) incoming.altitude else cur.altitudeMeters,
            accuracyMeters = if (incoming.hasAccuracy()) incoming.accuracy else cur.accuracyMeters,
            speedMps = if (incoming.hasSpeed()) incoming.speed else cur.speedMps,
            bearingDegrees = if (incoming.hasBearing()) incoming.bearing else cur.bearingDegrees,
            provider = sourceTag,
            address = updatedAddress,
            timestampMillis = System.currentTimeMillis(),
            isLiveFix = true
        )

        triggerReverseGeocode(incoming, force = forceLookup)
        fetchMapTile(incoming.latitude, incoming.longitude, force = forceLookup)
    }

    private fun triggerReverseGeocode(location: Location, force: Boolean) {
        val prev = lastGeocodedLocation
        val now = System.currentTimeMillis()
        val movedMeters = prev?.distanceTo(location) ?: Float.MAX_VALUE
        val elapsedMs = now - lastGeocodeTimeMs

        if (!force && prev != null && movedMeters < 15f && elapsedMs < 25_000L) return
        if (!force && prev != null && movedMeters < 4f && elapsedMs < 60_000L) return

        lastGeocodedLocation = Location(location)
        lastGeocodeTimeMs = now
        val apiKey = currentConfig.effectiveGoogleApiKey

        geocodeJob?.cancel()
        geocodeJob = scope.launch {
            val details = reverseGeocoder.resolve(location.latitude, location.longitude, apiKey)
            _snapshot.value = _snapshot.value.copy(address = details)
        }
    }

    private fun fetchMapTile(latitude: Double, longitude: Double, force: Boolean) {
        val bucketKey = "${(latitude * 4000).toInt()}_${(longitude * 4000).toInt()}_${currentConfig.mapType.name}_${currentConfig.effectiveGoogleApiKey.isNotBlank()}"
        if (!force && bucketKey == lastMapKey && _mapBitmap.value != null) return
        lastMapKey = bucketKey

        val mapType = currentConfig.mapType
        val apiKey = currentConfig.effectiveGoogleApiKey
        mapJob?.cancel()
        mapJob = scope.launch {
            val bmp = mapTileProvider.getMapThumbnail(
                latitude = latitude,
                longitude = longitude,
                mapType = mapType,
                googleApiKey = apiKey,
                sizePx = 360
            )
            _mapBitmap.value = bmp
        }
    }

    companion object {
        private const val TWO_MINUTES_MS = 120_000L

        internal fun isBetterLocation(incoming: Location, currentBest: Location?): Boolean {
            if (currentBest == null) return true
            val timeDelta = incoming.time - currentBest.time
            val isSignificantlyNewer = timeDelta > TWO_MINUTES_MS
            val isSignificantlyOlder = timeDelta < -TWO_MINUTES_MS
            val isNewer = timeDelta > 0

            if (isSignificantlyNewer) return true
            if (isSignificantlyOlder) return false

            val accuracyDelta = (incoming.accuracy - currentBest.accuracy).toInt()
            val isLessAccurate = accuracyDelta > 0
            val isMoreAccurate = accuracyDelta < 0
            val isSignificantlyLessAccurate = accuracyDelta > 150

            val sameProvider = incoming.provider == currentBest.provider
            return when {
                isMoreAccurate -> true
                isNewer && !isLessAccurate -> true
                isNewer && !isSignificantlyLessAccurate && sameProvider -> true
                else -> false
            }
        }
    }
}
