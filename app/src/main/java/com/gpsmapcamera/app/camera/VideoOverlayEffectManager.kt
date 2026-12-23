package com.gpsmapcamera.app.camera

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import androidx.camera.core.CameraEffect
import androidx.camera.effects.OverlayEffect
import com.gpsmapcamera.app.location.LocationSnapshot
import com.gpsmapcamera.app.stamp.StampCardRenderer
import com.gpsmapcamera.app.stamp.StampConfig
import com.gpsmapcamera.app.stamp.StampTransform

/**
 * Manages CameraX's OpenGL [OverlayEffect] for VIDEO_CAPTURE, burning the live GPS Map
 * location card onto the bottom of every recorded video frame in real time.
 */
class VideoOverlayEffectManager(
    private val onError: (Throwable) -> Unit
) {
    private var handlerThread: HandlerThread? = null
    private var glHandler: Handler? = null
    private var overlayEffect: OverlayEffect? = null

    @Volatile
    private var latestSnapshot: LocationSnapshot = LocationSnapshot()

    @Volatile
    private var latestMapBitmap: Bitmap? = null

    private var lastSourceMapBitmap: Bitmap? = null

    @Volatile
    private var latestConfig: StampConfig = StampConfig()

    @Volatile
    private var dirty: Boolean = true

    private var lastSize: Size? = null
    private var lastCrop: Rect? = null
    private var lastRotation: Int = -1
    private var lastMirroring: Boolean = false

    fun updateState(snapshot: LocationSnapshot, mapBitmap: Bitmap?, config: StampConfig) {
        if (mapBitmap == null || mapBitmap.isRecycled) {
            lastSourceMapBitmap = null
            latestMapBitmap = null
        } else if (mapBitmap !== lastSourceMapBitmap) {
            lastSourceMapBitmap = mapBitmap
            latestMapBitmap = runCatching { mapBitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
        }
        latestSnapshot = snapshot
        latestConfig = config
        dirty = true
    }

    fun markDirty() {
        dirty = true
    }

    fun getOrCreateEffect(): OverlayEffect {
        overlayEffect?.let { return it }

        val thread = HandlerThread("GpsMapVideoOverlayGL").apply { start() }
        val handler = Handler(thread.looper)
        handlerThread = thread
        glHandler = handler

        val effect = OverlayEffect(
            CameraEffect.VIDEO_CAPTURE,
            0,
            handler
        ) { throwable ->
            onError(throwable)
        }

        effect.setOnDrawListener { frame ->
            val size = frame.size
            val crop = frame.cropRect
            val rot = frame.rotationDegrees
            val mirror = frame.isMirroring

            val geometryChanged = size != lastSize ||
                crop != lastCrop ||
                rot != lastRotation ||
                mirror != lastMirroring

            if (dirty || geometryChanged) {
                dirty = false
                lastSize = size
                lastCrop = Rect(crop)
                lastRotation = rot
                lastMirroring = mirror

                val canvas = frame.overlayCanvas
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

                val outSize = StampTransform.outputSize(crop, rot)
                val matrix = StampTransform.computeUprightToBufferMatrix(crop, rot, mirror)
                canvas.save()
                canvas.setMatrix(matrix)
                StampCardRenderer.drawBottomStamp(
                    canvas = canvas,
                    frameWidth = outSize.width,
                    frameHeight = outSize.height,
                    snapshot = latestSnapshot,
                    mapBitmap = latestMapBitmap,
                    config = latestConfig
                )
                canvas.restore()
            }
            true
        }

        overlayEffect = effect
        return effect
    }

    fun release() {
        runCatching { overlayEffect?.close() }
        overlayEffect = null
        handlerThread?.quitSafely()
        handlerThread = null
        glHandler = null
        lastSize = null
        lastCrop = null
        lastRotation = -1
    }
}
