package com.smith.brawlaim

import android.graphics.Bitmap
import kotlin.math.hypot

// Finds enemy HP bars (thin red horizontal strips) and predicts the lead point.
// The thinness test rejects large red scenery (walls, barrels) that share the HP-bar colour.
class EnemyDetector {

    data class Target(val x: Float, val y: Float, val vx: Float, val vy: Float)

    private val step = 4
    private val histSize = 3
    private val vHistX = FloatArray(histSize)
    private val vHistY = FloatArray(histSize)
    private var histCount = 0
    private var histIdx = 0

    private var hasPrev = false
    private var prevX = 0f
    private var prevY = 0f
    private var prevTime = 0L

    fun detect(frame: Bitmap, now: Long): Target? {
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
                        val x0 = x - run
                        val x1 = x - 1
                        // thin-bar test: above and below must not be red (rejects red scenery)
                        if (isThinBar(px, w, h, x0, x1, y)) {
                            val cx = (x0 + x1) / 2f
                            val cy = y.toFloat()
                            val dist = hypot((cx - originX).toDouble(), (cy - originY).toDouble()).toFloat()
                            if (dist < maxDist && dist < bestD) {
                                bestD = dist
                                bestX = cx
                                bestY = cy
                                found = true
                            }
                        }
                    }
                    run = 0
                }
            }
        }

        if (!found) {
            hasPrev = false
            histCount = 0
            return null
        }

        val barX = bestX * step
        val barY = bestY * step
        val bodyY = barY + Config.bodyOffsetPx

        var rawVx = 0f
        var rawVy = 0f
        if (hasPrev) {
            val dt = ((now - prevTime).coerceAtLeast(16)).toFloat() / 1000f
            rawVx = (barX - prevX) / dt
            rawVy = (bodyY - prevY) / dt
        }
        prevX = barX
        prevY = bodyY
        prevTime = now
        hasPrev = true

        vHistX[histIdx] = rawVx
        vHistY[histIdx] = rawVy
        histIdx = (histIdx + 1) % histSize
        if (histCount < histSize) histCount++
        var sumX = 0f
        var sumY = 0f
        for (i in 0 until histCount) {
            sumX += vHistX[i]
            sumY += vHistY[i]
        }
        val vx = sumX / histCount
        val vy = sumY / histCount

        val dist = hypot((barX - Config.attackBtnX).toDouble(), (bodyY - Config.attackBtnY).toDouble()).toFloat()
        val flight = dist / Config.bulletSpeed.coerceAtLeast(1f) + Config.latencyMs / 1000f

        return Target(barX + vx * flight, bodyY + vy * flight, vx, vy)
    }

    // true if the red strip is thin: the band ~2 rows above and below is NOT red.
    private fun isThinBar(px: IntArray, w: Int, h: Int, x0: Int, x1: Int, y: Int): Boolean {
        val xs = intArrayOf(x0 + (x1 - x0) / 4, x0 + (x1 - x0) / 2, x0 + (x1 - x0) * 3 / 4)
        fun rowMostlyRed(yy: Int): Boolean {
            if (yy < 0 || yy >= h) return false
            var c = 0
            for (xx in xs) if (isRed(px[yy * w + xx])) c++
            return c >= 2
        }
        return !rowMostlyRed(y - 2) && !rowMostlyRed(y + 2)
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
