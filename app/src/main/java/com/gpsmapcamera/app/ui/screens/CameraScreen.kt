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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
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
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.gpsmapcamera.app.ui.components.LiquidGlassCircleButton
import com.gpsmapcamera.app.ui.components.LiquidGlassPill
import com.gpsmapcamera.app.ui.components.LiquidGlassTokens
import com.gpsmapcamera.app.ui.components.liquidGlass
import com.gpsmapcamera.app.ui.components.liquidPressClickable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

private val AppleAmber = Color(0xFFFFD60A)

internal data class PortraitViewfinderFrame(
    val widthDp: Float,
    val heightDp: Float,
    val topOffsetDp: Float,
    val resolvedAspect: Float,
    val isFullWidthOverlayMode: Boolean
)

/**
 * Computes full-width Portrait viewfinder dimensions across 3:4, 9:16, 1:1, Full, and Video.
 * On tall screens, 9:16, Full, and Video span full screen width and allow Liquid Glass HUD
 * bars to float cleanly over top/bottom edges instead of shrinking the preview into a small box.
 */
internal fun computePortraitViewfinderFrame(
    fullWidthDp: Float,
    fullHeightDp: Float,
    fixedTargetAspect: Float?,
    topHudClearanceDp: Float,
    bottomDockClearanceDp: Float
): PortraitViewfinderFrame {
    val safeW = fullWidthDp.coerceAtLeast(120f)
    val safeH = fullHeightDp.coerceAtLeast(240f)
    val screenAspect = safeW / safeH
    val resolvedAspect = fixedTargetAspect ?: screenAspect

    val (frameW, frameH) = if (fixedTargetAspect == null) {
        safeW to safeH
    } else if (screenAspect <= resolvedAspect) {
        safeW to (safeW / resolvedAspect)
    } else {
        (safeH * resolvedAspect) to safeH
    }

    val clearMidHeight = (safeH - topHudClearanceDp - bottomDockClearanceDp).coerceAtLeast(140f)
    val overlapsHud = fixedTargetAspect == null || frameH > clearMidHeight

    val topOffset = when {
        fixedTargetAspect == null -> 0f
        !overlapsHud -> topHudClearanceDp + (clearMidHeight - frameH) / 2f
        else -> ((safeH - frameH) * 0.34f).coerceAtLeast(0f)
    }

    return PortraitViewfinderFrame(
        widthDp = frameW,
        heightDp = frameH,
        topOffsetDp = topOffset,
        resolvedAspect = resolvedAspect,
        isFullWidthOverlayMode = overlapsHud
    )
}

@Composable
fun CameraScreen(
    cameraController: NativeCameraController,
    cameraState: CameraUiState,
    snapshotFlow: StateFlow<LocationSnapshot>,
    mapBitmapFlow: StateFlow<Bitmap?>,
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
    val rotationState = animateFloatAsState(
        targetValue = relativeDeltaDeg,
        label = "hudIconRotation"
    )
    val rotationProvider: () -> Float = remember(rotationState) { { rotationState.value } }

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
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(lifecycleOwner, previewView) {
        cameraController.startOrientationTracking()
        cameraController.bind(lifecycleOwner, previewView)
        onDispose {
            cameraController.stopOrientationTracking()
            cameraController.unbindPreviewWhenHidden()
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

    val shutterBlinkAlpha = remember { Animatable(0f) }
    LaunchedEffect(cameraState.captureShutterCount) {
        if (cameraState.captureShutterCount > 0L) {
            shutterBlinkAlpha.snapTo(0.45f)
            shutterBlinkAlpha.animateTo(0f, animationSpec = tween(durationMillis = 120))
        }
    }

    val interactivePreviewBox: @Composable (Modifier, Dp, Boolean, Boolean, @Composable BoxScope.() -> Unit) -> Unit =
        { frameModifier, bezelRadius, hideBezelBorder, showErrorLower, extraOverlays ->
            val borderModifier = if (hideBezelBorder) {
                Modifier.clipToBounds()
            } else {
                Modifier
                    .clip(RoundedCornerShape(bezelRadius))
                    .clipToBounds()
                    .border(
                        width = 0.7.dp,
                        brush = Brush.linearGradient(
                            listOf(
                                Color(0x3DFFFFFF),
                                Color(0x12FFFFFF),
                                Color(0x28FFFFFF)
                            )
                        ),
                        shape = RoundedCornerShape(bezelRadius)
                    )
            }

            Box(
                modifier = frameModifier
                    .then(borderModifier)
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
                    update = { pv ->
                        val nextTag = "${cameraState.captureMode.name}:${config.aspectRatio.name}:$isLandscape"
                        if (pv.scaleType != PreviewView.ScaleType.FILL_CENTER) {
                            pv.scaleType = PreviewView.ScaleType.FILL_CENTER
                        }
                        if (pv.tag != nextTag) {
                            pv.tag = nextTag
                            pv.requestLayout()
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                )

                // Crisp instant shutter curtain pulse right when exposure frame locks (draw-phase only)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind {
                            val a = shutterBlinkAlpha.value
                            if (a > 0.005f) {
                                drawRect(Color.White, alpha = a)
                            }
                        }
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

                extraOverlays()

                cameraState.errorMessage?.let { msg ->
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(horizontal = 12.dp, vertical = if (showErrorLower) 92.dp else 14.dp)
                            .liquidGlass(
                                shape = RoundedCornerShape(99.dp),
                                tintColor = Color(0xFFDC2626),
                                surfaceAlphaScale = 1.4f
                            )
                            .liquidPressClickable { cameraController.clearError() }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(text = msg, color = Color.White, fontSize = 11.sp)
                    }
                }
            }
        }

    if (isLandscape) {
        // Apple iOS 26 Liquid Glass Landscape: [Floating Glass Left Utilities] | [Viewfinder + Right Zoom] | [Right Shutter Rail]
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .displayCutoutPadding()
                .navigationBarsPadding()
        ) {
            // Left Liquid Glass control rail (66dp) outside viewfinder
            Column(
                modifier = Modifier
                    .width(66.dp)
                    .fillMaxHeight()
                    .background(Color.Black)
                    .padding(vertical = 10.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .liquidGlass(shape = RoundedCornerShape(99.dp))
                        .padding(horizontal = 7.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    GlassIconClusterItem(
                        onClick = onOpenSettings,
                        rotationProvider = rotationProvider
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Settings",
                            tint = Color.White,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    GlassHorizontalDivider()
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onCycleMapType)
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Layers,
                            contentDescription = "Map Layer",
                            tint = LiquidGlassTokens.AccentSky,
                            modifier = Modifier
                                .size(17.dp)
                                .graphicsLayer { rotationZ = rotationProvider() }
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = shortMapTypeLabel(config.mapType),
                            color = Color.White,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .liquidGlass(shape = RoundedCornerShape(99.dp))
                        .padding(horizontal = 5.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    AnimatedContent(
                        targetState = cameraState.captureMode == CaptureMode.PHOTO,
                        transitionSpec = {
                            (fadeIn(tween(200)) + scaleIn(initialScale = 0.84f, animationSpec = tween(220)))
                                .togetherWith(fadeOut(tween(150)) + scaleOut(targetScale = 0.84f, animationSpec = tween(170)))
                        },
                        label = "landscapeAspectFpsSwitch"
                    ) { isPhotoMode ->
                        if (isPhotoMode) {
                            HudControlPill(
                                label = config.aspectRatio.shortLabel,
                                highlighted = config.aspectRatio != AspectRatioOption.RATIO_3_4,
                                enabled = true,
                                compactInner = true,
                                onClick = onCycleAspectRatio
                            )
                        } else {
                            HudControlPill(
                                label = "${config.videoFps.shortLabel}F",
                                highlighted = config.videoFps != VideoFpsOption.AUTO,
                                enabled = !cameraState.isRecording,
                                compactInner = true,
                                onClick = onCycleVideoFps
                            )
                        }
                    }

                    GlassHorizontalDivider()

                    HudControlPill(
                        label = "HDR",
                        highlighted = config.hdrEnabled,
                        enabled = !cameraState.isRecording,
                        compactInner = true,
                        onClick = onToggleHdr
                    )
                }

                if (cameraState.hasFlashUnit) {
                    val flashTint by animateColorAsState(
                        targetValue = if (cameraState.flashSetting != FlashSetting.OFF) AppleAmber else Color.White,
                        animationSpec = LiquidGlassTokens.softTween(),
                        label = "landscapeFlashTint"
                    )
                    LiquidGlassCircleButton(
                        onClick = { cameraController.cycleFlash() },
                        highlighted = cameraState.flashSetting != FlashSetting.OFF,
                        modifier = Modifier.size(38.dp)
                    ) {
                        AnimatedContent(
                            targetState = cameraState.flashSetting,
                            transitionSpec = {
                                (fadeIn(tween(180)) + scaleIn(initialScale = 0.75f))
                                    .togetherWith(fadeOut(tween(140)) + scaleOut(targetScale = 0.75f))
                            },
                            label = "landscapeFlashIcon"
                        ) { f ->
                            Icon(
                                imageVector = flashIcon(f),
                                contentDescription = "Flash",
                                tint = flashTint,
                                modifier = Modifier
                                    .size(19.dp)
                                    .graphicsLayer { rotationZ = rotationProvider() }
                            )
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.size(38.dp))
                }
            }

            // Center Viewfinder (takes all remaining horizontal space cleanly)
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(vertical = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                val availAspect = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else 1.77f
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

                interactivePreviewBox(frameModifier, 18.dp, false, false) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 8.dp)
                    ) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = cameraState.isRecording,
                            enter = fadeIn() + scaleIn(initialScale = 0.85f) + expandVertically(),
                            exit = fadeOut() + scaleOut(targetScale = 0.85f) + shrinkVertically()
                        ) {
                            RecordingBadge(durationSec = cameraState.recordingDurationSec)
                        }

                        androidx.compose.animation.AnimatedVisibility(
                            visible = !cameraState.isRecording && cameraState.processingPhotoCount > 0,
                            enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.88f),
                            exit = fadeOut(tween(240)) + scaleOut(targetScale = 0.90f)
                        ) {
                            RefiningPhotoBadge()
                        }
                    }

                    LiveBottomGpsStampCard(
                        snapshotFlow = snapshotFlow,
                        mapBitmapFlow = mapBitmapFlow,
                        config = config,
                        compact = true,
                        onCardClick = { showLocationSheet = true },
                        onRefreshClick = onRefreshLocation,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 8.dp, bottom = 8.dp, end = 64.dp)
                            .widthIn(max = 420.dp)
                    )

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
                                cameraController.dragZoomByFraction(-(deltaY / heightPx.coerceAtLeast(120f)))
                            },
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 6.dp)
                        )
                    }
                }
            }

            // Right Liquid Glass Shutter Rail (98dp)
            Column(
                modifier = Modifier
                    .width(98.dp)
                    .fillMaxHeight()
                    .background(Color.Black)
                    .padding(vertical = 12.dp, horizontal = 6.dp),
                verticalArrangement = Arrangement.SpaceEvenly,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                FlipLensButton(
                    enabled = !cameraState.isRecording,
                    rotationProvider = rotationProvider
                ) { cameraController.toggleLens() }

                LiquidModeSwitcher(
                    captureMode = cameraState.captureMode,
                    enabled = !cameraState.isRecording,
                    vertical = true,
                    onSelectMode = { cameraController.setCaptureMode(it) }
                )

                ShutterButton(
                    cameraState = cameraState,
                    onCapturePhoto = {
                        cameraController.capturePhoto(
                            snapshot = snapshotFlow.value,
                            mapBitmap = mapBitmapFlow.value,
                            config = config,
                            targetAspectRatio = measuredPhotoTargetAspect,
                            onComplete = onMediaCaptured
                        )
                    },
                    onToggleVideo = { cameraController.toggleVideoRecording(snapshotFlow.value, onMediaCaptured) }
                )

                GalleryThumbButton(
                    galleryThumb = galleryThumb,
                    lastCaptured = lastCaptured,
                    enabled = !cameraState.isRecording,
                    rotationProvider = rotationProvider,
                    onClick = onOpenGallery
                )
            }
        }
    } else {
        // Apple iOS 26 Liquid Glass Full-Screen Portrait Stage:
        // Full/9:16/Video fill full screen width edge-to-edge under floating translucent Liquid Glass bars;
        // 3:4 & 1:1 fit full width inside the unobstructed middle window between top & bottom HUDs.
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val topHudClearance = statusTop + 56.dp
            val bottomDockClearance = navBottom + if (cameraState.lensFacing == CameraSelector.LENS_FACING_BACK) 184.dp else 132.dp

            val frame = computePortraitViewfinderFrame(
                fullWidthDp = maxWidth.value,
                fullHeightDp = maxHeight.value,
                fixedTargetAspect = fixedTargetAspect,
                topHudClearanceDp = topHudClearance.value,
                bottomDockClearanceDp = bottomDockClearance.value
            )
            measuredPhotoTargetAspect = frame.resolvedAspect

            val isFullScreenAspect = cameraState.captureMode == CaptureMode.PHOTO &&
                config.aspectRatio == AspectRatioOption.FULL

            val animFrameW by animateDpAsState(
                targetValue = frame.widthDp.dp,
                animationSpec = spring(dampingRatio = 0.84f, stiffness = 420f),
                label = "portraitFrameW"
            )
            val animFrameH by animateDpAsState(
                targetValue = frame.heightDp.dp,
                animationSpec = spring(dampingRatio = 0.84f, stiffness = 420f),
                label = "portraitFrameH"
            )
            val animTopOffsetState = animateDpAsState(
                targetValue = frame.topOffsetDp.dp,
                animationSpec = spring(dampingRatio = 0.84f, stiffness = 420f),
                label = "portraitTopOffset"
            )
            val animBezelRadius by animateDpAsState(
                targetValue = if (isFullScreenAspect) 0.dp else 20.dp,
                animationSpec = spring(dampingRatio = 0.85f, stiffness = 400f),
                label = "portraitBezelRadius"
            )

            interactivePreviewBox(
                Modifier
                    .align(Alignment.TopCenter)
                    .offset { IntOffset(0, animTopOffsetState.value.roundToPx()) }
                    .size(width = animFrameW, height = animFrameH),
                animBezelRadius,
                isFullScreenAspect,
                frame.isFullWidthOverlayMode
            ) {
                AnimatedVisibility(
                    visible = cameraState.isRecording && !frame.isFullWidthOverlayMode,
                    enter = fadeIn() + scaleIn(initialScale = 0.85f) + expandVertically(),
                    exit = fadeOut() + scaleOut(targetScale = 0.85f) + shrinkVertically(),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 10.dp)
                ) {
                    RecordingBadge(durationSec = cameraState.recordingDurationSec)
                }

                AnimatedVisibility(
                    visible = !cameraState.isRecording && cameraState.processingPhotoCount > 0 && !frame.isFullWidthOverlayMode,
                    enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.88f),
                    exit = fadeOut(tween(240)) + scaleOut(targetScale = 0.90f),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 10.dp)
                ) {
                    RefiningPhotoBadge()
                }

                // In 3:4 & 1:1 modes, card tucks inside bottom of framed viewfinder
                if (!frame.isFullWidthOverlayMode) {
                    LiveBottomGpsStampCard(
                        snapshotFlow = snapshotFlow,
                        mapBitmapFlow = mapBitmapFlow,
                        config = config,
                        compact = false,
                        onCardClick = { showLocationSheet = true },
                        onRefreshClick = onRefreshLocation,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                    )
                }
            }

            // Floating Top Liquid Glass Control Bar (cleanly clear of status bar, zero ± accuracy pill)
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // Left Liquid Glass Pill: Flash + HDR (upright text labels!)
                    Row(
                        modifier = Modifier
                            .liquidGlass(shape = RoundedCornerShape(99.dp))
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (cameraState.hasFlashUnit) {
                            val portraitFlashTint by animateColorAsState(
                                targetValue = if (cameraState.flashSetting != FlashSetting.OFF) AppleAmber else Color.White,
                                animationSpec = LiquidGlassTokens.softTween(),
                                label = "portraitFlashTint"
                            )
                            GlassIconClusterItem(
                                onClick = { cameraController.cycleFlash() },
                                highlighted = cameraState.flashSetting != FlashSetting.OFF,
                                rotationProvider = rotationProvider
                            ) {
                                AnimatedContent(
                                    targetState = cameraState.flashSetting,
                                    transitionSpec = {
                                        (fadeIn(tween(180)) + scaleIn(initialScale = 0.75f))
                                            .togetherWith(fadeOut(tween(140)) + scaleOut(targetScale = 0.75f))
                                    },
                                    label = "portraitFlashIcon"
                                ) { f ->
                                    Icon(
                                        imageVector = flashIcon(f),
                                        contentDescription = "Flash",
                                        tint = portraitFlashTint,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                            GlassVerticalDivider()
                        }

                        HudControlPill(
                            label = "HDR",
                            highlighted = config.hdrEnabled,
                            enabled = !cameraState.isRecording,
                            compactInner = true,
                            onClick = onToggleHdr
                        )
                    }

                    // Right Liquid Glass Pill: Aspect/FPS + Map Layer + Settings
                    Row(
                        modifier = Modifier
                            .liquidGlass(shape = RoundedCornerShape(99.dp))
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        AnimatedContent(
                            targetState = cameraState.captureMode == CaptureMode.PHOTO,
                            transitionSpec = {
                                (fadeIn(tween(200)) + scaleIn(initialScale = 0.85f))
                                    .togetherWith(fadeOut(tween(150)) + scaleOut(targetScale = 0.85f))
                            },
                            label = "portraitAspectFpsSwitch"
                        ) { isPhotoMode ->
                            if (isPhotoMode) {
                                HudControlPill(
                                    label = config.aspectRatio.shortLabel,
                                    highlighted = config.aspectRatio != AspectRatioOption.RATIO_3_4,
                                    enabled = true,
                                    compactInner = true,
                                    onClick = onCycleAspectRatio
                                )
                            } else {
                                HudControlPill(
                                    label = if (config.videoFps == VideoFpsOption.AUTO) "AUTO" else "${config.videoFps.targetFps}p",
                                    highlighted = config.videoFps != VideoFpsOption.AUTO,
                                    enabled = !cameraState.isRecording,
                                    compactInner = true,
                                    onClick = onCycleVideoFps
                                )
                            }
                        }

                        GlassVerticalDivider()

                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .liquidPressClickable(onClick = onCycleMapType)
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Layers,
                                contentDescription = "Map Layer",
                                tint = LiquidGlassTokens.AccentSky,
                                modifier = Modifier
                                    .size(13.dp)
                                    .graphicsLayer { rotationZ = rotationProvider() }
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            AnimatedContent(
                                targetState = shortMapTypeLabel(config.mapType),
                                transitionSpec = {
                                    (slideInVertically { it / 2 } + fadeIn(tween(180)))
                                        .togetherWith(slideOutVertically { -it / 2 } + fadeOut(tween(140)))
                                },
                                label = "portraitMapLabel"
                            ) { mapLabel ->
                                Text(
                                    text = mapLabel,
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        GlassVerticalDivider()

                        GlassIconClusterItem(
                            onClick = onOpenSettings,
                            rotationProvider = rotationProvider
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = "Settings",
                                tint = Color.White,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = cameraState.isRecording && frame.isFullWidthOverlayMode,
                    enter = fadeIn() + scaleIn(initialScale = 0.85f) + expandVertically(),
                    exit = fadeOut() + scaleOut(targetScale = 0.85f) + shrinkVertically(),
                    modifier = Modifier.padding(top = 6.dp)
                ) {
                    RecordingBadge(durationSec = cameraState.recordingDurationSec)
                }

                AnimatedVisibility(
                    visible = !cameraState.isRecording && cameraState.processingPhotoCount > 0 && frame.isFullWidthOverlayMode,
                    enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.88f) + expandVertically(),
                    exit = fadeOut(tween(240)) + scaleOut(targetScale = 0.90f) + shrinkVertically(),
                    modifier = Modifier.padding(top = 6.dp)
                ) {
                    RefiningPhotoBadge()
                }
            }

            // Floating Bottom Liquid Glass Dock (sits cleanly over bottom edge in 9:16/Full/Video with full-width GPS card above it!)
            val dockModifier = if (frame.isFullWidthOverlayMode) {
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color(0x55000000),
                                Color(0xB8000000)
                            )
                        )
                    )
                    .navigationBarsPadding()
                    .padding(top = 6.dp, bottom = 14.dp)
            } else {
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(top = 8.dp, bottom = 14.dp)
            }

            Column(
                modifier = dockModifier,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (frame.isFullWidthOverlayMode) {
                    LiveBottomGpsStampCard(
                        snapshotFlow = snapshotFlow,
                        mapBitmapFlow = mapBitmapFlow,
                        config = config,
                        compact = false,
                        onCardClick = { showLocationSheet = true },
                        onRefreshClick = onRefreshLocation,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp)
                    )
                }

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

                LiquidModeSwitcher(
                    captureMode = cameraState.captureMode,
                    enabled = !cameraState.isRecording,
                    vertical = false,
                    onSelectMode = { cameraController.setCaptureMode(it) }
                )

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
                        rotationProvider = rotationProvider,
                        onClick = onOpenGallery
                    )
                    ShutterButton(
                        cameraState = cameraState,
                        onCapturePhoto = {
                            cameraController.capturePhoto(
                                snapshot = snapshotFlow.value,
                                mapBitmap = mapBitmapFlow.value,
                                config = config,
                                targetAspectRatio = measuredPhotoTargetAspect,
                                onComplete = onMediaCaptured
                            )
                        },
                        onToggleVideo = { cameraController.toggleVideoRecording(snapshotFlow.value, onMediaCaptured) }
                    )
                    FlipLensButton(
                        enabled = !cameraState.isRecording,
                        rotationProvider = rotationProvider
                    ) { cameraController.toggleLens() }
                }
            }
        }
    }

    if (showLocationSheet) {
        LocationDetailsSheet(
            snapshotFlow = snapshotFlow,
            mapBitmapFlow = mapBitmapFlow,
            config = config,
            onRefresh = onRefreshLocation,
            onDismiss = { showLocationSheet = false }
        )
    }
}

/**
 * Isolates high-frequency 1 Hz timestamp & compass recompositions solely to the bottom card
 * so the camera viewfinder and surrounding HUD never recompose on GPS/clock ticks.
 */
@Composable
private fun LiveBottomGpsStampCard(
    snapshotFlow: StateFlow<LocationSnapshot>,
    mapBitmapFlow: StateFlow<Bitmap?>,
    config: StampConfig,
    compact: Boolean,
    onCardClick: () -> Unit,
    onRefreshClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val snapshot by snapshotFlow.collectAsStateWithLifecycle()
    val mapBitmap by mapBitmapFlow.collectAsStateWithLifecycle()
    BottomGpsStampCard(
        snapshot = snapshot,
        mapBitmap = mapBitmap,
        config = config,
        onCardClick = onCardClick,
        onRefreshClick = onRefreshClick,
        modifier = modifier,
        compact = compact
    )
}

/**
 * Liquid Glass pill control toggle with flowing highlight fade, water-like label transition, and press bounce.
 */
@Composable
private fun HudControlPill(
    label: String,
    highlighted: Boolean,
    enabled: Boolean,
    compactInner: Boolean = false,
    onClick: () -> Unit
) {
    val highlightFrac by animateFloatAsState(
        targetValue = if (highlighted) 1f else 0f,
        animationSpec = LiquidGlassTokens.flowSpring(),
        label = "hudPillHighlight"
    )
    val textColor by animateColorAsState(
        targetValue = if (highlighted) AppleAmber else Color(0xFFF1F5F9),
        animationSpec = LiquidGlassTokens.softTween(),
        label = "hudPillText"
    )

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .liquidPressClickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        val bgAlpha = if (compactInner) highlightFrac else 1f
        if (bgAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer { alpha = bgAlpha }
                    .liquidGlass(shape = RoundedCornerShape(99.dp), highlightAmount = highlightFrac)
            )
        }
        AnimatedContent(
            targetState = label,
            transitionSpec = {
                (slideInVertically { it / 2 } + fadeIn(tween(180)))
                    .togetherWith(slideOutVertically { -it / 2 } + fadeOut(tween(140)))
            },
            label = "hudPillLabel"
        ) { animatedLabel ->
            Text(
                text = animatedLabel,
                color = textColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun GlassIconClusterItem(
    onClick: () -> Unit,
    highlighted: Boolean = false,
    rotationProvider: () -> Float = { 0f },
    content: @Composable () -> Unit
) {
    val highlightFrac by animateFloatAsState(
        targetValue = if (highlighted) 1f else 0f,
        animationSpec = LiquidGlassTokens.flowSpring(),
        label = "clusterIconHighlight"
    )
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .liquidPressClickable(onClick = onClick)
            .graphicsLayer { rotationZ = rotationProvider() },
        contentAlignment = Alignment.Center
    ) {
        if (highlightFrac > 0.01f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer { alpha = highlightFrac }
                    .liquidGlass(shape = CircleShape, highlightAmount = highlightFrac)
            )
        }
        content()
    }
}

@Composable
private fun GlassVerticalDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(14.dp)
            .background(Color(0x2BFFFFFF))
    )
}

@Composable
private fun GlassHorizontalDivider() {
    Box(
        modifier = Modifier
            .width(20.dp)
            .height(1.dp)
            .background(Color(0x2BFFFFFF))
    )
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

    val evFractionRaw = NativeCameraController.exposureIndexToFraction(
        index = cameraState.exposureIndex,
        minIdx = cameraState.exposureMinIndex,
        maxIdx = cameraState.exposureMaxIndex
    )
    val evFraction by animateFloatAsState(
        targetValue = evFractionRaw,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 460f),
        label = "evSliderFraction"
    )
    val evValue = cameraState.exposureIndex * cameraState.exposureStepEv

    val appearScale = remember(tapOffset) { Animatable(0.76f) }
    LaunchedEffect(tapOffset) {
        appearScale.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.65f, stiffness = 420f)
        )
    }

    // Focus Reticle (also accepts vertical drag so user can swipe immediately on the reticle)
    Box(
        modifier = Modifier
            .offset { IntOffset(reticleLeft.roundToInt(), reticleTop.roundToInt()) }
            .graphicsLayer {
                scaleX = appearScale.value
                scaleY = appearScale.value
            }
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
                .graphicsLayer {
                    scaleX = appearScale.value
                    scaleY = appearScale.value
                }
                .width(sliderHitWidthDp)
                .height(sliderHeightDp)
                .liquidGlass(shape = RoundedCornerShape(99.dp), surfaceAlphaScale = 1.15f)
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
            AnimatedVisibility(
                visible = cameraState.exposureIndex != 0,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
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
private fun RecordingBadge(durationSec: Long, modifier: Modifier = Modifier) {
    val mins = durationSec / 60
    val secs = durationSec % 60
    Row(
        modifier = modifier
            .liquidGlass(
                shape = RoundedCornerShape(99.dp),
                tintColor = Color(0xFFDC2626),
                surfaceAlphaScale = 1.55f
            )
            .padding(horizontal = 12.dp, vertical = 4.5.dp),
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

@Composable
private fun RefiningPhotoBadge(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .liquidGlass(shape = RoundedCornerShape(99.dp), highlighted = true)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(AppleAmber)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = "Enhancing photo…",
            color = Color.White,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/**
 * Apple iOS 26 Liquid Glass Horizontal Lens Dots + Precision Logarithmic Zoom Slider (Portrait).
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
        // Precision tick ruler expands and shrinks fluidly like liquid
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = spring(dampingRatio = 0.74f, stiffness = 360f)) +
                fadeIn(tween(180)) +
                scaleIn(initialScale = 0.90f, animationSpec = spring(dampingRatio = 0.74f, stiffness = 360f)),
            exit = shrinkVertically(animationSpec = tween(180)) +
                fadeOut(tween(160)) +
                scaleOut(targetScale = 0.92f, animationSpec = tween(160))
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                LiquidGlassPill {
                    Text(
                        text = "${CameraLensClassifier.formatZoomLabel(effZoom)}  •  ${cameraState.activeLensLabel}",
                        color = AppleAmber,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 3.5.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .width(244.dp)
                        .height(28.dp)
                        .liquidGlass(shape = RoundedCornerShape(99.dp))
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

        // Floating Liquid Glass lens selector capsule (drag sideways directly on strip to zoom!)
        Box(
            modifier = Modifier
                .liquidGlass(shape = RoundedCornerShape(99.dp))
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, dragAmount ->
                        change.consume()
                        latestOnDrag(dragAmount, 220f * density)
                    }
                }
                .padding(horizontal = 5.dp, vertical = 3.5.dp)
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
 * Apple iOS 26 Liquid Glass Vertical Lens Dots + Precision Logarithmic Zoom Slider (Landscape right edge).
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
            enter = expandHorizontally(animationSpec = spring(dampingRatio = 0.74f, stiffness = 360f)) +
                fadeIn(tween(180)) +
                scaleIn(initialScale = 0.90f, animationSpec = spring(dampingRatio = 0.74f, stiffness = 360f)),
            exit = shrinkHorizontally(animationSpec = tween(180)) +
                fadeOut(tween(160)) +
                scaleOut(targetScale = 0.92f, animationSpec = tween(160))
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LiquidGlassPill {
                    Text(
                        text = CameraLensClassifier.formatZoomLabel(effZoom),
                        color = AppleAmber,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .width(28.dp)
                        .height(172.dp)
                        .liquidGlass(shape = RoundedCornerShape(99.dp))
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

        Box(
            modifier = Modifier
                .liquidGlass(shape = RoundedCornerShape(99.dp))
                .pointerInput(Unit) {
                    detectVerticalDragGestures { change, dragAmount ->
                        change.consume()
                        latestOnDrag(dragAmount, 180f * density)
                    }
                }
                .padding(horizontal = 3.5.dp, vertical = 5.dp)
        ) {
            // Reversed vertically so higher zoom (3x) sits at top and wide (0.7x) at bottom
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

    val slotSize = 34.dp
    val baseOrb = 30.dp
    val clampedIdx = selectedStopIndex.coerceIn(0, (stops.size - 1).coerceAtLeast(0))
    val animIdxState = animateFloatAsState(
        targetValue = clampedIdx.toFloat(),
        animationSpec = LiquidGlassTokens.flowSpring(),
        label = "slidingLensOrbIndex"
    )

    if (stops.isEmpty()) return

    Box {
        // Layer 1: Flowing golden Liquid Glass droplet orb gliding across lens slots (layout/layer phase only)
        Box(
            modifier = Modifier
                .offset {
                    val idx = animIdxState.value
                    val slotPx = slotSize.toPx()
                    val orbPx = baseOrb.toPx()
                    val centerPad = (slotPx - orbPx) / 2f
                    if (reversed) {
                        IntOffset(centerPad.roundToInt(), (slotPx * idx + centerPad).roundToInt())
                    } else {
                        IntOffset((slotPx * idx + centerPad).roundToInt(), centerPad.roundToInt())
                    }
                }
                .size(baseOrb)
                .graphicsLayer {
                    val idx = animIdxState.value
                    val stretchFrac = (sin(PI * abs(idx - idx.roundToInt()))).toFloat().coerceIn(0f, 1f)
                    if (reversed) {
                        scaleX = 1f - 0.09f * stretchFrac
                        scaleY = 1f + 0.24f * stretchFrac
                    } else {
                        scaleX = 1f + 0.24f * stretchFrac
                        scaleY = 1f - 0.09f * stretchFrac
                    }
                }
                .liquidGlass(shape = CircleShape, highlighted = true, borderWidth = 1.dp)
        )

        // Layer 2: Fixed lens stop touch cells on top
        val cellContent: @Composable () -> Unit = {
            stops.forEachIndexed { index, (lens, stopZoom) ->
                val isSelected = index == selectedStopIndex
                val labelColor by animateColorAsState(
                    targetValue = if (isSelected) AppleAmber else Color(0xFFE2E8F0),
                    animationSpec = LiquidGlassTokens.softTween(),
                    label = "lensStopColor"
                )
                val label = if (isSelected) {
                    CameraLensClassifier.formatZoomLabel(effZoom)
                } else {
                    lens?.shortLabel ?: CameraLensClassifier.formatZoomLabel(stopZoom)
                }

                Box(
                    modifier = Modifier
                        .size(slotSize)
                        .clip(CircleShape)
                        .liquidPressClickable(
                            enabled = !cameraState.isRecording || (lens?.isVirtualZoomStop ?: true),
                            pressedScale = 0.88f
                        ) {
                            if (lens != null) onSelectLens(lens) else onZoomTo(stopZoom)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = labelColor,
                        fontSize = if (isSelected) 10.sp else 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (reversed) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { cellContent() }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) { cellContent() }
        }
    }
}

@Composable
private fun ZoomTickRuler(
    fraction: Float,
    vertical: Boolean,
    modifier: Modifier = Modifier
) {
    val animFraction by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.84f, stiffness = 520f),
        label = "zoomRulerFraction"
    )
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
            val indicatorY = h * (1f - animFraction)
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
            val indicatorX = w * animFraction
            drawLine(
                color = AppleAmber,
                start = Offset(indicatorX, 2.dp.toPx()),
                end = Offset(indicatorX, size.height - 2.dp.toPx()),
                strokeWidth = 2.5.dp.toPx()
            )
        }
    }
}

/**
 * Flowing iOS 26 Liquid Glass Mode Switcher (`PHOTO` <-> `VIDEO`) where the highlighted
 * glass droplet glides seamlessly and stretches organically mid-travel like water.
 */
@Composable
private fun LiquidModeSwitcher(
    captureMode: CaptureMode,
    enabled: Boolean,
    vertical: Boolean,
    onSelectMode: (CaptureMode) -> Unit
) {
    val slideFractionState = animateFloatAsState(
        targetValue = if (captureMode == CaptureMode.VIDEO) 1f else 0f,
        animationSpec = LiquidGlassTokens.flowSpring(),
        label = "modeGlassSlide"
    )

    if (vertical) {
        val slotW = 74.dp
        val slotH = 32.dp

        Box(
            modifier = Modifier
                .liquidGlass(shape = RoundedCornerShape(22.dp))
                .padding(horizontal = 4.dp, vertical = 4.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(slotW)
                    .height(slotH * 2)
            ) {
                // Sliding Liquid Glass droplet behind labels (layout/layer phase only)
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(0, (slotH.toPx() * slideFractionState.value).roundToInt())
                        }
                        .size(width = slotW, height = slotH)
                        .graphicsLayer {
                            val stretch = sin(PI * slideFractionState.value.coerceIn(0f, 1f)).toFloat()
                            scaleX = 1f - 0.08f * stretch
                            scaleY = 1f + 0.18f * stretch
                        }
                        .liquidGlass(
                            shape = RoundedCornerShape(99.dp),
                            highlighted = true,
                            borderWidth = 0.85.dp
                        )
                )

                Column(modifier = Modifier.fillMaxSize()) {
                    CaptureMode.entries.forEach { mode ->
                        val selected = captureMode == mode
                        val textColor by animateColorAsState(
                            targetValue = if (selected) AppleAmber else Color(0xCCF1F5F9),
                            animationSpec = LiquidGlassTokens.softTween(),
                            label = "vertModeText"
                        )
                        Box(
                            modifier = Modifier
                                .width(slotW)
                                .height(slotH)
                                .clip(RoundedCornerShape(99.dp))
                                .clickable(
                                    enabled = enabled,
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { onSelectMode(mode) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (mode == CaptureMode.PHOTO) "PHOTO" else "VIDEO",
                                color = textColor,
                                fontSize = 10.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                letterSpacing = 0.8.sp
                            )
                        }
                    }
                }
            }
        }
    } else {
        val slotW = 84.dp
        val slotH = 32.dp

        Box(
            modifier = Modifier
                .liquidGlass(shape = RoundedCornerShape(99.dp))
                .padding(horizontal = 4.dp, vertical = 3.5.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(slotW * 2)
                    .height(slotH)
            ) {
                // Sliding Liquid Glass droplet behind labels (layout/layer phase only)
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset((slotW.toPx() * slideFractionState.value).roundToInt(), 0)
                        }
                        .size(width = slotW, height = slotH)
                        .graphicsLayer {
                            val stretch = sin(PI * slideFractionState.value.coerceIn(0f, 1f)).toFloat()
                            scaleX = 1f + 0.16f * stretch
                            scaleY = 1f - 0.10f * stretch
                        }
                        .liquidGlass(
                            shape = RoundedCornerShape(99.dp),
                            highlighted = true,
                            borderWidth = 0.85.dp
                        )
                )

                Row(modifier = Modifier.fillMaxSize()) {
                    CaptureMode.entries.forEach { mode ->
                        val selected = captureMode == mode
                        val textColor by animateColorAsState(
                            targetValue = if (selected) AppleAmber else Color(0xCCF1F5F9),
                            animationSpec = LiquidGlassTokens.softTween(),
                            label = "horizModeText"
                        )
                        Box(
                            modifier = Modifier
                                .width(slotW)
                                .height(slotH)
                                .clip(RoundedCornerShape(99.dp))
                                .clickable(
                                    enabled = enabled,
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { onSelectMode(mode) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (mode == CaptureMode.PHOTO) "PHOTO" else "VIDEO",
                                color = textColor,
                                fontSize = 11.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                letterSpacing = 0.8.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GalleryThumbButton(
    galleryThumb: Bitmap?,
    lastCaptured: CapturedMediaResult?,
    enabled: Boolean,
    rotationProvider: () -> Float,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(46.dp)
            .liquidGlass(shape = RoundedCornerShape(13.dp), borderWidth = 1.dp)
            .liquidPressClickable(enabled = enabled, onClick = onClick)
            .graphicsLayer { rotationZ = rotationProvider() },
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
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val shutterScale by animateFloatAsState(
        targetValue = if (pressed || cameraState.isCapturingPhoto) 0.89f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 500f),
        label = "shutterLiquidPress"
    )
    val discSize by animateDpAsState(
        targetValue = if (cameraState.isRecording) 24.dp else 54.dp,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 400f),
        label = "shutterDiscSize"
    )
    val discRadius by animateDpAsState(
        targetValue = if (cameraState.isRecording) 6.dp else 27.dp,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 400f),
        label = "shutterDiscRadius"
    )
    val innerColor by animateColorAsState(
        targetValue = if (cameraState.captureMode == CaptureMode.PHOTO) Color.White else Color(0xFFEF4444),
        animationSpec = LiquidGlassTokens.softTween(240),
        label = "shutterInnerColor"
    )

    Box(
        modifier = Modifier
            .size(74.dp)
            .graphicsLayer {
                scaleX = shutterScale
                scaleY = shutterScale
            }
            .liquidGlass(
                shape = CircleShape,
                tintColor = if (cameraState.isRecording) Color(0xFFEF4444) else null,
                surfaceAlphaScale = 0.85f,
                borderWidth = 1.1.dp
            )
            .clickable(
                enabled = !cameraState.isCapturingPhoto,
                interactionSource = interactionSource,
                indication = null
            ) {
                if (cameraState.captureMode == CaptureMode.PHOTO) {
                    onCapturePhoto()
                } else {
                    onToggleVideo()
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .border(2.6.dp, Color.White, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(discSize)
                    .clip(RoundedCornerShape(discRadius))
                    .background(innerColor)
            )
        }
    }
}

@Composable
private fun FlipLensButton(
    enabled: Boolean,
    rotationProvider: () -> Float,
    onClick: () -> Unit
) {
    LiquidGlassCircleButton(
        enabled = enabled,
        onClick = onClick,
        modifier = Modifier
            .size(46.dp)
            .graphicsLayer { rotationZ = rotationProvider() }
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
