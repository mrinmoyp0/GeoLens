package com.gpsmapcamera.app.stamp

import android.graphics.Matrix
import android.graphics.Rect
import android.util.Size

/**
 * Computes exact upright output dimensions and Canvas-to-Buffer transform matrices
 * for CameraX [androidx.camera.effects.OverlayEffect] frames.
 */
object StampTransform {

    fun outputSize(cropRect: Rect, rotationDegrees: Int): Size {
        val normalized = ((rotationDegrees % 360) + 360) % 360
        return if (normalized == 90 || normalized == 270) {
            Size(cropRect.height().coerceAtLeast(1), cropRect.width().coerceAtLeast(1))
        } else {
            Size(cropRect.width().coerceAtLeast(1), cropRect.height().coerceAtLeast(1))
        }
    }

    /**
     * Returns a [Matrix] mapping upright viewer coordinates `(0..outW, 0..outH)`
     * into sensor buffer coordinates inside [cropRect], compensating for the
     * pipeline's post-crop rotation ([rotationDegrees] CW) and horizontal [isMirroring].
     */
    fun computeUprightToBufferMatrix(
        cropRect: Rect,
        rotationDegrees: Int,
        isMirroring: Boolean
    ): Matrix {
        val out = outputSize(cropRect, rotationDegrees)
        return Matrix().apply {
            postTranslate(-out.width / 2f, -out.height / 2f)
            if (isMirroring) {
                postScale(-1f, 1f)
            }
            postRotate(-rotationDegrees.toFloat())
            postTranslate(cropRect.exactCenterX(), cropRect.exactCenterY())
        }
    }

    /**
     * Pure helper for deterministic verification: maps an upright output point `(x, y)`
     * into buffer space using the exact same inverse transform.
     */
    fun mapUprightPointToBuffer(
        x: Float,
        y: Float,
        cropRect: Rect,
        rotationDegrees: Int,
        isMirroring: Boolean
    ): Pair<Float, Float> {
        val pts = floatArrayOf(x, y)
        computeUprightToBufferMatrix(cropRect, rotationDegrees, isMirroring).mapPoints(pts)
        return pts[0] to pts[1]
    }
}
