package com.gpsmapcamera.app.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.display.DisplayManager
import android.location.Location
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Range
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.DynamicRange
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.gpsmapcamera.app.location.LocationSnapshot
import com.gpsmapcamera.app.stamp.AspectRatioOption
import com.gpsmapcamera.app.stamp.CaptureQualityMode
import com.gpsmapcamera.app.stamp.CapturedMediaResult
import com.gpsmapcamera.app.stamp.PhotoResolutionOption
import com.gpsmapcamera.app.stamp.PhotoStampProcessor
import com.gpsmapcamera.app.stamp.StampConfig
import com.gpsmapcamera.app.stamp.VideoFpsOption
import com.gpsmapcamera.app.stamp.VideoResolutionOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt

enum class CaptureMode {
    PHOTO,
    VIDEO
}

enum class FlashSetting(val label: String) {
    OFF("Off"),
    ON("On"),
    AUTO("Auto")
}

data class CameraUiState(
    val captureMode: CaptureMode = CaptureMode.PHOTO,
    val lensFacing: Int = CameraSelector.LENS_FACING_BACK,
    val flashSetting: FlashSetting = FlashSetting.OFF,
    val hasFlashUnit: Boolean = false,
    val isRecording: Boolean = false,
    val isCapturingPhoto: Boolean = false,
    val processingPhotoCount: Int = 0,
    val captureShutterCount: Long = 0L,
    val recordingDurationSec: Long = 0L,
    val zoomRatio: Float = 1f,
    val effectiveZoomRatio: Float = 1f,
    val minZoomRatio: Float = 1f,
    val maxZoomRatio: Float = 4f,
    val globalMinZoom: Float = 1f,
    val globalMaxZoom: Float = 4f,
    val backLenses: List<CameraLensProfile> = emptyList(),
    val activeLens: CameraLensProfile? = null,
    val activeLensLabel: String = "Primary",
    val displayRotationDegrees: Int = 0,
    val physicalRotationDegrees: Int = 0,
    val activeResolutionLabel: String = "",
    val activeFpsLabel: String = "Auto",
    val supportedVideoFps: List<Int> = listOf(24, 30, 60),
    val isHdrActive: Boolean = false,
    val hdrModeLabel: String = "Off",
    val isExposureSupported: Boolean = false,
    val exposureIndex: Int = 0,
    val exposureMinIndex: Int = 0,
    val exposureMaxIndex: Int = 0,
    val exposureStepEv: Float = 0f,
    val cameraServiceLabel: String = "Native Camera2",
    val videoOverlayActive: Boolean = true,
    val errorMessage: String? = null
)

/**
 * Native Android Camera2/CameraX service controller managing multi-lens detection
 * (Ultra-Wide, Primary, Telephoto), zoom-driven camera switching, live rotation sync,
 * configurable photo/video resolution, and real-time OpenGL video OverlayEffect.
 */
class NativeCameraController(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(CameraUiState())
    val state: StateFlow<CameraUiState> = _state.asStateFlow()

    private var cameraProvider: ProcessCameraProvider? = null
    private var boundCamera: Camera? = null
    private var previewUseCase: Preview? = null
    private var imageCaptureUseCase: ImageCapture? = null
    private var videoCaptureUseCase: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null

    private var previewViewRef: PreviewView? = null
    private var lifecycleOwnerRef: LifecycleOwner? = null
    private var videoOverlayBlockedByDevice = false

    private var photoResolutionSetting: PhotoResolutionOption = PhotoResolutionOption.MAX
    private var videoResolutionSetting: VideoResolutionOption = VideoResolutionOption.FHD_1080P
    private var aspectRatioSetting: AspectRatioOption = AspectRatioOption.RATIO_3_4
    private var videoFpsSetting: VideoFpsOption = VideoFpsOption.AUTO
    private var hdrSetting: Boolean = false
    private var captureQualitySetting: CaptureQualityMode = CaptureQualityMode.PRO_MULTI_FRAME

    private val perfProfile: PerformanceProfile = DevicePerformanceTier.profile(context)

    private var extensionsManager: ExtensionsManager? = null
    private var activePhotoUsingExtensions: Boolean = false
    private var activeExtensionLabel: String? = null
    private val unsupportedExtensionLensIds = mutableSetOf<String>()

    private var hasProbedLenses = false
    private var backLenses: List<CameraLensProfile> = emptyList()
    private var frontLens: CameraLensProfile? = null
    private var currentBackLens: CameraLensProfile? = null
    private var latestStampSnapshot: LocationSnapshot = LocationSnapshot()
    private var latestStampMapBitmap: Bitmap? = null
    private var latestStampConfig: StampConfig = StampConfig()
    private var pendingHardwareZoom: Float = 1f
    @Volatile
    private var targetEffectiveZoom: Float = 1f
    @Volatile
    private var targetExposureFrac: Float = 0.5f
    private var lastLensSwitchTimeMs: Long = 0L
    private var deferredZoomJob: Job? = null
    private val unsupportedPhysicalTeleIds = mutableSetOf<String>()

    private var currentDisplayRotation: Int = Surface.ROTATION_0
    private var currentPhysicalRotation: Int = Surface.ROTATION_0
    private val photoSaveMutex = Mutex()

    private val displayManager: DisplayManager? =
        context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            syncDisplayRotation()
        }
    }

    private val overlayManager = VideoOverlayEffectManager { throwable ->
        scope.launch {
            if (!videoOverlayBlockedByDevice) {
                videoOverlayBlockedByDevice = true
                _state.value = _state.value.copy(
                    videoOverlayActive = false,
                    errorMessage = "Video GL overlay fallback active: ${throwable.localizedMessage ?: "GPU surface error"}"
                )
                rebind()
            }
        }
    }

    private val orientationListener = object : OrientationEventListener(context) {
        override fun onOrientationChanged(orientation: Int) {
            if (orientation == ORIENTATION_UNKNOWN) return
            // Hysteresis buffer around 45/135/225/315 deg prevents false 90-deg flips when shooting upward/downward
            val nextRot = when (currentPhysicalRotation) {
                Surface.ROTATION_0 -> when (orientation) {
                    in 58..134 -> Surface.ROTATION_270
                    in 135..224 -> Surface.ROTATION_180
                    in 225..302 -> Surface.ROTATION_90
                    else -> Surface.ROTATION_0
                }
                Surface.ROTATION_90 -> when (orientation) {
                    in 212..328 -> Surface.ROTATION_90
                    in 122..211 -> Surface.ROTATION_180
                    in 329..359, in 0..44 -> Surface.ROTATION_0
                    else -> Surface.ROTATION_270
                }
                Surface.ROTATION_180 -> when (orientation) {
                    in 122..238 -> Surface.ROTATION_180
                    in 58..121 -> Surface.ROTATION_270
                    in 239..302 -> Surface.ROTATION_90
                    else -> Surface.ROTATION_0
                }
                Surface.ROTATION_270 -> when (orientation) {
                    in 32..148 -> Surface.ROTATION_270
                    in 149..238 -> Surface.ROTATION_180
                    in 316..359, in 0..31 -> Surface.ROTATION_0
                    else -> Surface.ROTATION_90
                }
                else -> Surface.ROTATION_0
            }
            if (nextRot != currentPhysicalRotation) {
                currentPhysicalRotation = nextRot
                imageCaptureUseCase?.targetRotation = nextRot
                if (!_state.value.isRecording) {
                    videoCaptureUseCase?.targetRotation = nextRot
                }
                _state.value = _state.value.copy(
                    physicalRotationDegrees = surfaceRotationToDegrees(nextRot)
                )
            }
            syncDisplayRotation()
        }
    }

    fun startOrientationTracking() {
        if (orientationListener.canDetectOrientation()) {
            orientationListener.enable()
        }
        displayManager?.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
    }

    fun stopOrientationTracking() {
        orientationListener.disable()
        runCatching { displayManager?.unregisterDisplayListener(displayListener) }
    }

    fun syncDisplayRotation() {
        val pv = previewViewRef ?: return
        val rot = pv.display?.rotation ?: return
        if (rot != currentDisplayRotation) {
            currentDisplayRotation = rot
            previewUseCase?.targetRotation = rot
            _state.value = _state.value.copy(
                displayRotationDegrees = surfaceRotationToDegrees(rot)
            )
        }
    }

    fun updateStampState(snapshot: LocationSnapshot, mapBitmap: Bitmap?, config: StampConfig) {
        latestStampSnapshot = snapshot
        latestStampMapBitmap = mapBitmap
        latestStampConfig = config
        if (_state.value.captureMode == CaptureMode.VIDEO || activeRecording != null) {
            overlayManager.updateState(snapshot, mapBitmap, config)
        }
    }

    fun updateCaptureSettings(
        photoResolution: PhotoResolutionOption,
        videoResolution: VideoResolutionOption,
        aspectRatio: AspectRatioOption,
        videoFps: VideoFpsOption,
        hdrEnabled: Boolean,
        captureQualityMode: CaptureQualityMode = CaptureQualityMode.PRO_MULTI_FRAME
    ) {
        val aspectChanged = aspectRatio != aspectRatioSetting
        val resChanged = photoResolution != photoResolutionSetting || videoResolution != videoResolutionSetting
        val fpsChanged = videoFps != videoFpsSetting && _state.value.captureMode == CaptureMode.VIDEO
        val hdrChanged = hdrEnabled != hdrSetting
        val qualityChanged = captureQualityMode != captureQualitySetting

        photoResolutionSetting = photoResolution
        videoResolutionSetting = videoResolution
        aspectRatioSetting = aspectRatio
        videoFpsSetting = videoFps
        hdrSetting = hdrEnabled
        captureQualitySetting = captureQualityMode

        _state.value = _state.value.copy(
            isHdrActive = hdrEnabled,
            hdrModeLabel = when {
                !hdrEnabled -> "Off"
                _state.value.captureMode == CaptureMode.VIDEO -> "HDR"
                else -> "Smart HDR"
            }
        )

        val needsRebind = resChanged || aspectChanged || fpsChanged ||
            (qualityChanged && _state.value.captureMode == CaptureMode.PHOTO) ||
            (hdrChanged && (_state.value.captureMode == CaptureMode.VIDEO || captureQualityMode == CaptureQualityMode.OEM_EXTENSIONS))
        if (needsRebind) {
            postRebindAfterLayout()
        }
    }

    private fun postRebindAfterLayout() {
        val pv = previewViewRef
        if (pv != null) {
            pv.post {
                if (!_state.value.isRecording && !_state.value.isCapturingPhoto && cameraProvider != null) {
                    rebind()
                }
            }
        } else if (!_state.value.isRecording && !_state.value.isCapturingPhoto && cameraProvider != null) {
            rebind()
        }
    }

    private fun isWideAspectOption(option: AspectRatioOption): Boolean =
        option == AspectRatioOption.RATIO_9_16 || option == AspectRatioOption.FULL

    fun unbindPreviewWhenHidden() {
        deferredZoomJob?.cancel()
        if (_state.value.isRecording || _state.value.isCapturingPhoto) return
        previewViewRef = null
        lifecycleOwnerRef = null
        boundCamera = null
        cameraProvider?.unbindAll()
    }

    fun bind(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        lifecycleOwnerRef = lifecycleOwner
        previewViewRef = previewView

        previewView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            syncDisplayRotation()
        }

        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            val provider = future.get()
            cameraProvider = provider

            if (extensionsManager == null) {
                runCatching {
                    val extFuture = ExtensionsManager.getInstanceAsync(context, provider)
                    extFuture.addListener({
                        extensionsManager = runCatching { extFuture.get() }.getOrNull()
                        if (extensionsManager != null &&
                            captureQualitySetting == CaptureQualityMode.OEM_EXTENSIONS &&
                            _state.value.captureMode == CaptureMode.PHOTO
                        ) {
                            postRebindAfterLayout()
                        }
                    }, ContextCompat.getMainExecutor(context))
                }
            }

            if (hasProbedLenses) {
                if (lifecycleOwnerRef === lifecycleOwner && previewViewRef === previewView) {
                    previewView.post {
                        syncDisplayRotation()
                        rebind()
                    }
                }
                return@addListener
            }

            scope.launch {
                val (detectedBack, detectedFront) = withContext(Dispatchers.Default) {
                    CameraLensClassifier.probeDeviceLenses(context, provider)
                }
                val primaryMaxZoom = detectedBack.firstOrNull { it.role == LensRole.PRIMARY }?.maxHardwareZoom ?: 10f
                val sanitizedBack = detectedBack.map { lens ->
                    if (lens.role == LensRole.TELEPHOTO && lens.id in unsupportedPhysicalTeleIds) {
                        lens.copy(
                            physicalCameraId = null,
                            isVirtualZoomStop = true,
                            minHardwareZoom = 1.0f,
                            maxHardwareZoom = primaryMaxZoom.coerceAtLeast(lens.nominalZoom)
                        )
                    } else {
                        lens
                    }
                }
                backLenses = sanitizedBack
                frontLens = detectedFront
                hasProbedLenses = true

                if (currentBackLens == null) {
                    currentBackLens = sanitizedBack.firstOrNull { it.role == LensRole.PRIMARY }
                        ?: sanitizedBack.firstOrNull()
                    targetEffectiveZoom = currentBackLens?.nominalZoom ?: 1f
                } else {
                    currentBackLens = sanitizedBack.firstOrNull { it.id == currentBackLens?.id }
                        ?: sanitizedBack.firstOrNull { it.role == LensRole.PRIMARY }
                }
                val globalMin = sanitizedBack.minOfOrNull { minOf(it.nominalZoom, it.minHardwareZoom) } ?: 1f
                val globalMax = sanitizedBack.maxOfOrNull {
                    if (it.isVirtualZoomStop) it.maxHardwareZoom else it.nominalZoom * it.maxHardwareZoom
                }?.coerceAtLeast(4f) ?: 4f

                _state.value = _state.value.copy(
                    backLenses = sanitizedBack,
                    activeLens = currentBackLens,
                    globalMinZoom = globalMin,
                    globalMaxZoom = globalMax
                )

                if (lifecycleOwnerRef === lifecycleOwner && previewViewRef === previewView) {
                    previewView.post {
                        syncDisplayRotation()
                        rebind()
                    }
                }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun setCaptureMode(mode: CaptureMode) {
        if (_state.value.isRecording || _state.value.captureMode == mode) return
        _state.value = _state.value.copy(captureMode = mode, errorMessage = null)
        postRebindAfterLayout()
    }

    fun toggleLens() {
        if (_state.value.isRecording) return
        deferredZoomJob?.cancel()
        val next = if (_state.value.lensFacing == CameraSelector.LENS_FACING_BACK) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        pendingHardwareZoom = 1.0f
        targetEffectiveZoom = if (next == CameraSelector.LENS_FACING_BACK) {
            currentBackLens?.nominalZoom ?: 1.0f
        } else {
            1.0f
        }
        _state.value = _state.value.copy(lensFacing = next, errorMessage = null)
        rebind()
    }

    /**
     * Switches to a specific detected back camera lens (Ultra-Wide, Primary, or Telephoto).
     */
    fun selectBackLens(profile: CameraLensProfile) {
        if (_state.value.isRecording && !profile.isVirtualZoomStop) return
        deferredZoomJob?.cancel()
        targetEffectiveZoom = profile.nominalZoom
        _state.value = _state.value.copy(
            lensFacing = CameraSelector.LENS_FACING_BACK,
            errorMessage = null
        )

        if (profile.isVirtualZoomStop) {
            val primary = backLenses.firstOrNull { it.role == LensRole.PRIMARY } ?: profile
            val needsRebind = currentBackLens?.id != primary.id ||
                _state.value.lensFacing != CameraSelector.LENS_FACING_BACK
            currentBackLens = primary
            val hwZoom = profile.nominalZoom.coerceIn(primary.minHardwareZoom, primary.maxHardwareZoom)
            if (needsRebind) {
                pendingHardwareZoom = hwZoom
                rebind()
            } else {
                boundCamera?.cameraControl?.setZoomRatio(hwZoom)
            }
        } else {
            val needsRebind = currentBackLens?.id != profile.id
            currentBackLens = profile
            pendingHardwareZoom = 1.0f.coerceIn(profile.minHardwareZoom, profile.maxHardwareZoom)
            if (needsRebind) {
                lastLensSwitchTimeMs = System.currentTimeMillis()
                rebind()
            } else {
                boundCamera?.cameraControl?.setZoomRatio(pendingHardwareZoom)
            }
        }
    }

    fun zoomBy(scaleFactor: Float) {
        val cur = targetEffectiveZoom.takeIf { it > 0f } ?: _state.value.effectiveZoomRatio
        setEffectiveZoom(cur * scaleFactor)
    }

    fun dragZoomByFraction(deltaFraction: Float) {
        val lo = _state.value.globalMinZoom
        val hi = _state.value.globalMaxZoom
        val cur = targetEffectiveZoom.coerceIn(lo, hi)
        val nextFrac = (ZoomScaleMath.zoomToFraction(cur, lo, hi) + deltaFraction).coerceIn(0f, 1f)
        setEffectiveZoom(ZoomScaleMath.fractionToZoom(nextFrac, lo, hi))
    }

    /**
     * Smoothly zooms in or out across the full device zoom range, automatically switching physical
     * cameras (Ultra-Wide <-> Primary <-> Telephoto) when crossing lens boundaries.
     */
    fun setEffectiveZoom(desiredEffectiveZoom: Float, fromExplicitStep: Boolean = false) {
        val camera = boundCamera ?: return
        if (_state.value.lensFacing == CameraSelector.LENS_FACING_FRONT) {
            val clamped = desiredEffectiveZoom.coerceIn(_state.value.minZoomRatio, _state.value.maxZoomRatio)
            targetEffectiveZoom = clamped
            camera.cameraControl.setZoomRatio(clamped)
            return
        }

        val active = currentBackLens ?: return
        val clamped = desiredEffectiveZoom.coerceIn(_state.value.globalMinZoom, _state.value.globalMaxZoom)
        targetEffectiveZoom = clamped
        val plan = CameraLensClassifier.planForZoom(clamped, active, backLenses)

        if (plan.requiresRebind && !_state.value.isRecording) {
            val now = System.currentTimeMillis()
            if (fromExplicitStep || now - lastLensSwitchTimeMs >= 300L) {
                deferredZoomJob?.cancel()
                lastLensSwitchTimeMs = now
                currentBackLens = plan.targetLens
                pendingHardwareZoom = plan.hardwareZoomRatio
                rebind()
            } else {
                // Smoothly zoom on the active sensor while waiting for rebind cooldown,
                // and schedule an automatic lens switch as soon as cooldown expires.
                val curScale = if (active.isVirtualZoomStop || active.role == LensRole.PRIMARY) 1f else active.nominalZoom
                val tempHw = (clamped / curScale).coerceIn(_state.value.minZoomRatio, _state.value.maxZoomRatio)
                camera.cameraControl.setZoomRatio(tempHw)
                if (deferredZoomJob?.isActive != true) {
                    deferredZoomJob = scope.launch {
                        delay(320L)
                        if (!_state.value.isRecording && _state.value.lensFacing == CameraSelector.LENS_FACING_BACK) {
                            setEffectiveZoom(targetEffectiveZoom, fromExplicitStep = true)
                        }
                    }
                }
            }
        } else {
            deferredZoomJob?.cancel()
            val hw = plan.hardwareZoomRatio.coerceIn(_state.value.minZoomRatio, _state.value.maxZoomRatio)
            camera.cameraControl.setZoomRatio(hw)
        }
    }

    fun stepZoom(zoomIn: Boolean) {
        val cur = _state.value.effectiveZoomRatio
        val stops = buildZoomStops()
        val next = if (zoomIn) {
            stops.firstOrNull { it > cur + 0.08f } ?: (cur * 1.35f)
        } else {
            stops.lastOrNull { it < cur - 0.08f } ?: (cur / 1.35f)
        }
        setEffectiveZoom(next, fromExplicitStep = true)
    }

    private fun buildZoomStops(): List<Float> {
        val lensStops = backLenses.map { it.nominalZoom }
        val digitalStops = listOf(1.0f, 1.5f, 2.0f, 3.0f, 5.0f, 8.0f)
            .filter { it <= _state.value.globalMaxZoom }
        return (lensStops + digitalStops)
            .distinct()
            .sorted()
    }

    fun cycleFlash() {
        val next = when (_state.value.flashSetting) {
            FlashSetting.OFF -> FlashSetting.ON
            FlashSetting.ON -> if (_state.value.captureMode == CaptureMode.PHOTO) FlashSetting.AUTO else FlashSetting.OFF
            FlashSetting.AUTO -> FlashSetting.OFF
        }
        _state.value = _state.value.copy(flashSetting = next)
        applyFlashToBoundCamera()
    }

    fun focusAtPoint(x: Float, y: Float) {
        val previewView = previewViewRef ?: return
        val camera = boundCamera ?: return
        val point = previewView.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        )
            .setAutoCancelDuration(5, TimeUnit.SECONDS)
            .build()
        camera.cameraControl.startFocusAndMetering(action)
        // Reset EV bias cleanly to neutral (0) when focusing a new target (Apple Camera UX)
        if (_state.value.isExposureSupported && _state.value.exposureIndex != 0) {
            setExposureIndex(0)
        } else {
            targetExposureFrac = 0.5f
        }
    }

    fun setExposureIndex(index: Int) {
        val camera = boundCamera ?: return
        val exp = camera.cameraInfo.exposureState
        if (!exp.isExposureCompensationSupported) return
        val minIdx = exp.exposureCompensationRange.lower
        val maxIdx = exp.exposureCompensationRange.upper
        val clamped = index.coerceIn(minIdx, maxIdx)
        targetExposureFrac = exposureIndexToFraction(clamped, minIdx, maxIdx)
        _state.value = _state.value.copy(exposureIndex = clamped)
        camera.cameraControl.setExposureCompensationIndex(clamped)
    }

    fun adjustExposureByFraction(deltaFraction: Float) {
        val camera = boundCamera ?: return
        val exp = camera.cameraInfo.exposureState
        if (!exp.isExposureCompensationSupported) return
        val minIdx = exp.exposureCompensationRange.lower
        val maxIdx = exp.exposureCompensationRange.upper
        if (minIdx >= maxIdx) return

        val nextFrac = (targetExposureFrac + deltaFraction).coerceIn(0f, 1f)
        targetExposureFrac = nextFrac
        val mappedIdx = fractionToExposureIndex(nextFrac, minIdx, maxIdx)
        if (mappedIdx != _state.value.exposureIndex) {
            _state.value = _state.value.copy(exposureIndex = mappedIdx)
            camera.cameraControl.setExposureCompensationIndex(mappedIdx)
        }
    }

    fun clearError() {
        _state.value = _state.value.copy(errorMessage = null)
    }

    fun capturePhoto(
        snapshot: LocationSnapshot,
        mapBitmap: Bitmap?,
        config: StampConfig,
        targetAspectRatio: Float? = null,
        onComplete: (Result<CapturedMediaResult>) -> Unit
    ) {
        val capture = imageCaptureUseCase
        if (capture == null || _state.value.isCapturingPhoto) {
            onComplete(Result.failure(IllegalStateException("Camera not ready")))
            return
        }

        _state.value = _state.value.copy(isCapturingPhoto = true)
        val isFront = _state.value.lensFacing == CameraSelector.LENS_FACING_FRONT
        val captureStampTime = System.currentTimeMillis()
        val stampedSnapshot = snapshot.copy(timestampMillis = captureStampTime)
        val mapCopy = mapBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
            runCatching { bmp.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
        }

        val maxLongEdge = if (config.photoResolution == PhotoResolutionOption.MAX) {
            perfProfile.maxPhotoLongEdgeOnMaxSetting
        } else {
            0
        }

        val desiredBurstCount = when {
            activePhotoUsingExtensions -> 1
            config.captureQualityMode != CaptureQualityMode.PRO_MULTI_FRAME -> 1
            _state.value.flashSetting == FlashSetting.ON -> 1
            else -> perfProfile.burstFrameCount
        }

        scope.launch {
            val capturedFrames = ArrayList<ByteArray>(desiredBurstCount)
            var firstError: Throwable? = null

            for (frameIdx in 0 until desiredBurstCount) {
                val frameResult = captureSingleJpegBytes(capture)
                frameResult.onSuccess { bytes ->
                    capturedFrames.add(bytes)
                }.onFailure { err ->
                    if (firstError == null) firstError = err
                }
                if (capturedFrames.isEmpty()) break
            }

            if (capturedFrames.isEmpty()) {
                mapCopy?.recycle()
                val failErr = firstError ?: IllegalStateException("Capture failed")
                _state.value = _state.value.copy(
                    isCapturingPhoto = false,
                    errorMessage = failErr.localizedMessage ?: "Capture failed"
                )
                onComplete(Result.failure(failErr))
                return@launch
            }

            // Release shutter lock immediately after burst acquisition; alignment, merge, clarity & stamp run off-UI
            _state.value = _state.value.copy(
                isCapturingPhoto = false,
                processingPhotoCount = _state.value.processingPhotoCount + 1,
                captureShutterCount = _state.value.captureShutterCount + 1L
            )

            try {
                val result = photoSaveMutex.withLock {
                    PhotoStampProcessor.processAndSaveBurst(
                        context = context,
                        burstFrames = capturedFrames,
                        snapshot = stampedSnapshot,
                        mapBitmap = mapCopy,
                        config = config,
                        mirrorHorizontally = isFront,
                        targetAspectRatio = targetAspectRatio,
                        maxLongEdgePx = maxLongEdge
                    )
                }
                onComplete(result)
            } finally {
                mapCopy?.recycle()
                _state.value = _state.value.copy(
                    processingPhotoCount = (_state.value.processingPhotoCount - 1).coerceAtLeast(0)
                )
            }
        }
    }

    private suspend fun captureSingleJpegBytes(capture: ImageCapture): Result<ByteArray> =
        suspendCancellableCoroutine { cont ->
            capture.takePicture(
                ContextCompat.getMainExecutor(context),
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val rawJpeg = try {
                            PhotoStampProcessor.extractJpegBytes(image)
                        } finally {
                            runCatching { image.close() }
                        }
                        if (cont.isActive) cont.resume(Result.success(rawJpeg))
                    }

                    override fun onError(exception: ImageCaptureException) {
                        if (cont.isActive) cont.resume(Result.failure(exception))
                    }
                }
            )
        }

    @SuppressLint("MissingPermission")
    fun toggleVideoRecording(
        snapshot: LocationSnapshot,
        onFinished: (Result<CapturedMediaResult>) -> Unit
    ) {
        val existing = activeRecording
        if (existing != null) {
            existing.stop()
            return
        }

        val videoCapture = videoCaptureUseCase ?: run {
            onFinished(Result.failure(IllegalStateException("Video pipeline not ready")))
            return
        }

        overlayManager.markDirty()

        val now = System.currentTimeMillis()
        val displayName = "GEOLENS_VID_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(now))}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.DATE_TAKEN, now)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.Video.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MOVIES}/GeoLens"
                )
            }
        }

        val outputBuilder = MediaStoreOutputOptions.Builder(
            context.contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(values)

        if (snapshot.hasCoordinates) {
            val loc = Location("geolens").apply {
                latitude = snapshot.latitude!!
                longitude = snapshot.longitude!!
                snapshot.altitudeMeters?.let { altitude = it }
            }
            outputBuilder.setLocation(loc)
        }

        var pending = videoCapture.output.prepareRecording(context, outputBuilder.build())
        val hasAudio = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (hasAudio) {
            pending = pending.withAudioEnabled()
        }

        activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> {
                    _state.value = _state.value.copy(isRecording = true, recordingDurationSec = 0L)
                }
                is VideoRecordEvent.Status -> {
                    val secs = TimeUnit.NANOSECONDS.toSeconds(event.recordingStats.recordedDurationNanos)
                    _state.value = _state.value.copy(recordingDurationSec = secs)
                }
                is VideoRecordEvent.Finalize -> {
                    activeRecording = null
                    _state.value = _state.value.copy(isRecording = false, recordingDurationSec = 0L)
                    if (!event.hasError()) {
                        onFinished(
                            Result.success(
                                CapturedMediaResult(
                                    uri = event.outputResults.outputUri,
                                    displayName = displayName,
                                    isVideo = true
                                )
                            )
                        )
                    } else {
                        val errMsg = "Video error (${event.error}): ${event.cause?.localizedMessage ?: "stopped"}"
                        _state.value = _state.value.copy(errorMessage = errMsg)
                        onFinished(Result.failure(IllegalStateException(errMsg)))
                    }
                }
            }
        }
    }

    private fun rebind() {
        val provider = cameraProvider ?: return
        val owner = lifecycleOwnerRef ?: return
        val previewView = previewViewRef ?: return

        val isFront = _state.value.lensFacing == CameraSelector.LENS_FACING_FRONT
        val targetProfile = if (isFront) frontLens else currentBackLens
        val baseSelector = resolveSelector(provider, isFront, targetProfile) ?: return

        val mode = _state.value.captureMode
        var effectiveSelector = baseSelector
        var usingExtensions = false
        var extTag: String? = null
        val lensKey = targetProfile?.id ?: (if (isFront) "front" else "back_default")

        if (mode == CaptureMode.PHOTO &&
            captureQualitySetting == CaptureQualityMode.OEM_EXTENSIONS &&
            lensKey !in unsupportedExtensionLensIds &&
            (isFront || targetProfile?.physicalCameraId == null)
        ) {
            val em = extensionsManager
            if (em != null) {
                val chosenMode = when {
                    hdrSetting && runCatching { em.isExtensionAvailable(baseSelector, ExtensionMode.HDR) }.getOrDefault(false) -> ExtensionMode.HDR
                    runCatching { em.isExtensionAvailable(baseSelector, ExtensionMode.AUTO) }.getOrDefault(false) -> ExtensionMode.AUTO
                    else -> ExtensionMode.NONE
                }
                if (chosenMode != ExtensionMode.NONE) {
                    val extSel = runCatching { em.getExtensionEnabledCameraSelector(baseSelector, chosenMode) }.getOrNull()
                    if (extSel != null) {
                        effectiveSelector = extSel
                        usingExtensions = true
                        extTag = if (chosenMode == ExtensionMode.HDR) "OEM HDR" else "OEM AUTO"
                    }
                }
            }
        }
        activePhotoUsingExtensions = usingExtensions
        activeExtensionLabel = extTag

        val displayRot = previewView.display?.rotation ?: currentDisplayRotation
        currentDisplayRotation = displayRot

        if (mode == CaptureMode.VIDEO) {
            overlayManager.updateState(latestStampSnapshot, latestStampMapBitmap, latestStampConfig)
        }
        val previewCamInfo = runCatching { provider.getCameraInfo(effectiveSelector) }.getOrNull()
        val isWidePreview = !(mode == CaptureMode.PHOTO && !isWideAspectOption(aspectRatioSetting))
        val aspectStrategy = if (isWidePreview) {
            AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        } else {
            AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        }
        val previewTargetSize = if (isWidePreview) {
            Size(perfProfile.previewMaxWidth169, perfProfile.previewMaxHeight169)
        } else {
            Size(perfProfile.previewMaxWidth43, perfProfile.previewMaxHeight43)
        }
        val previewResolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspectStrategy)
            .setResolutionStrategy(
                ResolutionStrategy(
                    previewTargetSize,
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                )
            )
            .build()

        val previewBuilder = Preview.Builder()
            .setResolutionSelector(previewResolutionSelector)
            .setTargetRotation(displayRot)
        if (mode == CaptureMode.VIDEO) {
            applyHdrSceneHintIfSupported(previewBuilder, previewCamInfo, hdrSetting)
        }
        val preview = previewBuilder.build()
            .also { it.surfaceProvider = previewView.surfaceProvider }
        previewUseCase = preview

        provider.unbindAll()

        var boundResultFps: Range<Int>? = null
        val bound: Camera = try {
            val res = bindUseCasesForMode(provider, owner, effectiveSelector, preview, mode, previewCamInfo, usingExtensions)
            boundResultFps = res.second
            res.first
        } catch (primaryBindErr: Throwable) {
            if (usingExtensions) {
                unsupportedExtensionLensIds.add(lensKey)
                activePhotoUsingExtensions = false
                activeExtensionLabel = null
                provider.unbindAll()
                val baseInfo = runCatching { provider.getCameraInfo(baseSelector) }.getOrNull()
                try {
                    val res = bindUseCasesForMode(provider, owner, baseSelector, preview, mode, baseInfo, useExtensions = false)
                    boundResultFps = res.second
                    res.first
                } catch (_: Throwable) {
                    val fallbackLens = if (isFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                    provider.unbindAll()
                    val fbInfo = runCatching { provider.getCameraInfo(fallbackLens) }.getOrNull()
                    val res = bindUseCasesForMode(provider, owner, fallbackLens, preview, mode, fbInfo, useExtensions = false)
                    boundResultFps = res.second
                    res.first
                }
            } else if (!isFront && targetProfile?.physicalCameraId != null) {
                // If this HAL/UseCase combination rejects direct physicalCameraId streaming,
                // keep the telephoto selection active via parent logical camera zoom >= nominalZoom.
                unsupportedPhysicalTeleIds.add(targetProfile.id)
                val primaryLens = backLenses.firstOrNull { it.role == LensRole.PRIMARY }
                val primaryMax = primaryLens?.maxHardwareZoom ?: 10f
                val fallbackTele = targetProfile.copy(
                    physicalCameraId = null,
                    isVirtualZoomStop = true,
                    minHardwareZoom = 1.0f,
                    maxHardwareZoom = primaryMax.coerceAtLeast(targetProfile.nominalZoom)
                )
                backLenses = backLenses.map { if (it.id == targetProfile.id) fallbackTele else it }
                currentBackLens = if (primaryLens != null && primaryLens.cameraId == fallbackTele.cameraId) {
                    primaryLens
                } else {
                    fallbackTele
                }
                pendingHardwareZoom = targetEffectiveZoom.coerceIn(
                    fallbackTele.nominalZoom,
                    fallbackTele.maxHardwareZoom
                )
                _state.value = _state.value.copy(
                    backLenses = backLenses,
                    activeLens = currentBackLens
                )
                provider.unbindAll()
                val logicalSel = Camera2Interop.getCameraSelectorFromCameraId(fallbackTele.cameraId)
                val logicalInfo = runCatching { provider.getCameraInfo(logicalSel) }.getOrNull()
                try {
                    val res = bindUseCasesForMode(provider, owner, logicalSel, preview, mode, logicalInfo)
                    boundResultFps = res.second
                    res.first
                } catch (_: Throwable) {
                    currentBackLens = backLenses.firstOrNull { it.role == LensRole.PRIMARY }
                    pendingHardwareZoom = 1.0f
                    provider.unbindAll()
                    val backInfo = runCatching { provider.getCameraInfo(CameraSelector.DEFAULT_BACK_CAMERA) }.getOrNull()
                    val res = bindUseCasesForMode(provider, owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, mode, backInfo)
                    boundResultFps = res.second
                    res.first
                }
            } else {
                val fallbackLens = if (isFront) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    currentBackLens = backLenses.firstOrNull { it.role == LensRole.PRIMARY }
                    pendingHardwareZoom = 1.0f
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
                provider.unbindAll()
                val fbInfo = runCatching { provider.getCameraInfo(fallbackLens) }.getOrNull()
                val res = bindUseCasesForMode(provider, owner, fallbackLens, preview, mode, fbInfo)
                boundResultFps = res.second
                res.first
            }
        }

        boundCamera = bound
        val characteristics = Camera2Interop.getCameraCharacteristics(bound.cameraInfo)
        val hwLevel = when (characteristics.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
            else -> "NATIVE"
        }

        val expState = bound.cameraInfo.exposureState
        val expRange = expState.exposureCompensationRange
        val expSupported = expState.isExposureCompensationSupported && expRange.lower < expRange.upper
        val curExpIdx = if (expSupported) expState.exposureCompensationIndex.coerceIn(expRange.lower, expRange.upper) else 0
        targetExposureFrac = if (expSupported) {
            exposureIndexToFraction(curExpIdx, expRange.lower, expRange.upper)
        } else {
            0.5f
        }

        val supportedFpsRanges = bound.cameraInfo.supportedFrameRateRanges
        val supportedFpsList = supportedFpsRanges.map { it.upper }.filter { it in 15..240 }.distinct().sorted()
        val sceneModes = characteristics.get(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES)
        val hasSceneHdr = sceneModes?.contains(CameraMetadata.CONTROL_SCENE_MODE_HDR) == true
        val activeDynRange = videoCaptureUseCase?.dynamicRange
        val hdrDesc = when {
            !hdrSetting -> "Off"
            mode == CaptureMode.VIDEO && activeDynRange != null && isHdrBitDepth(activeDynRange) -> "10-bit HLG"
            hasSceneHdr && mode == CaptureMode.VIDEO -> "Scene HDR"
            mode == CaptureMode.VIDEO -> "HDR"
            else -> "Smart HDR"
        }

        val fpsLabel = if (mode == CaptureMode.VIDEO) {
            boundResultFps?.let { "${it.upper} fps" } ?: videoFpsSetting.shortLabel
        } else {
            videoFpsSetting.shortLabel
        }

        bound.cameraInfo.zoomState.observe(owner) { zoom ->
            val active = if (isFront) frontLens else currentBackLens
            val effZoom = when {
                isFront || active == null || active.role == LensRole.PRIMARY -> zoom.zoomRatio
                active.isVirtualZoomStop -> zoom.zoomRatio
                active.physicalCameraId != null -> zoom.zoomRatio.coerceAtLeast(1.0f) * active.nominalZoom
                else -> zoom.zoomRatio * active.nominalZoom
            }

            // Detect active logical lens when HAL switches sensors smoothly via zoomRatio
            val displayLensLabel = resolveLiveLensDisplayLabel(
                isFront = isFront,
                active = active,
                effectiveZoom = effZoom
            )
            _state.value = _state.value.copy(
                zoomRatio = zoom.zoomRatio,
                effectiveZoomRatio = effZoom,
                minZoomRatio = zoom.minZoomRatio,
                maxZoomRatio = zoom.maxZoomRatio,
                activeLens = active,
                activeLensLabel = displayLensLabel
            )
        }

        // Apply pending hardware zoom after binding (e.g. switching to Telephoto or Ultra-Wide)
        val initialZoom = pendingHardwareZoom
        if (abs(initialZoom - 1.0f) > 0.02f) {
            bound.cameraControl.setZoomRatio(initialZoom)
        }

        val active = if (isFront) frontLens else currentBackLens
        val resLabel = if (mode == CaptureMode.PHOTO) {
            imageCaptureUseCase?.resolutionInfo?.resolution?.let { "${it.width}×${it.height}" }
                ?: photoResolutionSetting.shortLabel
        } else {
            videoCaptureUseCase?.resolutionInfo?.resolution?.let { "${it.width}×${it.height}" }
                ?: videoResolutionSetting.shortLabel
        }
        _state.value = _state.value.copy(
            hasFlashUnit = bound.cameraInfo.hasFlashUnit(),
            activeResolutionLabel = resLabel,
            activeFpsLabel = fpsLabel,
            supportedVideoFps = if (supportedFpsList.isNotEmpty()) supportedFpsList else listOf(24, 30, 60),
            isHdrActive = hdrSetting,
            hdrModeLabel = hdrDesc,
            isExposureSupported = expSupported,
            exposureIndex = curExpIdx,
            exposureMinIndex = expRange.lower,
            exposureMaxIndex = expRange.upper,
            exposureStepEv = expState.exposureCompensationStep.toFloat(),
            cameraServiceLabel = activeExtensionLabel?.let { "Camera2 ($hwLevel) • $it" } ?: "Camera2 ($hwLevel)",
            activeLens = active,
            activeLensLabel = active?.detailLabel ?: if (isFront) "Front" else "Primary"
        )
        applyFlashToBoundCamera()
    }

    private fun isHdrBitDepth(dynamicRange: DynamicRange): Boolean =
        dynamicRange.bitDepth == DynamicRange.BIT_DEPTH_10_BIT

    @OptIn(ExperimentalCamera2Interop::class)
    private fun <T> applyHdrSceneHintIfSupported(
        builder: androidx.camera.core.ExtendableBuilder<T>,
        cameraInfo: CameraInfo?,
        enableHdr: Boolean
    ) {
        if (!enableHdr || cameraInfo == null) return
        val chars = runCatching { Camera2Interop.getCameraCharacteristics(cameraInfo) }.getOrNull() ?: return
        val sceneModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES) ?: return
        if (CameraMetadata.CONTROL_SCENE_MODE_HDR in sceneModes) {
            Camera2Interop.Extender(builder)
                .setCaptureRequestOption(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_USE_SCENE_MODE)
                .setCaptureRequestOption(CaptureRequest.CONTROL_SCENE_MODE, CameraMetadata.CONTROL_SCENE_MODE_HDR)
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyPhotoStillQualityHints(
        builder: ImageCapture.Builder,
        cameraInfo: CameraInfo?
    ) {
        val chars = cameraInfo?.let {
            runCatching { Camera2Interop.getCameraCharacteristics(it) }.getOrNull()
        } ?: return

        @Suppress("DEPRECATION")
        val ext = Camera2Interop.Extender(builder)
        ext.setCaptureRequestOption(
            CaptureRequest.CONTROL_CAPTURE_INTENT,
            CameraMetadata.CONTROL_CAPTURE_INTENT_STILL_CAPTURE
        )

        val edgeModes = chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)
        if (edgeModes != null && CameraMetadata.EDGE_MODE_HIGH_QUALITY in edgeModes) {
            ext.setCaptureRequestOption(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_HIGH_QUALITY)
        }

        val nrModes = chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
        if (nrModes != null && CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY in nrModes) {
            ext.setCaptureRequestOption(
                CaptureRequest.NOISE_REDUCTION_MODE,
                CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
            )
        }

        val abModes = chars.get(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES)
        if (abModes != null && CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY in abModes) {
            ext.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
                CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY
            )
        }

        val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
        if (oisModes != null && CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON in oisModes) {
            ext.setCaptureRequestOption(
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON
            )
        }
    }

    private fun bindUseCasesForMode(
        provider: ProcessCameraProvider,
        owner: LifecycleOwner,
        selector: CameraSelector,
        preview: Preview,
        mode: CaptureMode,
        cameraInfo: CameraInfo?,
        useExtensions: Boolean = false
    ): Pair<Camera, Range<Int>?> {
        val previewView = previewViewRef
        return if (mode == CaptureMode.PHOTO) {
            videoCaptureUseCase = null
            val strategy = if (photoResolutionSetting == PhotoResolutionOption.MAX) {
                ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY
            } else {
                ResolutionStrategy(
                    Size(photoResolutionSetting.targetWidth, photoResolutionSetting.targetHeight),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                )
            }
            // Capture native 4:3 full-sensor resolution even for 9:16/1:1/Full framing, then crop cleanly
            // after multi-frame alignment so 16:9 pre-binning never throws away sensor clarity.
            val photoResSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(strategy)
                .build()

            val preferredCaptureMode = when {
                useExtensions -> ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
                captureQualitySetting == CaptureQualityMode.FAST_HQ_STILL -> ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
                captureQualitySetting == CaptureQualityMode.PRO_MULTI_FRAME && perfProfile.burstFrameCount > 1 ->
                    ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                else -> ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
            }

            fun bindPhotoCapture(captureModeConst: Int): Camera {
                val imgBuilder = ImageCapture.Builder()
                    .setCaptureMode(captureModeConst)
                    .setJpegQuality(98)
                    .setResolutionSelector(photoResSelector)
                    .setTargetRotation(currentPhysicalRotation)
                if (!useExtensions) {
                    applyPhotoStillQualityHints(imgBuilder, cameraInfo)
                }
                val imgCap = imgBuilder.build()
                imageCaptureUseCase = imgCap

                val groupBuilder = UseCaseGroup.Builder()
                    .addUseCase(preview)
                    .addUseCase(imgCap)
                previewView?.viewPort?.let { groupBuilder.setViewPort(it) }
                return provider.bindToLifecycle(owner, selector, groupBuilder.build())
            }

            val boundCam = try {
                bindPhotoCapture(preferredCaptureMode)
            } catch (_: Throwable) {
                provider.unbindAll()
                bindPhotoCapture(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            }
            boundCam to null
        } else {
            imageCaptureUseCase = null
            val preferredQuality = when (videoResolutionSetting) {
                VideoResolutionOption.UHD_4K -> Quality.UHD
                VideoResolutionOption.FHD_1080P -> Quality.FHD
                VideoResolutionOption.HD_720P -> Quality.HD
                VideoResolutionOption.SD_480P -> Quality.SD
            }
            val qualitySelector = QualitySelector.from(
                preferredQuality,
                FallbackStrategy.lowerQualityOrHigherThan(preferredQuality)
            )
            val recorder = Recorder.Builder()
                .setQualitySelector(qualitySelector)
                .build()

            val supportedFpsRanges = cameraInfo?.supportedFrameRateRanges.orEmpty()
            val desiredFpsRange = resolveBestFpsRange(videoFpsSetting.targetFps, supportedFpsRanges)

            val hlgSupported = hdrSetting && cameraInfo != null && runCatching {
                val vCaps = Recorder.getVideoCapabilities(cameraInfo)
                DynamicRange.HLG_10_BIT in vCaps.supportedDynamicRanges &&
                    vCaps.isQualitySupported(preferredQuality, DynamicRange.HLG_10_BIT)
            }.getOrDefault(false)

            fun buildVideoCapture(
                fpsRange: Range<Int>?,
                dynamicRange: DynamicRange
            ): VideoCapture<Recorder> {
                val vb = VideoCapture.Builder(recorder)
                    .setTargetRotation(currentPhysicalRotation)
                    .setDynamicRange(dynamicRange)
                if (fpsRange != null) {
                    vb.setTargetFrameRate(fpsRange)
                }
                if (hdrSetting && !isHdrBitDepth(dynamicRange)) {
                    applyHdrSceneHintIfSupported(vb, cameraInfo, true)
                }
                return vb.build()
            }

            fun bindVideo(vidCap: VideoCapture<Recorder>, includeOverlay: Boolean): Camera {
                return if (includeOverlay && !videoOverlayBlockedByDevice) {
                    val effect = overlayManager.getOrCreateEffect()
                    val groupBuilder = UseCaseGroup.Builder()
                        .addUseCase(preview)
                        .addUseCase(vidCap)
                        .addEffect(effect)
                    previewView?.viewPort?.let { groupBuilder.setViewPort(it) }
                    provider.bindToLifecycle(owner, selector, groupBuilder.build())
                } else {
                    provider.bindToLifecycle(owner, selector, preview, vidCap)
                }
            }

            val attemptCombinations = buildList {
                if (hlgSupported) {
                    add(Triple(desiredFpsRange, DynamicRange.HLG_10_BIT, !videoOverlayBlockedByDevice))
                    if (desiredFpsRange != null) {
                        add(Triple(null, DynamicRange.HLG_10_BIT, !videoOverlayBlockedByDevice))
                    }
                }
                add(Triple(desiredFpsRange, DynamicRange.SDR, !videoOverlayBlockedByDevice))
                if (desiredFpsRange != null) {
                    add(Triple(null, DynamicRange.SDR, !videoOverlayBlockedByDevice))
                }
                add(Triple(desiredFpsRange, DynamicRange.SDR, false))
                if (desiredFpsRange != null) {
                    add(Triple(null, DynamicRange.SDR, false))
                }
            }

            var boundCameraOut: Camera? = null
            var activeRangeOut: Range<Int>? = desiredFpsRange
            var lastError: Throwable? = null
            var isFirstAttempt = true
            for ((fpsOpt, dynRange, withOverlay) in attemptCombinations) {
                val vidCap = buildVideoCapture(fpsOpt, dynRange)
                try {
                    if (!isFirstAttempt) {
                        provider.unbindAll()
                    }
                    isFirstAttempt = false
                    val cam = bindVideo(vidCap, withOverlay)
                    videoCaptureUseCase = vidCap
                    activeRangeOut = fpsOpt
                    if (!withOverlay && !videoOverlayBlockedByDevice && dynRange == DynamicRange.SDR && fpsOpt == null) {
                        videoOverlayBlockedByDevice = true
                    }
                    _state.value = _state.value.copy(videoOverlayActive = withOverlay)
                    boundCameraOut = cam
                    break
                } catch (t: Throwable) {
                    lastError = t
                }
            }
            (boundCameraOut ?: throw (lastError ?: IllegalStateException("Video bind failed"))) to activeRangeOut
        }
    }

    private fun resolveLiveLensDisplayLabel(
        isFront: Boolean,
        active: CameraLensProfile?,
        effectiveZoom: Float
    ): String {
        if (isFront) return frontLens?.detailLabel ?: "Front"
        if (active == null) return "Primary"
        if (!active.isVirtualZoomStop && active.role != LensRole.PRIMARY) return active.detailLabel

        val uw = backLenses.firstOrNull { it.role == LensRole.ULTRA_WIDE && it.isVirtualZoomStop }
        if (uw != null && effectiveZoom < 0.92f) {
            return uw.detailLabel
        }

        val tele = backLenses
            .filter { it.role == LensRole.TELEPHOTO && it.isVirtualZoomStop }
            .lastOrNull { effectiveZoom >= it.nominalZoom - 0.05f }
        if (tele != null) {
            return tele.detailLabel
        }

        return backLenses.firstOrNull { it.role == LensRole.PRIMARY }?.detailLabel ?: active.detailLabel
    }

    private fun resolveSelector(
        provider: ProcessCameraProvider,
        isFront: Boolean,
        profile: CameraLensProfile?
    ): CameraSelector? {
        if (profile != null) {
            val candidate = CameraLensClassifier.selectorFor(profile)
            if (runCatching { provider.hasCamera(candidate) }.getOrDefault(false)) {
                return candidate
            }
        }
        val preferred = if (isFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        if (provider.hasCamera(preferred)) return preferred
        val fallback = if (isFront) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
        return if (provider.hasCamera(fallback)) {
            _state.value = _state.value.copy(
                lensFacing = if (isFront) CameraSelector.LENS_FACING_BACK else CameraSelector.LENS_FACING_FRONT
            )
            fallback
        } else {
            null
        }
    }

    private fun applyFlashToBoundCamera() {
        val flash = _state.value.flashSetting
        val camera = boundCamera ?: return
        imageCaptureUseCase?.flashMode = when (flash) {
            FlashSetting.OFF -> ImageCapture.FLASH_MODE_OFF
            FlashSetting.ON -> ImageCapture.FLASH_MODE_ON
            FlashSetting.AUTO -> ImageCapture.FLASH_MODE_AUTO
        }
        if (camera.cameraInfo.hasFlashUnit()) {
            val enableTorch = _state.value.captureMode == CaptureMode.VIDEO && flash == FlashSetting.ON
            camera.cameraControl.enableTorch(enableTorch)
        }
    }

    fun release() {
        deferredZoomJob?.cancel()
        stopOrientationTracking()
        activeRecording?.stop()
        activeRecording = null
        overlayManager.release()
        cameraProvider?.unbindAll()
    }

    companion object {
        internal fun surfaceRotationToDegrees(surfaceRotation: Int): Int = when (surfaceRotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }

        internal fun fractionToExposureIndex(fraction: Float, minIdx: Int, maxIdx: Int): Int {
            val f = fraction.coerceIn(0f, 1f)
            return if (f >= 0.5f) {
                ((f - 0.5f) * 2f * maxIdx).roundToInt().coerceIn(0, maxIdx)
            } else {
                ((0.5f - f) * 2f * minIdx).roundToInt().coerceIn(minIdx, 0)
            }
        }

        internal fun exposureIndexToFraction(index: Int, minIdx: Int, maxIdx: Int): Float {
            if (minIdx >= maxIdx) return 0.5f
            return when {
                index == 0 -> 0.5f
                index > 0 && maxIdx > 0 -> (0.5f + 0.5f * (index.toFloat() / maxIdx.toFloat())).coerceIn(0.5f, 1f)
                index < 0 && minIdx < 0 -> (0.5f - 0.5f * (index.toFloat() / minIdx.toFloat())).coerceIn(0f, 0.5f)
                else -> 0.5f
            }
        }

        internal fun resolveBestFpsRange(desiredFps: Int, supportedRanges: Set<Range<Int>>): Range<Int>? {
            if (desiredFps <= 0 || supportedRanges.isEmpty()) return null
            // Prefer exact locked frame rate [fps, fps] first
            supportedRanges.firstOrNull { it.lower == desiredFps && it.upper == desiredFps }?.let { return it }
            // Otherwise match upper bound with narrowest variable window (highest minimum fps)
            return supportedRanges
                .filter { it.upper == desiredFps }
                .maxByOrNull { it.lower }
        }
    }
}
