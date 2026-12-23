package com.gpsmapcamera.app

import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gpsmapcamera.app.camera.NativeCameraController
import com.gpsmapcamera.app.location.LocationEngine
import com.gpsmapcamera.app.location.MapTypeOption
import com.gpsmapcamera.app.maps.MapTileProvider
import com.gpsmapcamera.app.maps.ReverseGeocoder
import com.gpsmapcamera.app.stamp.AspectRatioOption
import com.gpsmapcamera.app.stamp.CapturedMediaResult
import com.gpsmapcamera.app.stamp.StampPrefsRepository
import com.gpsmapcamera.app.stamp.VideoFpsOption
import com.gpsmapcamera.app.ui.screens.CameraScreen
import com.gpsmapcamera.app.ui.screens.GalleryScreen
import com.gpsmapcamera.app.ui.screens.SettingsScreen
import com.gpsmapcamera.app.ui.theme.GpsMapCameraTheme
import android.os.Bundle
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine

private enum class AppRoute {
    CAMERA,
    GALLERY,
    SETTINGS
}

class MainActivity : ComponentActivity() {

    private lateinit var prefsRepo: StampPrefsRepository
    private lateinit var locationEngine: LocationEngine
    private lateinit var cameraController: NativeCameraController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        prefsRepo = StampPrefsRepository(applicationContext)
        locationEngine = LocationEngine(
            context = applicationContext,
            reverseGeocoder = ReverseGeocoder(applicationContext),
            mapTileProvider = MapTileProvider()
        )
        cameraController = NativeCameraController(applicationContext)

        setContent {
            GpsMapCameraTheme {
                val config by prefsRepo.config.collectAsStateWithLifecycle()
                val cameraState by cameraController.state.collectAsStateWithLifecycle()

                var route by remember { mutableStateOf(AppRoute.CAMERA) }
                var lastCaptured by remember { mutableStateOf<CapturedMediaResult?>(null) }
                var galleryInitialUri by remember { mutableStateOf<String?>(null) }

                LaunchedEffect(config) {
                    locationEngine.updateStampConfig(config)
                    cameraController.updateCaptureSettings(
                        photoResolution = config.photoResolution,
                        videoResolution = config.videoResolution,
                        aspectRatio = config.aspectRatio,
                        videoFps = config.videoFps,
                        hdrEnabled = config.hdrEnabled,
                        captureQualityMode = config.captureQualityMode
                    )
                }

                // Forward live GPS & map updates to video overlay in coroutines without forcing root Compose recomposition
                LaunchedEffect(Unit) {
                    combine(
                        locationEngine.snapshot,
                        locationEngine.mapBitmap,
                        prefsRepo.config
                    ) { snap, bmp, cfg ->
                        Triple(snap, bmp, cfg)
                    }.collectLatest { (snap, bmp, cfg) ->
                        cameraController.updateStampState(snap, bmp, cfg)
                    }
                }

                DisposableEffect(Unit) {
                    onDispose {
                        locationEngine.stop()
                        cameraController.release()
                    }
                }

                BackHandler(enabled = route != AppRoute.CAMERA) {
                    route = AppRoute.CAMERA
                }

                AnimatedContent(
                    targetState = route,
                    transitionSpec = {
                        (fadeIn(animationSpec = tween(220)) + scaleIn(initialScale = 0.96f, animationSpec = tween(240)))
                            .togetherWith(fadeOut(animationSpec = tween(160)) + scaleOut(targetScale = 0.97f, animationSpec = tween(180)))
                    },
                    label = "routeTransition"
                ) { activeRoute ->
                    when (activeRoute) {
                        AppRoute.CAMERA -> {
                            CameraScreen(
                                cameraController = cameraController,
                                cameraState = cameraState,
                                snapshotFlow = locationEngine.snapshot,
                                mapBitmapFlow = locationEngine.mapBitmap,
                                config = config,
                                lastCaptured = lastCaptured,
                                onPermissionsGranted = { locationEngine.start() },
                                onRefreshLocation = { locationEngine.forceRefresh() },
                                onCycleMapType = {
                                    val all = MapTypeOption.entries
                                    val next = all[(all.indexOf(config.mapType) + 1) % all.size]
                                    prefsRepo.update { it.copy(mapType = next) }
                                },
                                onCycleAspectRatio = {
                                    val all = AspectRatioOption.entries
                                    val next = all[(all.indexOf(config.aspectRatio) + 1) % all.size]
                                    prefsRepo.update { it.copy(aspectRatio = next) }
                                },
                                onCycleVideoFps = {
                                    val all = VideoFpsOption.entries
                                    val next = all[(all.indexOf(config.videoFps) + 1) % all.size]
                                    prefsRepo.update { it.copy(videoFps = next) }
                                },
                                onToggleHdr = {
                                    prefsRepo.update { it.copy(hdrEnabled = !it.hdrEnabled) }
                                },
                                onOpenGallery = {
                                    galleryInitialUri = null
                                    route = AppRoute.GALLERY
                                },
                                onOpenSettings = { route = AppRoute.SETTINGS },
                                onMediaCaptured = { result ->
                                    result.onSuccess { saved ->
                                        lastCaptured = saved
                                        val label = if (saved.isVideo) "Video saved with GPS stamp" else "Photo saved"
                                        Toast.makeText(this@MainActivity, "$label: ${saved.displayName}", Toast.LENGTH_SHORT).show()
                                    }.onFailure { err ->
                                        Toast.makeText(
                                            this@MainActivity,
                                            "Capture failed: ${err.localizedMessage ?: "Unknown error"}",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            )
                        }
                        AppRoute.GALLERY -> {
                            GalleryScreen(
                                initialSelectedUriString = galleryInitialUri,
                                onBack = { route = AppRoute.CAMERA }
                            )
                        }
                        AppRoute.SETTINGS -> {
                            SettingsScreen(
                                config = config,
                                snapshotFlow = locationEngine.snapshot,
                                mapBitmapFlow = locationEngine.mapBitmap,
                                onUpdateConfig = { prefsRepo.update(it) },
                                onBack = { route = AppRoute.CAMERA }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (locationEngine.hasLocationPermission()) {
            locationEngine.start()
        }
    }

    override fun onStop() {
        super.onStop()
        locationEngine.stop()
    }
}
