package com.gpsmapcamera.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MarkerOptions
import com.gpsmapcamera.app.BuildConfig
import com.gpsmapcamera.app.location.CoordinateFormatter
import com.gpsmapcamera.app.location.LocationSnapshot
import com.gpsmapcamera.app.location.MapTypeOption
import com.gpsmapcamera.app.stamp.StampConfig
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationDetailsSheet(
    snapshotFlow: StateFlow<LocationSnapshot>,
    mapBitmapFlow: StateFlow<Bitmap?>,
    config: StampConfig,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val snapshot by snapshotFlow.collectAsStateWithLifecycle()
    val mapBitmap by mapBitmapFlow.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val hasManifestGoogleKey = BuildConfig.MAPS_API_KEY.isNotBlank()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0F172A),
        contentColor = Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = snapshot.address.title,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = "Provider: ${snapshot.provider} • Lookup: ${snapshot.address.source}",
                        fontSize = 12.sp,
                        color = Color(0xFF94A3B8)
                    )
                }
                OutlinedButton(onClick = onRefresh) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Refresh")
                }
            }

            // Live Google Maps SDK MapView when build-time key is set, else Map Tile preview
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF1E293B))
                    .border(1.dp, Color(0xFF334155), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                val validMapBitmap = mapBitmap?.takeIf { !it.isRecycled }
                if (hasManifestGoogleKey && snapshot.hasCoordinates) {
                    EmbeddedGoogleMap(
                        latitude = snapshot.latitude!!,
                        longitude = snapshot.longitude!!,
                        title = snapshot.address.title,
                        mapType = config.mapType
                    )
                } else if (validMapBitmap != null) {
                    Image(
                        bitmap = validMapBitmap.asImageBitmap(),
                        contentDescription = "Map Preview",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = "Waiting for GPS lock to render map...",
                        color = Color(0xFF94A3B8),
                        fontSize = 13.sp
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF1E293B))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DetailRow("Address", snapshot.address.fullAddress)
                if (snapshot.hasCoordinates) {
                    val lat = snapshot.latitude!!
                    val lng = snapshot.longitude!!
                    DetailRow("Decimal", CoordinateFormatter.formatDecimalCompact(lat, lng), mono = true)
                    DetailRow("DMS", CoordinateFormatter.formatDmsPair(lat, lng), mono = true)
                    DetailRow("Plus Code", snapshot.address.plusCode, mono = true)
                    DetailRow(
                        "Accuracy",
                        snapshot.accuracyMeters?.let { String.format(Locale.US, "±%.2f m", it) } ?: "--"
                    )
                    DetailRow(
                        "Altitude",
                        snapshot.altitudeMeters?.let { String.format(Locale.US, "%.1f m", it) } ?: "--"
                    )
                    DetailRow("Bearing", CoordinateFormatter.formatBearing(snapshot.effectiveBearing))
                    DetailRow(
                        "Satellites",
                        if (snapshot.satellitesTotal > 0) {
                            "${snapshot.satellitesUsed} used / ${snapshot.satellitesTotal} in view"
                        } else {
                            "Fused / GNSS"
                        }
                    )
                }
                DetailRow("Timestamp", CoordinateFormatter.formatTimestamp(snapshot.timestampMillis))
            }

            if (snapshot.hasCoordinates) {
                val lat = snapshot.latitude!!
                val lng = snapshot.longitude!!
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val text = "${CoordinateFormatter.formatDecimalCompact(lat, lng)}\n${snapshot.address.fullAddress}"
                            cm.setPrimaryClip(ClipData.newPlainText("GPS Location", text))
                            Toast.makeText(context, "Coordinates copied", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy")
                    }

                    Button(
                        onClick = { openInGoogleMaps(context, lat, lng, snapshot.address.title) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.weight(1.3f)
                    ) {
                        Icon(Icons.Rounded.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Open Google Maps")
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String, mono: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            text = label,
            color = Color(0xFF94A3B8),
            fontSize = 12.sp,
            modifier = Modifier.width(86.dp)
        )
        Text(
            text = value,
            color = Color.White,
            fontSize = 12.5.sp,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun EmbeddedGoogleMap(
    latitude: Double,
    longitude: Double,
    title: String,
    mapType: MapTypeOption
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mapView = remember {
        MapView(context).apply { onCreate(Bundle()) }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    AndroidView(
        factory = { mapView },
        update = { mv ->
            mv.getMapAsync { gMap ->
                gMap.mapType = when (mapType) {
                    MapTypeOption.NORMAL -> GoogleMap.MAP_TYPE_NORMAL
                    MapTypeOption.SATELLITE -> GoogleMap.MAP_TYPE_SATELLITE
                    MapTypeOption.HYBRID -> GoogleMap.MAP_TYPE_HYBRID
                    MapTypeOption.TERRAIN -> GoogleMap.MAP_TYPE_TERRAIN
                }
                val pos = LatLng(latitude, longitude)
                gMap.clear()
                gMap.addMarker(MarkerOptions().position(pos).title(title))
                gMap.moveCamera(CameraUpdateFactory.newLatLngZoom(pos, 16f))
            }
        },
        modifier = Modifier.fillMaxSize()
    )
}

fun openInGoogleMaps(context: Context, latitude: Double, longitude: Double, label: String) {
    val geoIntent = Intent(
        Intent.ACTION_VIEW,
        Uri.parse(CoordinateFormatter.googleMapsGeoUri(latitude, longitude, label))
    )
    geoIntent.setPackage("com.google.android.apps.maps")
    if (geoIntent.resolveActivity(context.packageManager) != null) {
        context.startActivity(geoIntent)
    } else {
        val webIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse(CoordinateFormatter.googleMapsWebUrl(latitude, longitude))
        )
        context.startActivity(webIntent)
    }
}
