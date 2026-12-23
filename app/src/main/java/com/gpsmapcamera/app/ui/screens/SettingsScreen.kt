package com.gpsmapcamera.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gpsmapcamera.app.BuildConfig
import com.gpsmapcamera.app.camera.DevicePerformanceTier
import com.gpsmapcamera.app.location.AddressDetails
import com.gpsmapcamera.app.location.CoordFormatOption
import com.gpsmapcamera.app.location.LocationSnapshot
import com.gpsmapcamera.app.location.MapTypeOption
import com.gpsmapcamera.app.location.StampTemplate
import com.gpsmapcamera.app.stamp.AspectRatioOption
import com.gpsmapcamera.app.stamp.CaptureQualityMode
import com.gpsmapcamera.app.stamp.PhotoResolutionOption
import com.gpsmapcamera.app.stamp.StampCardRenderer
import com.gpsmapcamera.app.stamp.StampConfig
import com.gpsmapcamera.app.stamp.VideoFpsOption
import com.gpsmapcamera.app.stamp.VideoResolutionOption
import com.gpsmapcamera.app.ui.components.LiquidGlassTokens
import com.gpsmapcamera.app.ui.components.liquidGlass
import com.gpsmapcamera.app.ui.components.liquidPressClickable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    config: StampConfig,
    snapshotFlow: StateFlow<LocationSnapshot>,
    mapBitmapFlow: StateFlow<Bitmap?>,
    onUpdateConfig: ((StampConfig) -> StampConfig) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val snapshot by snapshotFlow.collectAsStateWithLifecycle()
    val mapBitmap by mapBitmapFlow.collectAsStateWithLifecycle()
    val perfProfile = remember { DevicePerformanceTier.profile(context) }

    val previewSnapshot = remember(snapshot) {
        if (snapshot.hasCoordinates) {
            snapshot
        } else {
            LocationSnapshot(
                latitude = 28.613939,
                longitude = 77.209021,
                altitudeMeters = 216.4,
                accuracyMeters = 4.2f,
                compassDegrees = 42f,
                provider = "Fused + GPS",
                address = AddressDetails(
                    title = "New Delhi, Delhi, India",
                    fullAddress = "Kartavya Path, India Gate, New Delhi, Delhi 110001",
                    plusCode = "7JWVW675+HJ",
                    source = "Google Geocoder"
                ),
                isLiveFix = true
            )
        }
    }

    val renderedPreview by produceState<Bitmap?>(initialValue = null, config, previewSnapshot, mapBitmap) {
        value = withContext(Dispatchers.Default) {
            val w = perfProfile.settingsPreviewWidth
            val h = perfProfile.settingsPreviewHeight
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val bgPaint = Paint().apply {
                shader = LinearGradient(
                    0f, 0f, w.toFloat(), h.toFloat(),
                    AndroidColor.rgb(30, 41, 59),
                    AndroidColor.rgb(15, 23, 42),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)
            StampCardRenderer.drawBottomStamp(canvas, w, h, previewSnapshot, mapBitmap, config)
            bmp
        }
    }

    Scaffold(
        containerColor = Color(0xFF06090F),
        topBar = {
            TopAppBar(
                title = { Text("GeoLens • Settings", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xCC0D121B))
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("Live Bottom Stamp Preview", color = Color(0xFF94A3B8), fontSize = 12.sp)
            renderedPreview?.let { previewBmp ->
                Image(
                    bitmap = previewBmp.asImageBitmap(),
                    contentDescription = "Stamp Preview",
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, Color(0xFF334155), RoundedCornerShape(14.dp))
                )
            }

            SectionCard("Stamp Template") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StampTemplate.entries.forEach { t ->
                        ChoicePill(
                            label = t.label,
                            selected = config.template == t,
                            onClick = { onUpdateConfig { it.copy(template = t) } },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            SectionCard("Map Thumbnail Layer") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(MapTypeOption.NORMAL, MapTypeOption.SATELLITE).forEach { m ->
                            ChoicePill(
                                label = m.label,
                                selected = config.mapType == m,
                                onClick = { onUpdateConfig { it.copy(mapType = m) } },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(MapTypeOption.HYBRID, MapTypeOption.TERRAIN).forEach { m ->
                            ChoicePill(
                                label = m.label,
                                selected = config.mapType == m,
                                onClick = { onUpdateConfig { it.copy(mapType = m) } },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            SectionCard("Photo Resolution") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(PhotoResolutionOption.MAX, PhotoResolutionOption.MP_12).forEach { res ->
                            ChoicePill(
                                label = res.shortLabel,
                                selected = config.photoResolution == res,
                                onClick = { onUpdateConfig { it.copy(photoResolution = res) } },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(PhotoResolutionOption.MP_8, PhotoResolutionOption.MP_4).forEach { res ->
                            ChoicePill(
                                label = res.shortLabel,
                                selected = config.photoResolution == res,
                                onClick = { onUpdateConfig { it.copy(photoResolution = res) } },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Text(
                        text = "Selected: ${config.photoResolution.label}",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.5.sp
                    )
                }
            }

            SectionCard("Camera Aspect Ratio (Photo Viewfinder)") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AspectRatioOption.entries.forEach { ar ->
                            ChoicePill(
                                label = ar.shortLabel,
                                selected = config.aspectRatio == ar,
                                onClick = { onUpdateConfig { it.copy(aspectRatio = ar) } },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Text(
                        text = "Selected: ${config.aspectRatio.label} (Viewfinder & captured photos match this ratio)",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.5.sp
                    )
                }
            }

            SectionCard("Video Resolution") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VideoResolutionOption.entries.forEach { vRes ->
                            ChoicePill(
                                label = vRes.shortLabel,
                                selected = config.videoResolution == vRes,
                                onClick = { onUpdateConfig { it.copy(videoResolution = vRes) } },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Text(
                        text = "Selected: ${config.videoResolution.label} (falls back if lens lacks 4K)",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.5.sp
                    )
                }
            }

            SectionCard("Video Frame Rate (FPS)") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VideoFpsOption.entries.forEach { fps ->
                            ChoicePill(
                                label = if (fps == VideoFpsOption.AUTO) "Auto" else "${fps.targetFps} fps",
                                selected = config.videoFps == fps,
                                onClick = { onUpdateConfig { it.copy(videoFps = fps) } },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Text(
                        text = "Selected: ${config.videoFps.label} (uses device/lens max supported rate if unavailable)",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.5.sp
                    )
                }
            }

            SectionCard("Photo Clarity Engine") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CaptureQualityMode.entries.forEach { qMode ->
                            ChoicePill(
                                label = qMode.shortLabel,
                                selected = config.captureQualityMode == qMode,
                                onClick = { onUpdateConfig { it.copy(captureQualityMode = qMode) } },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    val desc = when (config.captureQualityMode) {
                        CaptureQualityMode.PRO_MULTI_FRAME ->
                            "Captures a multi-frame HQ burst (${perfProfile.burstFrameCount}x), aligns hand tremor at sub-pixel precision, suppresses noise without blur, and enhances fine textures."
                        CaptureQualityMode.OEM_EXTENSIONS ->
                            "Uses your phone's built-in Stock OEM Camera Extensions (AUTO/HDR) when supported on the selected lens, with automatic HQ fallback."
                        CaptureQualityMode.FAST_HQ_STILL ->
                            "Single-frame full STILL_CAPTURE HQ ISP with multi-scale clarity enhancement for minimal shutter wait."
                    }
                    Text(
                        text = desc,
                        color = Color(0xFF94A3B8),
                        fontSize = 11.5.sp
                    )
                }
            }

            SectionCard("HDR & Light Processing") {
                ToggleRow("Smart HDR Photo & 10-bit Video HDR", config.hdrEnabled) { enabled ->
                    onUpdateConfig { it.copy(hdrEnabled = enabled) }
                }
                Text(
                    text = if (config.hdrEnabled) {
                        "ON: Computational Smart HDR shadow/highlight recovery, strong multi-scale clarity & edge detail + 10-bit HLG Video HDR."
                    } else {
                        "OFF: True-color balance with crisp local clarity enhancement for sharp, natural daylight photos."
                    },
                    color = Color(0xFF94A3B8),
                    fontSize = 11.5.sp
                )
            }

            SectionCard("Coordinate Format") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CoordFormatOption.entries.forEach { fmt ->
                        ChoicePill(
                            label = fmt.label,
                            selected = config.coordFormat == fmt,
                            onClick = { onUpdateConfig { it.copy(coordFormat = fmt) } },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            SectionCard("Visible Location Details") {
                ToggleRow("Mini-Map Thumbnail", config.showMapThumbnail) { v ->
                    onUpdateConfig { it.copy(showMapThumbnail = v) }
                }
                ToggleRow("Full Street Address", config.showAddress) { v ->
                    onUpdateConfig { it.copy(showAddress = v) }
                }
                ToggleRow("Latitude & Longitude", config.showCoordinates) { v ->
                    onUpdateConfig { it.copy(showCoordinates = v) }
                }
                ToggleRow("Google Plus Code", config.showPlusCode) { v ->
                    onUpdateConfig { it.copy(showPlusCode = v) }
                }
                ToggleRow("Date, Time & Timezone", config.showTimestamp) { v ->
                    onUpdateConfig { it.copy(showTimestamp = v) }
                }
                ToggleRow("Altitude & GPS Accuracy", config.showAltitudeAndAccuracy) { v ->
                    onUpdateConfig { it.copy(showAltitudeAndAccuracy = v) }
                }
                ToggleRow("Compass Bearing & Speed", config.showCompassAndSpeed) { v ->
                    onUpdateConfig { it.copy(showCompassAndSpeed = v) }
                }
            }

            SectionCard("Custom Caption & Google Maps API Key") {
                OutlinedTextField(
                    value = config.customNote,
                    onValueChange = { note -> onUpdateConfig { it.copy(customNote = note.take(80)) } },
                    label = { Text("Custom Stamp Note (Optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = config.runtimeGoogleApiKey,
                    onValueChange = { key -> onUpdateConfig { it.copy(runtimeGoogleApiKey = key.trim()) } },
                    label = { Text("Google Maps API Key (Optional)") },
                    placeholder = { Text("Uses Google Static Maps & Geocoding API when set") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                val keyStatus = when {
                    config.runtimeGoogleApiKey.isNotBlank() ->
                        "Active: Runtime Google Maps API Key (Google Static Maps + Geocoding API)"
                    BuildConfig.MAPS_API_KEY.isNotBlank() ->
                        "Active: Build-time Google Maps API Key (SDK + Static Maps + Geocoding API)"
                    else ->
                        "No API key configured: Using Google Fused GPS + Android Geocoder + Satellite/Street map tile fallback"
                }
                Text(
                    text = keyStatus,
                    color = Color(0xFF94A3B8),
                    fontSize = 11.5.sp,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlass(
                shape = RoundedCornerShape(18.dp),
                tintColor = Color(0xFF141C2B),
                surfaceAlphaScale = 1.25f,
                borderWidth = 0.85.dp
            )
            .padding(14.dp)
    ) {
        Text(
            text = title,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 10.dp)
        )
        content()
    }
}

@Composable
private fun ChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val highlightAmount by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = LiquidGlassTokens.flowSpring(),
        label = "settingsChoiceHighlight"
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) LiquidGlassTokens.AccentGold else Color(0xFFE2E8F0),
        animationSpec = LiquidGlassTokens.softTween(),
        label = "settingsChoiceText"
    )

    Box(
        modifier = modifier
            .liquidGlass(
                shape = RoundedCornerShape(99.dp),
                highlightAmount = highlightAmount,
                tintColor = Color(0xFF1E293B),
                surfaceAlphaScale = 1.15f
            )
            .liquidPressClickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = Color(0xFFE2E8F0), fontSize = 13.sp)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
