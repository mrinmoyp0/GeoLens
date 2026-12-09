package com.gpsmapcamera.app.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.os.Build
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

enum class LensRole(val displayName: String, val sortOrder: Int) {
    ULTRA_WIDE("Ultra-Wide", 0),
    PRIMARY("Primary", 1),
    TELEPHOTO("Telephoto", 2),
    FRONT("Front", 3)
}

data class RawLensDescriptor(
    val cameraId: String,
    val physicalCameraId: String? = null,
    val lensFacing: Int,
    val focalLengthMm: Float,
    val sensorWidthMm: Float,
    val sensorHeightMm: Float,
    val minFocusDistanceDiopters: Float = 0f,
    val intrinsicZoomRatio: Float = 1.0f,
    val minZoomRatio: Float = 1.0f,
    val maxZoomRatio: Float = 4.0f,
    val isLogicalMultiCamera: Boolean = false
)

data class CameraLensProfile(
    val id: String,
    val role: LensRole,
    val cameraId: String,
    val physicalCameraId: String?,
    val isVirtualZoomStop: Boolean,
    val equivalent35mm: Float,
    val nominalZoom: Float,
    val minHardwareZoom: Float,
    val maxHardwareZoom: Float,
    val shortLabel: String,
    val detailLabel: String
)

data class ZoomSwitchPlan(
    val targetLens: CameraLensProfile,
    val hardwareZoomRatio: Float,
    val effectiveZoomRatio: Float,
    val requiresRebind: Boolean
)

/**
 * Logarithmic zoom slider math matching Apple Camera's even-feel zoom dial across wide/primary/tele.
 */
object ZoomScaleMath {
    fun zoomToFraction(zoom: Float, minZoom: Float, maxZoom: Float): Float {
        val lo = minZoom.coerceAtLeast(0.2f)
        val hi = maxZoom.coerceAtLeast(lo + 0.05f)
        val clamped = zoom.coerceIn(lo, hi)
        return (ln((clamped / lo).toDouble()) / ln((hi / lo).toDouble())).toFloat().coerceIn(0f, 1f)
    }

    fun fractionToZoom(fraction: Float, minZoom: Float, maxZoom: Float): Float {
        val lo = minZoom.coerceAtLeast(0.2f)
        val hi = maxZoom.coerceAtLeast(lo + 0.05f)
        val t = fraction.coerceIn(0f, 1f).toDouble()
        return (lo * (hi / lo).toDouble().pow(t)).toFloat().coerceIn(lo, hi)
    }
}

/**
 * Discovers Ultra-Wide, Primary, and Telephoto lenses via CameraX 1.7 + Camera2 characteristics,
 * and resolves automatic lens switching when zooming in or out.
 */
object CameraLensClassifier {

    fun compute35mmEquivalent(
        focalLengthMm: Float,
        sensorWidthMm: Float,
        sensorHeightMm: Float,
        intrinsicZoomRatio: Float
    ): Float {
        if (focalLengthMm > 0f && sensorWidthMm > 0f && sensorHeightMm > 0f) {
            val diag = hypot(sensorWidthMm.toDouble(), sensorHeightMm.toDouble()).toFloat()
            if (diag > 0.1f) {
                return (focalLengthMm * (43.27f / diag)).coerceIn(8f, 400f)
            }
        }
        return if (intrinsicZoomRatio > 0f && intrinsicZoomRatio != 1.0f) {
            (24f * intrinsicZoomRatio).coerceIn(8f, 400f)
        } else {
            24f
        }
    }

    fun formatZoomLabel(zoom: Float): String {
        val rounded = (zoom * 10f).roundToInt() / 10f
        return if (abs(rounded - rounded.roundToInt()) < 0.05f) {
            "${rounded.roundToInt()}x"
        } else {
            String.format(Locale.US, "%.1fx", rounded)
        }
    }

    fun classifyBackLenses(rawLenses: List<RawLensDescriptor>): List<CameraLensProfile> {
        val backRaw = rawLenses.filter { it.lensFacing == CameraSelector.LENS_FACING_BACK }
        if (backRaw.isEmpty()) return emptyList()

        val logicalBack = backRaw.filter { it.physicalCameraId == null }
        val primaryRaw = logicalBack.firstOrNull { abs(it.intrinsicZoomRatio - 1.0f) < 0.08f }
            ?: logicalBack.minByOrNull {
                val eq = compute35mmEquivalent(
                    it.focalLengthMm,
                    it.sensorWidthMm,
                    it.sensorHeightMm,
                    it.intrinsicZoomRatio
                )
                abs(eq - 25f)
            }
            ?: backRaw.first()

        val primaryEq = compute35mmEquivalent(
            primaryRaw.focalLengthMm,
            primaryRaw.sensorWidthMm,
            primaryRaw.sensorHeightMm,
            primaryRaw.intrinsicZoomRatio
        )

        val profiles = mutableListOf<CameraLensProfile>()
        val primaryProfile = CameraLensProfile(
            id = "${primaryRaw.cameraId}:logical",
            role = LensRole.PRIMARY,
            cameraId = primaryRaw.cameraId,
            physicalCameraId = null,
            isVirtualZoomStop = false,
            equivalent35mm = primaryEq,
            nominalZoom = 1.0f,
            minHardwareZoom = primaryRaw.minZoomRatio,
            maxHardwareZoom = primaryRaw.maxZoomRatio,
            shortLabel = "1x",
            detailLabel = "Primary • ${primaryEq.roundToInt()}mm"
        )
        profiles += primaryProfile

        // Prioritize standalone openable camera IDs before physical sub-cameras inside a logical camera
        val others = backRaw
            .filter { !(it.cameraId == primaryRaw.cameraId && it.physicalCameraId == null) }
            .sortedBy { it.physicalCameraId != null }

        var hasUltraWide = false
        val addedTeleZooms = mutableSetOf<Int>()

        for (item in others) {
            val eq35 = compute35mmEquivalent(
                item.focalLengthMm,
                item.sensorWidthMm,
                item.sensorHeightMm,
                item.intrinsicZoomRatio
            )
            val ratioToPrimary = if (item.intrinsicZoomRatio > 0f && item.intrinsicZoomRatio != 1.0f) {
                item.intrinsicZoomRatio
            } else {
                eq35 / primaryEq.coerceAtLeast(12f)
            }

            // Skip dedicated fixed-focus macro auxiliary sensors
            val isDedicatedMacroOnly = item.minFocusDistanceDiopters >= 7.5f &&
                ratioToPrimary in 0.78f..1.45f
            if (isDedicatedMacroOnly) continue

            val isUltraWide = ratioToPrimary < 0.85f || eq35 < 19.5f
            val isTelephoto = ratioToPrimary >= 1.45f || eq35 >= 38f

            when {
                isUltraWide && !hasUltraWide -> {
                    val uwZoom = ratioToPrimary.coerceIn(0.4f, 0.8f)
                    val coveredByLogicalHal = item.physicalCameraId != null && primaryRaw.minZoomRatio <= uwZoom + 0.12f
                    hasUltraWide = true
                    profiles += CameraLensProfile(
                        id = "${item.cameraId}:${item.physicalCameraId ?: "logical"}",
                        role = LensRole.ULTRA_WIDE,
                        cameraId = if (coveredByLogicalHal) primaryRaw.cameraId else item.cameraId,
                        physicalCameraId = if (coveredByLogicalHal) null else item.physicalCameraId,
                        isVirtualZoomStop = coveredByLogicalHal,
                        equivalent35mm = eq35,
                        nominalZoom = uwZoom,
                        minHardwareZoom = if (coveredByLogicalHal) primaryRaw.minZoomRatio else item.minZoomRatio,
                        maxHardwareZoom = if (coveredByLogicalHal) primaryRaw.maxZoomRatio else item.maxZoomRatio,
                        shortLabel = formatZoomLabel(uwZoom),
                        detailLabel = "Ultra-Wide • ${eq35.roundToInt()}mm"
                    )
                }
                isTelephoto -> {
                    val snappedTele = snapTeleZoom(ratioToPrimary)
                    val bucket = (snappedTele * 10f).roundToInt()
                    if (addedTeleZooms.add(bucket)) {
                        // Never bypass a dedicated telephoto lens via HAL-only logical zoom:
                        // OEM logical HALs frequently stay on 1x digital crop unless explicitly switched.
                        val teleMaxHw = if (item.physicalCameraId != null) {
                            (item.maxZoomRatio / snappedTele).coerceAtLeast(2.5f)
                        } else {
                            item.maxZoomRatio.coerceAtLeast(2.0f)
                        }
                        profiles += CameraLensProfile(
                            id = "${item.cameraId}:${item.physicalCameraId ?: "logical"}",
                            role = LensRole.TELEPHOTO,
                            cameraId = item.cameraId,
                            physicalCameraId = item.physicalCameraId,
                            isVirtualZoomStop = false,
                            equivalent35mm = eq35,
                            nominalZoom = snappedTele,
                            minHardwareZoom = 1.0f.coerceAtLeast(item.minZoomRatio),
                            maxHardwareZoom = teleMaxHw,
                            shortLabel = formatZoomLabel(snappedTele),
                            detailLabel = "Telephoto • ${eq35.roundToInt()}mm"
                        )
                    }
                }
            }
        }

        if (!hasUltraWide && primaryRaw.minZoomRatio < 0.85f) {
            val uwZoom = ((primaryRaw.minZoomRatio * 10f).roundToInt() / 10f).coerceIn(0.4f, 0.8f)
            profiles += CameraLensProfile(
                id = "${primaryRaw.cameraId}:hal_uw",
                role = LensRole.ULTRA_WIDE,
                cameraId = primaryRaw.cameraId,
                physicalCameraId = null,
                isVirtualZoomStop = true,
                equivalent35mm = primaryEq * uwZoom,
                nominalZoom = uwZoom,
                minHardwareZoom = primaryRaw.minZoomRatio,
                maxHardwareZoom = primaryRaw.maxZoomRatio,
                shortLabel = formatZoomLabel(uwZoom),
                detailLabel = "Ultra-Wide • ${(primaryEq * uwZoom).roundToInt()}mm"
            )
        }

        return profiles.sortedWith(
            compareBy<CameraLensProfile> { it.role.sortOrder }.thenBy { it.nominalZoom }
        )
    }

    private fun snapTeleZoom(rawRatio: Float): Float {
        // Smartphone 3x optical tele lenses frequently report ~2.66x-3.25x native active FOV before crop;
        // preserve explicit 2.5x lenses below 2.66x while snapping ~2.66x-3.25x cleanly to 3.0x.
        if (rawRatio in 2.66f..3.25f) return 3.0f
        if (rawRatio in 2.26f..2.6599f) return 2.5f
        val candidates = floatArrayOf(1.5f, 2.0f, 3.5f, 4.0f, 5.0f, 8.0f, 10.0f)
        return candidates.minByOrNull { abs(it - rawRatio) } ?: ((rawRatio * 2f).roundToInt() / 2f)
    }

    fun planForZoom(
        desiredEffectiveZoom: Float,
        currentLens: CameraLensProfile,
        allBackLenses: List<CameraLensProfile>
    ): ZoomSwitchPlan {
        val primary = allBackLenses.firstOrNull { it.role == LensRole.PRIMARY } ?: currentLens
        val ultraWide = allBackLenses.firstOrNull { it.role == LensRole.ULTRA_WIDE }
        val teleports = allBackLenses.filter { it.role == LensRole.TELEPHOTO }.sortedBy { it.nominalZoom }

        val minGlobal = ultraWide?.nominalZoom ?: primary.minHardwareZoom
        val maxGlobal = (teleports.lastOrNull()?.let {
            if (it.isVirtualZoomStop) it.maxHardwareZoom else it.nominalZoom * it.maxHardwareZoom
        } ?: primary.maxHardwareZoom).coerceAtLeast(primary.maxHardwareZoom)
        val clampedZoom = desiredEffectiveZoom.coerceIn(minGlobal, maxGlobal)

        if (ultraWide != null) {
            val uwExitThreshold = if (currentLens.role == LensRole.ULTRA_WIDE) 1.04f else 0.92f
            if (clampedZoom < uwExitThreshold) {
                val hw = if (ultraWide.isVirtualZoomStop) {
                    clampedZoom.coerceIn(ultraWide.minHardwareZoom, ultraWide.maxHardwareZoom)
                } else {
                    (clampedZoom / ultraWide.nominalZoom).coerceIn(
                        ultraWide.minHardwareZoom,
                        ultraWide.maxHardwareZoom
                    )
                }
                val needsRebind = !ultraWide.isVirtualZoomStop && currentLens.id != ultraWide.id
                return ZoomSwitchPlan(
                    targetLens = ultraWide,
                    hardwareZoomRatio = hw,
                    effectiveZoomRatio = clampedZoom,
                    requiresRebind = needsRebind
                )
            }
        }

        val matchingTele = teleports.lastOrNull { tele ->
            val threshold = if (currentLens.id == tele.id) tele.nominalZoom * 0.88f else tele.nominalZoom
            clampedZoom >= threshold
        }
        if (matchingTele != null) {
            val hw = if (matchingTele.isVirtualZoomStop) {
                clampedZoom.coerceIn(matchingTele.minHardwareZoom, matchingTele.maxHardwareZoom)
            } else {
                (clampedZoom / matchingTele.nominalZoom).coerceIn(
                    matchingTele.minHardwareZoom,
                    matchingTele.maxHardwareZoom
                )
            }
            val needsRebind = !matchingTele.isVirtualZoomStop && currentLens.id != matchingTele.id
            return ZoomSwitchPlan(
                targetLens = matchingTele,
                hardwareZoomRatio = hw,
                effectiveZoomRatio = clampedZoom,
                requiresRebind = needsRebind
            )
        }

        val hw = clampedZoom.coerceIn(primary.minHardwareZoom, primary.maxHardwareZoom)
        val needsRebind = currentLens.id != primary.id && !currentLens.isVirtualZoomStop
        return ZoomSwitchPlan(
            targetLens = primary,
            hardwareZoomRatio = hw,
            effectiveZoomRatio = clampedZoom,
            requiresRebind = needsRebind
        )
    }

    private fun extractCroppedSensorSizeMm(chars: CameraCharacteristics): Pair<Float, Float> {
        val sensor = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            ?: return 0f to 0f
        val active = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val pixel = chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        if (active != null && pixel != null && pixel.width > 0 && pixel.height > 0 &&
            active.width() > 0 && active.height() > 0
        ) {
            val w = sensor.width * (active.width().toFloat() / pixel.width.toFloat())
            val h = sensor.height * (active.height().toFloat() / pixel.height.toFloat())
            return w to h
        }
        return sensor.width to sensor.height
    }

    fun probeDeviceLenses(
        context: Context,
        provider: ProcessCameraProvider
    ): Pair<List<CameraLensProfile>, CameraLensProfile?> {
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        val raw = mutableListOf<RawLensDescriptor>()
        var frontProfile: CameraLensProfile? = null

        val seenKeys = mutableSetOf<String>()
        val seenLogicalIds = mutableSetOf<String>()
        for (info in provider.availableCameraInfos) {
            val camId = runCatching { Camera2Interop.getCameraId(info) }.getOrNull() ?: continue
            val chars = runCatching { Camera2Interop.getCameraCharacteristics(info) }.getOrNull() ?: continue
            val facing = info.lensFacing
            val zoom = info.zoomState.value
            val minZ = zoom?.minZoomRatio ?: 1.0f
            val maxZ = zoom?.maxZoomRatio ?: 4.0f
            val focal = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 4.5f
            val (sensorW, sensorH) = extractCroppedSensorSizeMm(chars)
            val minFocus = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            val intrinsic = info.intrinsicZoomRatio.let {
                if (it <= 0f || it.isNaN()) 1.0f else it
            }

            if (facing == CameraSelector.LENS_FACING_FRONT) {
                if (frontProfile == null) {
                    val eq = compute35mmEquivalent(focal, sensorW, sensorH, 1.0f)
                    frontProfile = CameraLensProfile(
                        id = "$camId:front",
                        role = LensRole.FRONT,
                        cameraId = camId,
                        physicalCameraId = null,
                        isVirtualZoomStop = false,
                        equivalent35mm = eq,
                        nominalZoom = 1.0f,
                        minHardwareZoom = minZ,
                        maxHardwareZoom = maxZ,
                        shortLabel = "1x",
                        detailLabel = "Front • ${eq.roundToInt()}mm"
                    )
                }
                continue
            }

            if (facing != CameraSelector.LENS_FACING_BACK) continue

            seenLogicalIds.add(camId)
            if (seenKeys.add("$camId:logical")) {
                raw += RawLensDescriptor(
                    cameraId = camId,
                    physicalCameraId = null,
                    lensFacing = facing,
                    focalLengthMm = focal,
                    sensorWidthMm = sensorW,
                    sensorHeightMm = sensorH,
                    minFocusDistanceDiopters = minFocus,
                    intrinsicZoomRatio = intrinsic,
                    minZoomRatio = minZ,
                    maxZoomRatio = maxZ,
                    isLogicalMultiCamera = info.isLogicalMultiCameraSupported
                )
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && info.isLogicalMultiCameraSupported) {
                val physInfosById = info.physicalCameraInfos.mapNotNull { physInfo ->
                    val pid = runCatching { Camera2Interop.getCameraId(physInfo) }.getOrNull()
                    if (pid != null) pid to physInfo else null
                }.toMap()

                val allPhysIds = linkedSetOf<String>().apply {
                    addAll(physInfosById.keys)
                    runCatching { chars.physicalCameraIds }.getOrNull()?.let { addAll(it) }
                }

                for (physId in allPhysIds) {
                    val physInfo = physInfosById[physId]
                    val physChars = runCatching {
                        cameraManager?.getCameraCharacteristics(physId)
                            ?: physInfo?.let { Camera2Interop.getCameraCharacteristics(it) }
                    }.getOrNull() ?: continue
                    if (seenKeys.add("$camId:$physId")) {
                        val pFocal = physChars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 4.5f
                        val (pSensorW, pSensorH) = extractCroppedSensorSizeMm(physChars)
                        val pFocus = physChars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
                        val pIntrinsic = physInfo?.intrinsicZoomRatio?.let {
                            if (it <= 0f || it.isNaN()) 1.0f else it
                        } ?: 1.0f
                        raw += RawLensDescriptor(
                            cameraId = camId,
                            physicalCameraId = physId,
                            lensFacing = facing,
                            focalLengthMm = pFocal,
                            sensorWidthMm = pSensorW,
                            sensorHeightMm = pSensorH,
                            minFocusDistanceDiopters = pFocus,
                            intrinsicZoomRatio = pIntrinsic,
                            minZoomRatio = 1.0f,
                            maxZoomRatio = maxZ,
                            isLogicalMultiCamera = false
                        )
                    }
                }
            }
        }

        // Also probe standalone backward-compatible back camera IDs exposed by CameraManager
        // (some OEMs list discrete telephoto/ultra-wide IDs in cameraIdList outside default CameraInfos)
        if (cameraManager != null) {
            val idList = runCatching { cameraManager.cameraIdList }.getOrNull().orEmpty()
            for (camId in idList) {
                if (camId in seenLogicalIds) continue
                val chars = runCatching { cameraManager.getCameraCharacteristics(camId) }.getOrNull() ?: continue
                if (chars.get(CameraCharacteristics.LENS_FACING) != CameraMetadata.LENS_FACING_BACK) continue
                val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: continue
                if (CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE !in caps) continue
                val selector = Camera2Interop.getCameraSelectorFromCameraId(camId)
                val openableByCameraX = runCatching { provider.hasCamera(selector) }.getOrDefault(false)
                if (!openableByCameraX) continue

                if (seenKeys.add("$camId:logical")) {
                    val focal = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 4.5f
                    val (sensorW, sensorH) = extractCroppedSensorSizeMm(chars)
                    val minFocus = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
                    val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
                    } else null
                    val maxDigital = chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 4.0f
                    raw += RawLensDescriptor(
                        cameraId = camId,
                        physicalCameraId = null,
                        lensFacing = CameraSelector.LENS_FACING_BACK,
                        focalLengthMm = focal,
                        sensorWidthMm = sensorW,
                        sensorHeightMm = sensorH,
                        minFocusDistanceDiopters = minFocus,
                        intrinsicZoomRatio = 1.0f,
                        minZoomRatio = zoomRange?.lower ?: 1.0f,
                        maxZoomRatio = zoomRange?.upper ?: maxDigital,
                        isLogicalMultiCamera = false
                    )
                }
            }
        }

        return classifyBackLenses(raw) to frontProfile
    }

    fun selectorFor(profile: CameraLensProfile): CameraSelector {
        return if (profile.physicalCameraId != null) {
            CameraSelector.Builder()
                .addCameraFilter(Camera2Interop.getCameraFilterFromCameraId(profile.cameraId))
                .setPhysicalCameraId(profile.physicalCameraId)
                .build()
        } else {
            Camera2Interop.getCameraSelectorFromCameraId(profile.cameraId)
        }
    }
}
