package com.smith.brawlaim

import android.graphics.Bitmap
import kotlin.math.hypot

// Finds enemy health bars (red horizontal runs) and predicts the lead point.
class EnemyDetector {

    data class Target(val x: Float, val y: Float, val vx: Float, val vy: Float)

    private var hasPrev = false
    private var prevX = 0f
    private var prevY = 0f
    private var prevTime = 0L

    fun detect(frame: Bitmap, now: Long): Target? {
        val step = 4
        val w = frame.width / step
        val h = frame.height / step
        if (w < 8 || h < 8) return null

        val small = Bitmap.createScaledBitmap(frame, w, h, false)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        small.recycle()

        val originX = Config.attackBtnX / step
        val originY = Config.attackBtnY / step
        val maxDist = h * Config.fov
        val minLen = Config.minBarPx
        val maxLen = Config.maxBarPx

        var bestD = Float.MAX_VALUE
        var bestX = 0f
        var bestY = 0f
        var found = false

        for (y in 0 until h) {
            val rowBase = y * w
            var run = 0
            for (x in 0..w) {
                val red = x < w && isRed(px[rowBase + x])
                if (red) {
                    run++
                } else {
                    if (run in minLen..maxLen) {
                        val cx = x - run / 2f
                        val cy = y.toFloat()
                        val dist = hypot((cx - originX).toDouble(), (cy - originY).toDouble()).toFloat()
                        if (dist < maxDist && dist < bestD) {
                            bestD = dist
                            bestX = cx
                            bestY = cy
                            found = true
                        }
                    }
                    run = 0
                }
            }
        }

        if (!found) {
            hasPrev = false
            return null
        }

        // The bar floats above the body; drop a little to the torso.
        val nx = bestX * step
        val ny = (bestY + 10f) * step

        var vx = 0f
        var vy = 0f
        if (hasPrev) {
            val dt = ((now - prevTime).coerceAtLeast(16)).toFloat() / 1000f
            vx = (nx - prevX) / dt
            vy = (ny - prevY) / dt
        }
        prevX = nx
        prevY = ny
        prevTime = now
        hasPrev = true

        val lead = Config.leadFactor
        return Target(nx + vx * lead, ny + vy * lead, vx, vy)
    }

    private fun isRed(c: Int): Boolean {
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        return r > Config.redR &&
            g < Config.redGMax &&
            b < Config.redBMax &&
            (r - g) > 40 &&
            (r - b) > 40
    }
}
