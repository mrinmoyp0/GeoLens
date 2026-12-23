package com.gpsmapcamera.app.stamp

import android.content.Context
import com.gpsmapcamera.app.BuildConfig
import com.gpsmapcamera.app.location.CoordFormatOption
import com.gpsmapcamera.app.location.MapTypeOption
import com.gpsmapcamera.app.location.StampTemplate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PhotoResolutionOption(
    val label: String,
    val shortLabel: String,
    val targetWidth: Int,
    val targetHeight: Int
) {
    MAX("Maximum (Full Sensor)", "Max", 0, 0),
    MP_12("High (12 MP • 4000×3000)", "12 MP", 4000, 3000),
    MP_8("Standard (8 MP • 3264×2448)", "8 MP", 3264, 2448),
    MP_4("Compact (4 MP • 2304×1728)", "4 MP", 2304, 1728)
}

enum class VideoResolutionOption(val label: String, val shortLabel: String) {
    UHD_4K("4K UHD (2160p)", "4K"),
    FHD_1080P("Full HD (1080p)", "1080p"),
    HD_720P("HD (720p)", "720p"),
    SD_480P("SD (480p)", "480p")
}

enum class AspectRatioOption(val label: String, val shortLabel: String) {
    RATIO_3_4("3:4 Standard", "3:4"),
    RATIO_9_16("9:16 Wide", "9:16"),
    RATIO_1_1("1:1 Square", "1:1"),
    FULL("Full Screen", "Full")
}

enum class VideoFpsOption(val label: String, val shortLabel: String, val targetFps: Int) {
    AUTO("Auto", "Auto", 0),
    FPS_24("24 fps (Cinema)", "24", 24),
    FPS_30("30 fps (Standard)", "30", 30),
    FPS_60("60 fps (Smooth)", "60", 60)
}

enum class CaptureQualityMode(val label: String, val shortLabel: String) {
    PRO_MULTI_FRAME("Multi-Frame Clarity Burst (Default)", "Burst"),
    OEM_EXTENSIONS("Stock Camera ISP (OEM Extensions)", "Stock"),
    FAST_HQ_STILL("Fast High-Quality Still", "Fast HQ")
}

data class StampConfig(
    val template: StampTemplate = StampTemplate.DARK_GLASS,
    val mapType: MapTypeOption = MapTypeOption.SATELLITE,
    val coordFormat: CoordFormatOption = CoordFormatOption.DMS,
    val photoResolution: PhotoResolutionOption = PhotoResolutionOption.MAX,
    val videoResolution: VideoResolutionOption = VideoResolutionOption.FHD_1080P,
    val aspectRatio: AspectRatioOption = AspectRatioOption.RATIO_3_4,
    val videoFps: VideoFpsOption = VideoFpsOption.AUTO,
    val captureQualityMode: CaptureQualityMode = CaptureQualityMode.PRO_MULTI_FRAME,
    val hdrEnabled: Boolean = false,
    val showMapThumbnail: Boolean = true,
    val showAddress: Boolean = true,
    val showCoordinates: Boolean = true,
    val showPlusCode: Boolean = true,
    val showTimestamp: Boolean = true,
    val showAltitudeAndAccuracy: Boolean = true,
    val showCompassAndSpeed: Boolean = true,
    val customNote: String = "",
    val runtimeGoogleApiKey: String = ""
) {
    val effectiveGoogleApiKey: String
        get() = runtimeGoogleApiKey.trim().ifBlank { BuildConfig.MAPS_API_KEY.trim() }
}

class StampPrefsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("geolens_camera_prefs", Context.MODE_PRIVATE)
    private val _config = MutableStateFlow(load())
    val config: StateFlow<StampConfig> = _config.asStateFlow()

    private fun load(): StampConfig {
        val template = runCatching {
            StampTemplate.valueOf(prefs.getString("template", StampTemplate.DARK_GLASS.name)!!)
        }.getOrDefault(StampTemplate.DARK_GLASS)
        val mapType = runCatching {
            MapTypeOption.valueOf(prefs.getString("map_type", MapTypeOption.SATELLITE.name)!!)
        }.getOrDefault(MapTypeOption.SATELLITE)
        val coordFmt = runCatching {
            CoordFormatOption.valueOf(prefs.getString("coord_fmt", CoordFormatOption.DMS.name)!!)
        }.getOrDefault(CoordFormatOption.DMS)
        val photoRes = runCatching {
            PhotoResolutionOption.valueOf(prefs.getString("photo_res", PhotoResolutionOption.MAX.name)!!)
        }.getOrDefault(PhotoResolutionOption.MAX)
        val videoRes = runCatching {
            VideoResolutionOption.valueOf(prefs.getString("video_res", VideoResolutionOption.FHD_1080P.name)!!)
        }.getOrDefault(VideoResolutionOption.FHD_1080P)
        val aspectRatio = runCatching {
            AspectRatioOption.valueOf(prefs.getString("aspect_ratio", AspectRatioOption.RATIO_3_4.name)!!)
        }.getOrDefault(AspectRatioOption.RATIO_3_4)
        val videoFps = runCatching {
            VideoFpsOption.valueOf(prefs.getString("video_fps", VideoFpsOption.AUTO.name)!!)
        }.getOrDefault(VideoFpsOption.AUTO)
        val qualityMode = runCatching {
            CaptureQualityMode.valueOf(
                prefs.getString("capture_quality_mode", CaptureQualityMode.PRO_MULTI_FRAME.name)!!
            )
        }.getOrDefault(CaptureQualityMode.PRO_MULTI_FRAME)

        return StampConfig(
            template = template,
            mapType = mapType,
            coordFormat = coordFmt,
            photoResolution = photoRes,
            videoResolution = videoRes,
            aspectRatio = aspectRatio,
            videoFps = videoFps,
            captureQualityMode = qualityMode,
            hdrEnabled = prefs.getBoolean("hdr_enabled", false),
            showMapThumbnail = prefs.getBoolean("show_map", true),
            showAddress = prefs.getBoolean("show_address", true),
            showCoordinates = prefs.getBoolean("show_coords", true),
            showPlusCode = prefs.getBoolean("show_plus_code", true),
            showTimestamp = prefs.getBoolean("show_timestamp", true),
            showAltitudeAndAccuracy = prefs.getBoolean("show_alt_acc", true),
            showCompassAndSpeed = prefs.getBoolean("show_compass_speed", true),
            customNote = prefs.getString("custom_note", "").orEmpty(),
            runtimeGoogleApiKey = prefs.getString("runtime_maps_key", "").orEmpty()
        )
    }

    fun update(transform: (StampConfig) -> StampConfig) {
        val next = transform(_config.value)
        _config.value = next
        prefs.edit()
            .putString("template", next.template.name)
            .putString("map_type", next.mapType.name)
            .putString("coord_fmt", next.coordFormat.name)
            .putString("photo_res", next.photoResolution.name)
            .putString("video_res", next.videoResolution.name)
            .putString("aspect_ratio", next.aspectRatio.name)
            .putString("video_fps", next.videoFps.name)
            .putString("capture_quality_mode", next.captureQualityMode.name)
            .putBoolean("hdr_enabled", next.hdrEnabled)
            .putBoolean("show_map", next.showMapThumbnail)
            .putBoolean("show_address", next.showAddress)
            .putBoolean("show_coords", next.showCoordinates)
            .putBoolean("show_plus_code", next.showPlusCode)
            .putBoolean("show_timestamp", next.showTimestamp)
            .putBoolean("show_alt_acc", next.showAltitudeAndAccuracy)
            .putBoolean("show_compass_speed", next.showCompassAndSpeed)
            .putString("custom_note", next.customNote)
            .putString("runtime_maps_key", next.runtimeGoogleApiKey)
            .apply()
    }
}
