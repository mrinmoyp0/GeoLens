package com.gpsmapcamera.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gpsmapcamera.app.location.CoordFormatOption
import com.gpsmapcamera.app.location.CoordinateFormatter
import com.gpsmapcamera.app.location.LocationSnapshot
import com.gpsmapcamera.app.location.StampTemplate
import com.gpsmapcamera.app.stamp.StampConfig
import java.util.Locale

/**
 * Interactive bottom GPS Map card displayed at the bottom of the live camera viewfinder,
 * mirroring the exact data burned onto photos and videos. Uses [compact] layout in landscape
 * so the camera feed stays unobstructed.
 */
@Composable
fun BottomGpsStampCard(
    snapshot: LocationSnapshot,
    mapBitmap: Bitmap?,
    config: StampConfig,
    onCardClick: () -> Unit,
    onRefreshClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val isLight = config.template == StampTemplate.LIGHT_CARD
    val primaryColor = if (isLight) Color(0xFF0F172A) else Color.White
    val secondaryColor = if (isLight) Color(0xFF334155) else Color(0xFFDCE4F0)
    val mutedColor = if (isLight) Color(0xFF475569) else Color(0xFF9CB0CC)
    val accentColor = if (isLight) Color(0xFF0284C7) else Color(0xFF38BDF8)

    val showMap = config.showMapThumbnail && config.template != StampTemplate.MINIMAL_BAR
    val imageBitmap = remember(mapBitmap) { mapBitmap?.takeIf { !it.isRecycled }?.asImageBitmap() }

    val mapBoxSize = if (compact) 52.dp else 74.dp
    val cardPadding = if (compact) 7.dp else 9.dp
    val cornerRadius = if (compact) 14.dp else 18.dp
    val cardShape = RoundedCornerShape(cornerRadius)

    val cardModifier = when (config.template) {
        StampTemplate.DARK_GLASS -> Modifier
            .clip(cardShape)
            .background(Color(0x78090E18), cardShape)
            .liquidGlass(
                shape = cardShape,
                tintColor = Color(0xFF0A101B),
                surfaceAlphaScale = 1.85f,
                borderWidth = 0.9.dp
            )
        StampTemplate.LIGHT_CARD -> Modifier
            .clip(cardShape)
            .background(Color(0xE0F8FAFC))
            .border(0.9.dp, Color(0x8CFFFFFF), cardShape)
        StampTemplate.MINIMAL_BAR -> Modifier
            .clip(cardShape)
            .background(Color(0x6E080D16), cardShape)
            .liquidGlass(
                shape = cardShape,
                tintColor = Color(0xFF080D16),
                surfaceAlphaScale = 1.75f,
                borderWidth = 0.8.dp
            )
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(cardModifier)
            .clickable(onClick = onCardClick)
            .padding(cardPadding),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(2.5.dp)
                .height(if (compact) 46.dp else 70.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(accentColor)
        )
        Spacer(modifier = Modifier.width(if (compact) 6.dp else 8.dp))

        if (showMap) {
            Box(
                modifier = Modifier
                    .size(mapBoxSize)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isLight) Color(0xFFE2E8F0) else Color(0xFF121E32))
                    .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (imageBitmap != null) {
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = "Map Thumbnail",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.LocationOn,
                        contentDescription = null,
                        tint = Color(0xFFEA4335),
                        modifier = Modifier.size(if (compact) 22.dp else 28.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(if (compact) 8.dp else 10.dp))
        }

        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (snapshot.hasCoordinates) {
                        snapshot.address.title.ifBlank { "GPS Location Locked" }
                    } else {
                        "Acquiring GPS Signal..."
                    },
                    color = primaryColor,
                    fontSize = if (compact) 12.sp else 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(
                            if (snapshot.hasCoordinates) Color(0x2810B981) else Color(0x28F59E0B)
                        )
                        .padding(horizontal = 5.dp, vertical = 1.5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(
                                if (snapshot.hasCoordinates) Color(0xFF10B981) else Color(0xFFF59E0B)
                            )
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = when {
                            snapshot.hasCoordinates && snapshot.accuracyMeters != null ->
                                String.format(Locale.US, "±%.0fm", snapshot.accuracyMeters)
                            snapshot.hasCoordinates -> "GPS"
                            else -> "WAIT"
                        },
                        color = if (snapshot.hasCoordinates) Color(0xFF10B981) else Color(0xFFF59E0B),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (config.showAddress) {
                Text(
                    text = if (snapshot.hasCoordinates) {
                        snapshot.address.fullAddress
                    } else {
                        "Waiting for GPS & address lookup..."
                    },
                    color = secondaryColor,
                    fontSize = if (compact) 10.sp else 10.8.sp,
                    lineHeight = if (compact) 12.sp else 13.5.sp,
                    maxLines = if (compact) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.5.dp)
                )
            }

            if (config.showCoordinates) {
                val coordStr = if (snapshot.hasCoordinates) {
                    val lat = snapshot.latitude!!
                    val lng = snapshot.longitude!!
                    when (config.coordFormat) {
                        CoordFormatOption.DECIMAL -> CoordinateFormatter.formatDecimalPair(lat, lng)
                        CoordFormatOption.DMS -> CoordinateFormatter.formatDmsPair(lat, lng)
                    }
                } else {
                    "Lat --°--'--\"  •  Long --°--'--\""
                }
                Text(
                    text = coordStr,
                    color = accentColor,
                    fontSize = if (compact) 9.8.sp else 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }

            if (!compact) {
                val metaParts = buildList {
                    if (config.showPlusCode && snapshot.address.plusCode.isNotBlank()) {
                        add(snapshot.address.plusCode)
                    }
                    if (config.showAltitudeAndAccuracy) {
                        snapshot.altitudeMeters?.let { add(String.format(Locale.US, "Alt %.0fm", it)) }
                    }
                    if (config.showCompassAndSpeed) {
                        snapshot.effectiveBearing?.let { add(CoordinateFormatter.formatBearing(it)) }
                        snapshot.speedMps?.takeIf { it >= 0.4f }?.let {
                            add(String.format(Locale.US, "%.1f km/h", it * 3.6f))
                        }
                    }
                }
                if (metaParts.isNotEmpty()) {
                    Text(
                        text = metaParts.joinToString(" • "),
                        color = mutedColor,
                        fontSize = 9.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 1.5.dp)
                    )
                }

                if (config.showTimestamp) {
                    Text(
                        text = CoordinateFormatter.formatTimestamp(snapshot.timestampMillis),
                        color = mutedColor,
                        fontSize = 9.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 1.dp)
                    )
                }
            } else if (config.showTimestamp) {
                Text(
                    text = CoordinateFormatter.formatTimestamp(snapshot.timestampMillis),
                    color = mutedColor,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp)
                )
            }

            if (!compact && config.customNote.isNotBlank()) {
                Text(
                    text = "Note: ${config.customNote.trim()}",
                    color = secondaryColor,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp)
                )
            }
        }

        if (!compact) {
            IconButton(
                onClick = onRefreshClick,
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.MyLocation,
                    contentDescription = "Refresh GPS",
                    tint = accentColor,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
