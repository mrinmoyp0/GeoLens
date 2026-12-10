package com.gpsmapcamera.app.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.gpsmapcamera.app.camera.CameraLensClassifier
import com.gpsmapcamera.app.camera.CameraLensProfile
import com.gpsmapcamera.app.camera.CameraUiState
import com.gpsmapcamera.app.camera.CaptureMode
import com.gpsmapcamera.app.camera.FlashSetting
import com.gpsmapcamera.app.camera.LensRole
import com.gpsmapcamera.app.camera.NativeCameraController
import com.gpsmapcamera.app.camera.ZoomScaleMath
import com.gpsmapcamera.app.location.LocationSnapshot
import com.gpsmapcamera.app.location.MapTypeOption
import com.gpsmapcamera.app.stamp.AspectRatioOption
import com.gpsmapcamera.app.stamp.CapturedMediaResult
import com.gpsmapcamera.app.stamp.StampConfig
import com.gpsmapcamera.app.stamp.VideoFpsOption
import com.gpsmapcamera.app.ui.components.BottomGpsStampCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val AppleAmber = Color(0xFFFFD60A)

@Composable
fun CameraScreen(
    cameraController: NativeCameraController,
    cameraState: CameraUiState,
    snapshot: LocationSnapshot,
    mapBitmap: Bitmap?,
    config: StampConfig,
    lastCaptured: CapturedMediaResult?,
    onPermissionsGranted: () -> Unit,
    onRefreshLocation: () -> Unit,
    onCycleMapType: () -> Unit,
    onCycleAspectRatio: () -> Unit,
    onCycleVideoFps: () -> Unit,
    onToggleHdr: () -> Unit,
    onOpenGallery: () -> Unit,
    onOpenSettings: () -> Unit,
    onMediaCaptured: (Result<CapturedMediaResult>) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    val requiredPermissions = remember {
        buildList {
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_IMAGES)
                add(Manifest.permission.READ_MEDIA_VIDEO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                }
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
                if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                    add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
            }
        }.toTypedArray()
    }

    var hasCameraAndLocation by remember {
        mutableStateOf(checkCorePermissions(context))
    }
    var showLocationSheet by remember { mutableStateOf(false) }
    var focusTapOffset by remember { mutableStateOf<Offset?>(null) }
    var focusInteractionNonce by remember { mutableLongStateOf(0L) }
    var viewfinderSizePx by remember { mutableStateOf(IntSize.Zero) }
    var measuredPhotoTargetAspect by remember { mutableStateOf<Float?>(null) }

    // Precision zoom slider state: shows cleanly while pinching or dragging zoom dial, auto-hides after 1.7s
    var isZoomSliderVisible by remember { mutableStateOf(false) }
    var zoomInteractionNonce by remember { mutableLongStateOf(0L) }

    val relativeDeltaDeg = remember(cameraState.physicalRotationDegrees, cameraState.displayRotationDegrees) {
        val raw = (cameraState.displayRotationDegrees - cameraState.physicalRotationDegrees + 360) % 360
        if (raw > 180) raw - 360f else raw.toFloat()
    }
    val animatedIconRotation by animateFloatAsState(
        targetValue = relativeDeltaDeg,
        label = "hudIconRotation"
    )

    val galleryThumb by produceState<Bitmap?>(initialValue = null, lastCaptured?.uri) {
        val captured = lastCaptured ?: return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(captured.uri, android.util.Size(160, 160), null)
                } else {
                    null
                }
            }.getOrNull()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        val granted = checkCorePermissions(context)
        hasCameraAndLocation = granted
        if (granted) onPermissionsGranted()
    }

    LaunchedEffect(Unit) {
        if (hasCameraAndLocation) {
            onPermissionsGranted()
        } else {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    LaunchedEffect(configuration.orientation) {
        cameraController.syncDisplayRotation()
    }

    LaunchedEffect(focusInteractionNonce) {
        if (focusInteractionNonce > 0L && focusTapOffset != null) {
            delay(3600L)
            focusTapOffset = null
        }
    }

    LaunchedEffect(config.aspectRatio, cameraState.captureMode, isLandscape) {
        focusTapOffset = null
    }

    LaunchedEffect(zoomInteractionNonce) {
        if (zoomInteractionNonce > 0L) {
            isZoomSliderVisible = true
            delay(1700L)
            isZoomSliderVisible = false
        }
    }

    if (!hasCameraAndLocation) {
        PermissionGateScreen(
            onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
            onOpenAppSettings = {
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null)
                )
                context.startActivity(intent)
            }
        )
        return
    }

    val previewView = remember {
        PreviewView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(lifecycleOwner, previewView) {
        cameraController.startOrientationTracking()
        cameraController.bind(lifecycleOwner, previewView)
        onDispose {
            cameraController.stopOrientationTracking()
        }
    }

    val notifyZoomTouch: () -> Unit = {
        zoomInteractionNonce += 1L
    }

    val notifyFocusTouch: () -> Unit = {
        focusInteractionNonce += 1L
    }

    val fixedTargetAspect = remember(isLandscape, cameraState.captureMode, config.aspectRatio) {
        if (cameraState.captureMode == CaptureMode.VIDEO) {
            if (isLandscape) 16f / 9f else 9f / 16f
        } else {
            when (config.aspectRatio) {
                AspectRatioOption.RATIO_3_4 -> if (isLandscape) 4f / 3f else 3f / 4f
                AspectRatioOption.RATIO_9_16 -> if (isLandscape) 16f / 9f else 9f / 16f
                AspectRatioOption.RATIO_1_1 -> 1f
                AspectRatioOption.FULL -> null
            }
        }
    }

    val viewfinderBox: @Composable (Modifier) -> Unit = { containerMod ->
        BoxWithConstraints(
            modifier = containerMod,
            contentAlignment = Alignment.Center
        ) {
            val availAspect = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else 0.75f
            val resolvedAspect = fixedTargetAspect ?: availAspect
            measuredPhotoTargetAspect = resolvedAspect

            val frameModifier = if (fixedTargetAspect == null) {
                Modifier.fillMaxSize()
            } else if (availAspect > resolvedAspect) {
                Modifier
                    .fillMaxHeight()
                    .aspectRatio(resolvedAspect)
            } else {
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(resolvedAspect)
            }

            Box(
                modifier = frameModifier
                    .clip(RoundedCornerShape(if (isLandscape) 8.dp else 10.dp))
                    .onSizeChanged { viewfinderSizePx = it }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, _, zoom, _ ->
                            if (abs(zoom - 1f) > 0.005f) {
                                notifyZoomTouch()
                                cameraController.zoomBy(zoom)
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            focusTapOffset = offset
                            notifyFocusTouch()
                            cameraController.focusAtPoint(offset.x, offset.y)
                        }
                    }
            ) {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxSize()
                )

                // Apple-style Tap-to-Focus Reticle + Interactive Vertical Exposure Control Slider
                focusTapOffset?.let { pos ->
                    FocusAndExposureOverlay(
                        tapOffset = pos,
                        viewportSize = viewfinderSizePx,
                        cameraState = cameraState,
                        onAdjustExposureFraction = { deltaFrac ->
                            notifyFocusTouch()
                            cameraController.adjustExposureByFraction(deltaFrac)
                        },
                        onResetExposure = {
                            notifyFocusTouch()
                            cameraController.setExposureIndex(0)
                        }
                    )
                }

                // Landscape: Minimal corner GPS status capsule + REC pill + sleek right-edge vertical zoom
                if (isLandscape) {
                    CompactGpsPill(
                        snapshot = snapshot,
                        activeLensLabel = cameraState.activeLensLabel,
                        onClick = { showLocationSheet = true },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                    )

                    if (cameraState.isRecording) {
                        RecordingBadge(
                            durationSec = cameraState.recordingDurationSec,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 8.dp)
                        )
                    }

                    // Bottom GPS Map Stamp Card (compact in landscape so view stays >80% clear)
                    BottomGpsStampCard(
                        snapshot = snapshot,
                        mapBitmap = mapBitmap,
                        config = config,
                        compact = true,
                        onCardClick = { showLocationSheet = true },
                        onRefreshClick = onRefreshLocation,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 8.dp, bottom = 8.dp, end = 64.dp)
                            .widthIn(max = 420.dp)
                    )

                    // Right-edge minimal vertical Apple-style lens dots & expandable zoom ruler
                    if (cameraState.lensFacing == CameraSelector.LENS_FACING_BACK) {
                        AppleVerticalZoomRail(
                            cameraState = cameraState,
                            expanded = isZoomSliderVisible,
                            onSelectLens = {
                                notifyZoomTouch()
                                cameraController.selectBackLens(it)
                            },
                            onZoomTo = { z ->
                                notifyZoomTouch()
                                cameraController.setEffectiveZoom(z)
                            },
                            onDragDelta = { deltaY, heightPx ->
                                notifyZoomTouch()
                                // Dragging UP increases zoom
                                cameraController.dragZoomByFraction(-(deltaY / heightPx.coerceAtLeast(120f)))
                            },
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 6.dp)
                        )
                    }
                } else {
                    // Portrait: REC pill at top-center + Bottom GPS Map Card tucked cleanly at bottom of viewfinder
                    if (cameraState.isRecording) {
                        RecordingBadge(
                            durationSec = cameraState.recordingDurationSec,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 10.dp)
                        )
                    }

                    BottomGpsStampCard(
                        snapshot = snapshot,
                        mapBitmap = mapBitmap,
                        config = config,
                        compact = false,
                        onCardClick = { showLocationSheet = true },
                        onRefreshClick = onRefreshLocation,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                    )
                }

                cameraState.errorMessage?.let { msg ->
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(horizontal = 12.dp, vertical = 42.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xD97F1D1D))
                            .clickable { cameraController.clearError() }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(text = msg, color = Color.White, fontSize = 11.sp)
                    }
                }
            }
        }
    }

    if (isLandscape) {
        // Apple Camera Landscape: [Slim Left Utilities] | [Unobstructed Viewfinder + Right Zoom] | [Right Shutter Rail]
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .displayCutoutPadding()
                .navigationBarsPadding()
        ) {
            // Left slim bar (56dp): Settings, Map Layer, Aspect/FPS, HDR, Flash — outside viewfinder
            Column(
                modifier = Modifier
                    .width(56.dp)
                    .fillMaxHeight()
                    .background(Color.Black)
                    .padding(vertical = 10.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                MinimalIconButton(
                    onClick = onOpenSettings,
                    rotationDeg = animatedIconRotation
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "Settings",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onCycleMapType)
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Layers,
                        contentDescription = "Map Layer",
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier
                            .size(18.dp)
                            .rotate(animatedIconRotation)
                    )
                    Spacer(modifier = Modifier.height(1.dp))
                    Text(
                        text = shortMapTypeLabel(config.mapType),
                        color = Color.White,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (cameraState.captureMode == CaptureMode.PHOTO) {
                    HudControlPill(
                        label = config.aspectRatio.shortLabel,
                        highlighted = config.aspectRatio != AspectRatioOption.RATIO_3_4,
                        enabled = !cameraState.isCapturingPhoto,
                        rotationDeg = animatedIconRotation,
                        onClick = onCycleAspectRatio
                    )
                } else {
                    HudControlPill(
                        label = "${config.videoFps.shortLabel}F",
                        highlighted = config.videoFps != VideoFpsOption.AUTO,
                        enabled = !cameraState.isRecording,
                        rotationDeg = animatedIconRotation,
                        onClick = onCycleVideoFps
                    )
                }

                HudControlPill(
                    label = "HDR",
                    highlighted = config.hdrEnabled,
                    enabled = !cameraState.isRecording && !cameraState.isCapturingPhoto,
                    rotationDeg = animatedIconRotation,
                    onClick = onToggleHdr
                )

                if (cameraState.hasFlashUnit) {
                    MinimalIconButton(
                        onClick = { cameraController.cycleFlash() },
                        rotationDeg = animatedIconRotation
                    ) {
                        Icon(
                            imageVector = flashIcon(cameraState.flashSetting),
                            contentDescription = "Flash",
                            tint = if (cameraState.flashSetting != FlashSetting.OFF) AppleAmber else Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.size(34.dp))
                }
            }

            // Center Viewfinder (takes all remaining horizontal space cleanly)
            viewfinderBox(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(vertical = 4.dp)
            )

            // Right Minimal Apple-style Shutter Rail (92dp)
            Column(
                modifier = Modifier
                    .width(92.dp)
                    .fillMaxHeight()
                    .background(Color.Black)
                    .padding(vertical = 12.dp, horizontal = 6.dp),
                verticalArrangement = Arrangement.SpaceEvenly,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                FlipLensButton(
                    enabled = !cameraState.isRecording,
                    iconRotation = animatedIconRotation
                ) { cameraController.toggleLens() }

                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    AppleModeText(
                        label = "PHOTO",
                        selected = cameraState.captureMode == CaptureMode.PHOTO,
                        enabled = !cameraState.isRecording,
                        onClick = { cameraController.setCaptureMode(CaptureMode.PHOTO) }
                    )
                    AppleModeText(
                        label = "VIDEO",
                        selected = cameraState.captureMode == CaptureMode.VIDEO,
                        enabled = !cameraState.isRecording,
                        onClick = { cameraController.setCaptureMode(CaptureMode.VIDEO) }
                    )
                }

                ShutterButton(
                    cameraState = cameraState,
                    onCapturePhoto = {
                        cameraController.capturePhoto(
                            snapshot = snapshot,
                            mapBitmap = mapBitmap,
                            config = config,
                            targetAspectRatio = measuredPhotoTargetAspect,
                            onComplete = onMediaCaptured
                        )
                    },
                    onToggleVideo = { cameraController.toggleVideoRecording(snapshot, onMediaCaptured) }
                )

                GalleryThumbButton(
                    galleryThumb = galleryThumb,
                    lastCaptured = lastCaptured,
                    enabled = !cameraState.isRecording,
                    iconRotation = animatedIconRotation,
                    onClick = onOpenGallery
                )
            }
        }
    } else {
        // Apple Camera Portrait: [Slim Top Strip] -> [WYSIWYG Viewfinder] -> [Minimal Zoom + Mode + Shutter]
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Minimal Top Strip (44dp) — outside the viewfinder
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (cameraState.hasFlashUnit) {
                    MinimalIconButton(
                        onClick = { cameraController.cycleFlash() },
                        rotationDeg = animatedIconRotation
                    ) {
                        Icon(
                            imageVector = flashIcon(cameraState.flashSetting),
                            contentDescription = "Flash",
                            tint = if (cameraState.flashSetting != FlashSetting.OFF) AppleAmber else Color.White,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                HudControlPill(
                    label = "HDR",
                    highlighted = config.hdrEnabled,
                    enabled = !cameraState.isRecording && !cameraState.isCapturingPhoto,
                    rotationDeg = animatedIconRotation,
                    onClick = onToggleHdr
                )

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    CompactGpsPill(
                        snapshot = snapshot,
                        activeLensLabel = "${cameraState.activeLensLabel} • ${
                            if (cameraState.captureMode == CaptureMode.VIDEO) cameraState.activeFpsLabel else cameraState.activeResolutionLabel
                        }".trim(' ', '•'),
                        onClick = { showLocationSheet = true }
                    )
                }

                if (cameraState.captureMode == CaptureMode.PHOTO) {
                    HudControlPill(
                        label = config.aspectRatio.shortLabel,
                        highlighted = config.aspectRatio != AspectRatioOption.RATIO_3_4,
                        enabled = !cameraState.isCapturingPhoto,
                        rotationDeg = animatedIconRotation,
                        onClick = onCycleAspectRatio
                    )
                } else {
                    HudControlPill(
                        label = if (config.videoFps == VideoFpsOption.AUTO) "AUTO" else "${config.videoFps.targetFps}p",
                        highlighted = config.videoFps != VideoFpsOption.AUTO,
                        enabled = !cameraState.isRecording,
                        rotationDeg = animatedIconRotation,
                        onClick = onCycleVideoFps
                    )
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(Color(0xFF141820))
                        .clickable(onClick = onCycleMapType)
                        .padding(horizontal = 7.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Layers,
                        contentDescription = "Map Layer",
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier
                            .size(13.dp)
                            .rotate(animatedIconRotation)
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = shortMapTypeLabel(config.mapType),
                        color = Color.White,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                MinimalIconButton(
                    onClick = onOpenSettings,
                    rotationDeg = animatedIconRotation
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "Settings",
                        tint = Color.White,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            // Center Unobstructed WYSIWYG Viewfinder
            viewfinderBox(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )

            // Bottom Minimal Apple-style Dock
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black)
                    .padding(top = 6.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (cameraState.lensFacing == CameraSelector.LENS_FACING_BACK) {
                    AppleHorizontalZoomStrip(
                        cameraState = cameraState,
                        expanded = isZoomSliderVisible,
                        onSelectLens = {
                            notifyZoomTouch()
                            cameraController.selectBackLens(it)
                        },
                        onZoomTo = { z ->
                            notifyZoomTouch()
                            cameraController.setEffectiveZoom(z)
                        },
                        onDragDelta = { deltaX, widthPx ->
                            notifyZoomTouch()
                            cameraController.dragZoomByFraction(deltaX / widthPx.coerceAtLeast(160f))
                        }
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AppleModeText(
                        label = "PHOTO",
                        selected = cameraState.captureMode == CaptureMode.PHOTO,
                        enabled = !cameraState.isRecording,
                        onClick = { cameraController.setCaptureMode(CaptureMode.PHOTO) }
                    )
                    AppleModeText(
                        label = "VIDEO",
                        selected = cameraState.captureMode == CaptureMode.VIDEO,
                        enabled = !cameraState.isRecording,
                        onClick = { cameraController.setCaptureMode(CaptureMode.VIDEO) }
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GalleryThumbButton(
                        galleryThumb = galleryThumb,
                        lastCaptured = lastCaptured,
                        enabled = !cameraState.isRecording,
                        iconRotation = animatedIconRotation,
                        onClick = onOpenGallery
                    )
                    ShutterButton(
                        cameraState = cameraState,
                        onCapturePhoto = {
                            cameraController.capturePhoto(
                                snapshot = snapshot,
                                mapBitmap = mapBitmap,
                                config = config,
                                targetAspectRatio = measuredPhotoTargetAspect,
                                onComplete = onMediaCaptured
                            )
                        },
                        onToggleVideo = { cameraController.toggleVideoRecording(snapshot, onMediaCaptured) }
                    )
                    FlipLensButton(
                        enabled = !cameraState.isRecording,
                        iconRotation = animatedIconRotation
                    ) { cameraController.toggleLens() }
                }
            }
        }
    }

    if (showLocationSheet) {
        LocationDetailsSheet(
            snapshot = snapshot,
            mapBitmap = mapBitmap,
            config = config,
            onRefresh = onRefreshLocation,
            onDismiss = { showLocationSheet = false }
        )
    }
}

/**
 * Apple-minimal HUD pill button used for HDR, Aspect Ratio, and Video FPS toggles.
 */
@Composable
private fun HudControlPill(
    label: String,
    highlighted: Boolean,
    enabled: Boolean,
    rotationDeg: Float,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(if (highlighted) AppleAmber.copy(alpha = 0.22f) else Color(0xFF141820))
            .border(
                width = 0.85.dp,
                color = if (highlighted) AppleAmber else Color(0x33FFFFFF),
                shape = RoundedCornerShape(99.dp)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .rotate(rotationDeg)
            .padding(horizontal = 8.dp, vertical = 4.5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (highlighted) AppleAmber else Color(0xFFE2E8F0),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

/**
 * Tap-to-Focus reticle with integrated Apple Camera vertical Sun Exposure (EV) slider.
 */
@Composable
private fun FocusAndExposureOverlay(
    tapOffset: Offset,
    viewportSize: IntSize,
    cameraState: CameraUiState,
    onAdjustExposureFraction: (Float) -> Unit,
    onResetExposure: () -> Unit
) {
    val density = LocalDensity.current
    val latestAdjust by rememberUpdatedState(onAdjustExposureFraction)

    val reticleSizeDp = 56.dp
    val sliderHitWidthDp = 42.dp
    val sliderHeightDp = 128.dp
    val trackHeightDp = 104.dp

    val reticlePx = with(density) { reticleSizeDp.toPx() }
    val halfReticlePx = reticlePx / 2f
    val sliderWidthPx = with(density) { sliderHitWidthDp.toPx() }
    val sliderHeightPx = with(density) { sliderHeightDp.toPx() }
    val trackHeightPx = with(density) { trackHeightDp.toPx() }
    val gapPx = with(density) { 8.dp.toPx() }
    val marginPx = with(density) { 8.dp.toPx() }

    val viewW = viewportSize.width.toFloat().coerceAtLeast(reticlePx + marginPx * 2f)
    val viewH = viewportSize.height.toFloat().coerceAtLeast(sliderHeightPx + marginPx * 2f)

    val reticleLeft = (tapOffset.x - halfReticlePx).coerceIn(marginPx, viewW - reticlePx - marginPx)
    val reticleTop = (tapOffset.y - halfReticlePx).coerceIn(marginPx, viewH - reticlePx - marginPx)

    val placeSliderRight = (reticleLeft + reticlePx + gapPx + sliderWidthPx) <= (viewW - marginPx)
    val sliderLeft = if (placeSliderRight) {
        reticleLeft + reticlePx + gapPx
    } else {
        (reticleLeft - gapPx - sliderWidthPx).coerceAtLeast(marginPx)
    }
    val sliderTop = (tapOffset.y - sliderHeightPx / 2f).coerceIn(marginPx, viewH - sliderHeightPx - marginPx)

    val evFraction = NativeCameraController.exposureIndexToFraction(
        index = cameraState.exposureIndex,
        minIdx = cameraState.exposureMinIndex,
        maxIdx = cameraState.exposureMaxIndex
    )
    val evValue = cameraState.exposureIndex * cameraState.exposureStepEv

    // Focus Reticle (also accepts vertical drag so user can swipe immediately on the reticle)
    Box(
        modifier = Modifier
            .offset { IntOffset(reticleLeft.roundToInt(), reticleTop.roundToInt()) }
            .size(reticleSizeDp)
            .border(1.75.dp, AppleAmber, RoundedCornerShape(8.dp))
            .then(
                if (cameraState.isExposureSupported) {
                    Modifier.pointerInput(tapOffset) {
                        detectVerticalDragGestures { change, dragAmount ->
                            change.consume()
                            // Dragging UP increases EV brightness
                            latestAdjust(-(dragAmount / trackHeightPx))
                        }
                    }
                } else {
                    Modifier
                }
            )
    ) {
        // Inner reticle crosshair ticks
        Canvas(modifier = Modifier.fillMaxSize()) {
            val tick = 4.dp.toPx()
            val midX = size.width / 2f
            val midY = size.height / 2f
            drawLine(AppleAmber, Offset(midX, 0f), Offset(midX, tick), strokeWidth = 1.5.dp.toPx())
            drawLine(AppleAmber, Offset(midX, size.height - tick), Offset(midX, size.height), strokeWidth = 1.5.dp.toPx())
            drawLine(AppleAmber, Offset(0f, midY), Offset(tick, midY), strokeWidth = 1.5.dp.toPx())
            drawLine(AppleAmber, Offset(size.width - tick, midY), Offset(size.width, midY), strokeWidth = 1.5.dp.toPx())
        }
    }

    if (cameraState.isExposureSupported) {
        Column(
            modifier = Modifier
                .offset { IntOffset(sliderLeft.roundToInt(), sliderTop.roundToInt()) }
                .width(sliderHitWidthDp)
                .height(sliderHeightDp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0x66090C10))
                .pointerInput(tapOffset) {
                    detectVerticalDragGestures { change, dragAmount ->
                        change.consume()
                        latestAdjust(-(dragAmount / trackHeightPx))
                    }
                }
                .clickable { onResetExposure() },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (cameraState.exposureIndex != 0) {
                Text(
                    text = String.format(Locale.US, "%+.1f EV", evValue),
                    color = AppleAmber,
                    fontSize = 8.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(3.dp))
            }

            Box(
                modifier = Modifier
                    .width(24.dp)
                    .height(trackHeightDp),
                contentAlignment = Alignment.TopCenter
            ) {
                val sunSizeDp = 16.dp
                val sunSizePx = with(density) { sunSizeDp.toPx() }
                val usableTrackPx = (trackHeightPx - sunSizePx).coerceAtLeast(1f)
                val sunTopPx = ((1f - evFraction) * usableTrackPx).roundToInt()

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    drawLine(
                        color = AppleAmber.copy(alpha = 0.55f),
                        start = Offset(cx, sunSizePx / 2f),
                        end = Offset(cx, size.height - sunSizePx / 2f),
                        strokeWidth = 1.5.dp.toPx()
                    )
                    // Neutral EV midpoint notch
                    drawLine(
                        color = Color.White.copy(alpha = 0.7f),
                        start = Offset(cx - 4.dp.toPx(), size.height / 2f),
                        end = Offset(cx + 4.dp.toPx(), size.height / 2f),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                Box(
                    modifier = Modifier
                        .offset { IntOffset(0, sunTopPx) }
                        .size(sunSizeDp)
                        .clip(CircleShape)
                        .background(Color(0xCC090C10)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WbSunny,
                        contentDescription = "Exposure",
                        tint = AppleAmber,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactGpsPill(
    snapshot: LocationSnapshot,
    activeLensLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(99.dp))
            .background(Color(0x9910151F))
            .border(0.75.dp, Color(0x33FFFFFF), RoundedCornerShape(99.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (snapshot.hasCoordinates) Color(0xFF10B981) else Color(0xFFF59E0B))
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = buildString {
                if (snapshot.hasCoordinates) {
                    append(snapshot.accuracyMeters?.let { "±${it.roundToInt()}m" } ?: "GPS")
                } else {
                    append("GPS…")
                }
                if (activeLensLabel.isNotBlank()) {
                    append(" • ")
                    append(activeLensLabel)
                }
            },
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RecordingBadge(durationSec: Long, modifier: Modifier = Modifier) {
    val mins = durationSec / 60
    val secs = durationSec % 60
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(99.dp))
            .background(Color(0xD9DC2626))
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(Color.White)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = String.format(Locale.US, "%02d:%02d", mins, secs),
            color = Color.White,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold
        )
    }
}

/**
 * Apple-inspired Horizontal Lens Dots + Precision Logarithmic Zoom Slider (Portrait).
 */
@Composable
private fun AppleHorizontalZoomStrip(
    cameraState: CameraUiState,
    expanded: Boolean,
    onSelectLens: (CameraLensProfile) -> Unit,
    onZoomTo: (Float) -> Unit,
    onDragDelta: (deltaX: Float, widthPx: Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val effZoom = cameraState.effectiveZoomRatio
    val latestOnDrag by rememberUpdatedState(onDragDelta)
    val fraction = ZoomScaleMath.zoomToFraction(
        effZoom,
        cameraState.globalMinZoom,
        cameraState.globalMaxZoom
    )

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Precision tick ruler shown cleanly while zooming (drag or pinch)
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "${CameraLensClassifier.formatZoomLabel(effZoom)}  •  ${cameraState.activeLensLabel}",
                    color = AppleAmber,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(Color(0xB8141820))
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                )
                Box(
                    modifier = Modifier
                        .width(240.dp)
                        .height(26.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(Color(0xCC141820))
                        .border(0.75.dp, Color(0x33FFFFFF), RoundedCornerShape(99.dp))
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures { change, dragAmount ->
                                change.consume()
                                latestOnDrag(dragAmount, size.width.toFloat())
                            }
                        }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    ZoomTickRuler(fraction = fraction, vertical = false, modifier = Modifier.fillMaxSize())
                }
            }
        }

        // Minimal circular lens stops (drag sideways directly on strip to smoothly zoom!)
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(99.dp))
                .background(Color(0x99141820))
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, dragAmount ->
                        change.consume()
                        latestOnDrag(dragAmount, 220f * density)
                    }
                }
                .padding(horizontal = 5.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LensStopDots(
                cameraState = cameraState,
                onSelectLens = onSelectLens,
                onZoomTo = onZoomTo
            )
        }
    }
}

/**
 * Apple-inspired Vertical Lens Dots + Precision Logarithmic Zoom Slider (Landscape right edge).
 */
@Composable
private fun AppleVerticalZoomRail(
    cameraState: CameraUiState,
    expanded: Boolean,
    onSelectLens: (CameraLensProfile) -> Unit,
    onZoomTo: (Float) -> Unit,
    onDragDelta: (deltaY: Float, heightPx: Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val effZoom = cameraState.effectiveZoomRatio
    val latestOnDrag by rememberUpdatedState(onDragDelta)
    val fraction = ZoomScaleMath.zoomToFraction(
        effZoom,
        cameraState.globalMinZoom,
        cameraState.globalMaxZoom
    )

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = CameraLensClassifier.formatZoomLabel(effZoom),
                    color = AppleAmber,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(Color(0xCC141820))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
                Box(
                    modifier = Modifier
                        .width(26.dp)
                        .height(170.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(Color(0xCC141820))
                        .border(0.75.dp, Color(0x33FFFFFF), RoundedCornerShape(99.dp))
                        .pointerInput(Unit) {
                            detectVerticalDragGestures { change, dragAmount ->
                                change.consume()
                                latestOnDrag(dragAmount, size.height.toFloat())
                            }
                        }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    ZoomTickRuler(fraction = fraction, vertical = true, modifier = Modifier.fillMaxSize())
                }
            }
        }

        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(99.dp))
                .background(Color(0x99141820))
                .pointerInput(Unit) {
                    detectVerticalDragGestures { change, dragAmount ->
                        change.consume()
                        latestOnDrag(dragAmount, 180f * density)
                    }
                }
                .padding(horizontal = 4.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Reversed vertically so higher zoom (2.5x) sits at top and wide (0.7x) at bottom
            LensStopDots(
                cameraState = cameraState,
                reversed = true,
                onSelectLens = onSelectLens,
                onZoomTo = onZoomTo
            )
        }
    }
}

@Composable
private fun LensStopDots(
    cameraState: CameraUiState,
    reversed: Boolean = false,
    onSelectLens: (CameraLensProfile) -> Unit,
    onZoomTo: (Float) -> Unit
) {
    val lenses = cameraState.backLenses
    val activeLens = cameraState.activeLens
    val effZoom = cameraState.effectiveZoomRatio

    // Build ordered stops: detected hardware lenses + 2x digital fallback if no Telephoto exists
    val stops = remember(lenses, cameraState.globalMaxZoom) {
        val list = mutableListOf<Pair<CameraLensProfile?, Float>>()
        lenses.forEach { list += it to it.nominalZoom }
        if (lenses.none { it.role == LensRole.TELEPHOTO } && cameraState.globalMaxZoom >= 2.0f) {
            list += null to 2.0f
        }
        if (reversed) list.reversed() else list
    }

    val selectedStopIndex = remember(stops, activeLens, effZoom) {
        if (activeLens != null && !activeLens.isVirtualZoomStop && activeLens.role != LensRole.PRIMARY) {
            val explicitIdx = stops.indexOfFirst { it.first?.id == activeLens.id }
            if (explicitIdx >= 0) return@remember explicitIdx
        }
        val uwIdx = stops.indexOfFirst { it.first?.role == LensRole.ULTRA_WIDE }
        if (uwIdx >= 0 && effZoom < 0.92f) return@remember uwIdx

        val digitalOrVirtualTeleIdx = stops.indices.lastOrNull { idx ->
            val (lens, stopZoom) = stops[idx]
            val isTeleOrDigital = lens == null || lens.role == LensRole.TELEPHOTO
            isTeleOrDigital && effZoom >= stopZoom - 0.12f
        }
        if (digitalOrVirtualTeleIdx != null) return@remember digitalOrVirtualTeleIdx

        stops.indexOfFirst { it.first?.role == LensRole.PRIMARY }.coerceAtLeast(0)
    }

    stops.forEachIndexed { index, (lens, stopZoom) ->
        val isSelected = index == selectedStopIndex

        val label = if (isSelected) {
            CameraLensClassifier.formatZoomLabel(effZoom)
        } else {
            lens?.shortLabel ?: CameraLensClassifier.formatZoomLabel(stopZoom)
        }

        Box(
            modifier = Modifier
                .size(if (isSelected) 34.dp else 28.dp)
                .clip(CircleShape)
                .background(if (isSelected) Color(0xCC262B36) else Color.Transparent)
                .border(
                    width = if (isSelected) 1.dp else 0.dp,
                    color = if (isSelected) AppleAmber else Color.Transparent,
                    shape = CircleShape
                )
                .clickable(enabled = !cameraState.isRecording || (lens?.isVirtualZoomStop ?: true)) {
                    if (lens != null) onSelectLens(lens) else onZoomTo(stopZoom)
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (isSelected) AppleAmber else Color.White,
                fontSize = if (isSelected) 10.5.sp else 9.5.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun ZoomTickRuler(
    fraction: Float,
    vertical: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val ticks = 24
        if (vertical) {
            val h = size.height
            val cx = size.width / 2f
            for (i in 0..ticks) {
                val t = i.toFloat() / ticks
                val y = h * (1f - t)
                val major = i % 6 == 0
                val halfLen = if (major) 7.dp.toPx() else 3.5.dp.toPx()
                drawLine(
                    color = if (major) Color.White else Color(0x88FFFFFF),
                    start = Offset(cx - halfLen, y),
                    end = Offset(cx + halfLen, y),
                    strokeWidth = if (major) 1.5.dp.toPx() else 1.dp.toPx()
                )
            }
            val indicatorY = h * (1f - fraction.coerceIn(0f, 1f))
            drawLine(
                color = AppleAmber,
                start = Offset(2.dp.toPx(), indicatorY),
                end = Offset(size.width - 2.dp.toPx(), indicatorY),
                strokeWidth = 2.5.dp.toPx()
            )
        } else {
            val w = size.width
            val cy = size.height / 2f
            for (i in 0..ticks) {
                val t = i.toFloat() / ticks
                val x = w * t
                val major = i % 6 == 0
                val halfLen = if (major) 7.dp.toPx() else 3.5.dp.toPx()
                drawLine(
                    color = if (major) Color.White else Color(0x88FFFFFF),
                    start = Offset(x, cy - halfLen),
                    end = Offset(x, cy + halfLen),
                    strokeWidth = if (major) 1.5.dp.toPx() else 1.dp.toPx()
                )
            }
            val indicatorX = w * fraction.coerceIn(0f, 1f)
            drawLine(
                color = AppleAmber,
                start = Offset(indicatorX, 2.dp.toPx()),
                end = Offset(indicatorX, size.height - 2.dp.toPx()),
                strokeWidth = 2.5.dp.toPx()
            )
        }
    }
}

@Composable
private fun MinimalIconButton(
    onClick: () -> Unit,
    rotationDeg: Float = 0f,
    content: @Composable () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(36.dp)
            .rotate(rotationDeg)
    ) {
        content()
    }
}

@Composable
private fun AppleModeText(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Text(
        text = label,
        color = if (selected) AppleAmber else Color(0xAAFFFFFF),
        fontSize = 12.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        letterSpacing = 0.8.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

@Composable
private fun GalleryThumbButton(
    galleryThumb: Bitmap?,
    lastCaptured: CapturedMediaResult?,
    enabled: Boolean,
    iconRotation: Float,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF1C2028))
            .border(1.2.dp, Color(0x55FFFFFF), RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .rotate(iconRotation),
        contentAlignment = Alignment.Center
    ) {
        if (galleryThumb != null) {
            Image(
                bitmap = galleryThumb.asImageBitmap(),
                contentDescription = "Open Gallery",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = if (lastCaptured?.isVideo == true) Icons.Rounded.Videocam else Icons.Rounded.PhotoLibrary,
                contentDescription = "Open Gallery",
                tint = Color.White,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun ShutterButton(
    cameraState: CameraUiState,
    onCapturePhoto: () -> Unit,
    onToggleVideo: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(68.dp)
            .clip(CircleShape)
            .border(3.dp, Color.White, CircleShape)
            .clickable(enabled = !cameraState.isCapturingPhoto) {
                if (cameraState.captureMode == CaptureMode.PHOTO) {
                    onCapturePhoto()
                } else {
                    onToggleVideo()
                }
            },
        contentAlignment = Alignment.Center
    ) {
        when {
            cameraState.isCapturingPhoto -> {
                CircularProgressIndicator(
                    color = AppleAmber,
                    modifier = Modifier.size(30.dp),
                    strokeWidth = 3.dp
                )
            }
            cameraState.captureMode == CaptureMode.PHOTO -> {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                )
            }
            cameraState.isRecording -> {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color(0xFFEF4444))
                )
            }
            else -> {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFEF4444))
                )
            }
        }
    }
}

@Composable
private fun FlipLensButton(
    enabled: Boolean,
    iconRotation: Float,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(Color(0xFF1C2028))
            .clickable(enabled = enabled, onClick = onClick)
            .rotate(iconRotation),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.Cameraswitch,
            contentDescription = "Switch Camera",
            tint = Color.White,
            modifier = Modifier.size(22.dp)
        )
    }
}

private fun flashIcon(flash: FlashSetting) = when (flash) {
    FlashSetting.OFF -> Icons.Rounded.FlashOff
    FlashSetting.ON -> Icons.Rounded.FlashOn
    FlashSetting.AUTO -> Icons.Rounded.FlashAuto
}

private fun shortMapTypeLabel(mapType: MapTypeOption) = when (mapType) {
    MapTypeOption.NORMAL -> "STR"
    MapTypeOption.SATELLITE -> "SAT"
    MapTypeOption.HYBRID -> "HYB"
    MapTypeOption.TERRAIN -> "TER"
}

@Composable
private fun PermissionGateScreen(
    onRequestPermissions: () -> Unit,
    onOpenAppSettings: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF090C10)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "GeoLens",
                color = Color(0xFF38BDF8),
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "GPS Map Camera",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "Camera, Precise GPS Location, and Microphone access are required so photos and videos captured from GeoLens embed exact coordinates, satellite map thumbnail, and street address cleanly at the bottom.",
                color = Color(0xFFCBD5E1),
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(24.dp))
            Button(
                onClick = onRequestPermissions,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Grant Camera & GPS Permissions")
            }
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onOpenAppSettings,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Open App Settings")
            }
        }
    }
}

private fun checkCorePermissions(context: android.content.Context): Boolean {
    val cam = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    return cam && (fine || coarse)
}
