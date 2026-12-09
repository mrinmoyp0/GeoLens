package com.gpsmapcamera.app.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.camera2.CameraCharacteristics
import android.hardware.display.DisplayManager
import android.location.Location
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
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
import com.gpsmapcamera.app.stamp.CapturedMediaResult
import com.gpsmapcamera.app.stamp.PhotoResolutionOption
import com.gpsmapcamera.app.stamp.PhotoStampProcessor
import com.gpsmapcamera.app.stamp.StampConfig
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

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

    private var backLenses: List<CameraLensProfile> = emptyList()
    private var frontLens: CameraLensProfile? = null
    private var currentBackLens: CameraLensProfile? = null
    private var pendingHardwareZoom: Float = 1f
    @Volatile
    private var targetEffectiveZoom: Float = 1f
    private var lastLensSwitchTimeMs: Long = 0L
    private var deferredZoomJob: Job? = null
    private val unsupportedPhysicalTeleIds = mutableSetOf<String>()

    private var currentDisplayRotation: Int = Surface.ROTATION_0
    private var currentPhysicalRotation: Int = Surface.ROTATION_0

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
            val nextRot = when (orientation) {
                in 45..134 -> Surface.ROTATION_270
                in 135..224 -> Surface.ROTATION_180
                in 225..314 -> Surface.ROTATION_90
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
        overlayManager.updateState(snapshot, mapBitmap, config)
    }

    fun updateCaptureSettings(
        photoResolution: PhotoResolutionOption,
        videoResolution: VideoResolutionOption
    ) {
        val changed = photoResolution != photoResolutionSetting || videoResolution != videoResolutionSetting
        photoResolutionSetting = photoResolution
        videoResolutionSetting = videoResolution
        if (changed && !_state.value.isRecording && cameraProvider != null) {
            rebind()
        }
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
            val (detectedBack, detectedFront) = CameraLensClassifier.probeDeviceLenses(context, provider)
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

            previewView.post {
                syncDisplayRotation()
                rebind()
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun setCaptureMode(mode: CaptureMode) {
        if (_state.value.isRecording || _state.value.captureMode == mode) return
        _state.value = _state.value.copy(captureMode = mode, errorMessage = null)
        rebind()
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
            .setAutoCancelDuration(3, TimeUnit.SECONDS)
            .build()
        camera.cameraControl.startFocusAndMetering(action)
    }

    fun clearError() {
        _state.value = _state.value.copy(errorMessage = null)
    }

    fun capturePhoto(
        snapshot: LocationSnapshot,
        mapBitmap: Bitmap?,
        config: StampConfig,
        onComplete: (Result<CapturedMediaResult>) -> Unit
    ) {
        val capture = imageCaptureUseCase
        if (capture == null || _state.value.isCapturingPhoto) {
            onComplete(Result.failure(IllegalStateException("Camera not ready")))
            return
        }

        _state.value = _state.value.copy(isCapturingPhoto = true)
        val isFront = _state.value.lensFacing == CameraSelector.LENS_FACING_FRONT

        capture.takePicture(
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    scope.launch {
                        val result = PhotoStampProcessor.processAndSave(
                            context = context,
                            imageProxy = image,
                            snapshot = snapshot.copy(timestampMillis = System.currentTimeMillis()),
                            mapBitmap = mapBitmap,
                            config = config,
                            mirrorHorizontally = isFront
                        )
                        _state.value = _state.value.copy(isCapturingPhoto = false)
                        onComplete(result)
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    _state.value = _state.value.copy(
                        isCapturingPhoto = false,
                        errorMessage = exception.localizedMessage ?: "Capture failed"
                    )
                    onComplete(Result.failure(exception))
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
        val selector = resolveSelector(provider, isFront, targetProfile) ?: return

        val displayRot = previewView.display?.rotation ?: currentDisplayRotation
        currentDisplayRotation = displayRot

        val mode = _state.value.captureMode
        val aspectStrategy = if (mode == CaptureMode.PHOTO) {
            AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        } else {
            AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        }
        val previewResolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspectStrategy)
            .build()

        val preview = Preview.Builder()
            .setResolutionSelector(previewResolutionSelector)
            .setTargetRotation(displayRot)
            .build()
            .also { it.surfaceProvider = previewView.surfaceProvider }
        previewUseCase = preview

        provider.unbindAll()

        val bound: Camera = try {
            bindUseCasesForMode(provider, owner, selector, preview, mode)
        } catch (primaryBindErr: Throwable) {
            if (!isFront && targetProfile?.physicalCameraId != null) {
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
                try {
                    bindUseCasesForMode(
                        provider,
                        owner,
                        Camera2Interop.getCameraSelectorFromCameraId(fallbackTele.cameraId),
                        preview,
                        mode
                    )
                } catch (_: Throwable) {
                    currentBackLens = backLenses.firstOrNull { it.role == LensRole.PRIMARY }
                    pendingHardwareZoom = 1.0f
                    provider.unbindAll()
                    bindUseCasesForMode(provider, owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, mode)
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
                bindUseCasesForMode(provider, owner, fallbackLens, preview, mode)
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
            cameraServiceLabel = "Camera2 ($hwLevel)",
            activeLens = active,
            activeLensLabel = active?.detailLabel ?: if (isFront) "Front" else "Primary"
        )
        applyFlashToBoundCamera()
    }

    private fun bindUseCasesForMode(
        provider: ProcessCameraProvider,
        owner: LifecycleOwner,
        selector: CameraSelector,
        preview: Preview,
        mode: CaptureMode
    ): Camera {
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
            val photoResSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(strategy)
                .build()

            val imgCap = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setResolutionSelector(photoResSelector)
                .setTargetRotation(currentPhysicalRotation)
                .build()
            imageCaptureUseCase = imgCap

            val groupBuilder = UseCaseGroup.Builder()
                .addUseCase(preview)
                .addUseCase(imgCap)
            previewView?.viewPort?.let { groupBuilder.setViewPort(it) }
            provider.bindToLifecycle(owner, selector, groupBuilder.build())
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
            val vidCap = VideoCapture.Builder(recorder)
                .setTargetRotation(currentPhysicalRotation)
                .build()
            videoCaptureUseCase = vidCap

            if (!videoOverlayBlockedByDevice) {
                try {
                    val effect = overlayManager.getOrCreateEffect()
                    val groupBuilder = UseCaseGroup.Builder()
                        .addUseCase(preview)
                        .addUseCase(vidCap)
                        .addEffect(effect)
                    previewView?.viewPort?.let { groupBuilder.setViewPort(it) }
                    _state.value = _state.value.copy(videoOverlayActive = true)
                    provider.bindToLifecycle(owner, selector, groupBuilder.build())
                } catch (_: Throwable) {
                    videoOverlayBlockedByDevice = true
                    _state.value = _state.value.copy(videoOverlayActive = false)
                    provider.unbindAll()
                    provider.bindToLifecycle(owner, selector, preview, vidCap)
                }
            } else {
                provider.bindToLifecycle(owner, selector, preview, vidCap)
            }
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
    }
}
