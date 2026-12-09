package com.smith.brawlaim

import android.graphics.Bitmap
import kotlin.math.hypot

// Finds enemy HP bars (segmented red strips) and predicts the lead point.
// Runs are merged across the segment gaps so the centroid is the true bar centre;
// a thinness test rejects large red scenery.
class EnemyDetector {

    data class Target(val x: Float, val y: Float, val vx: Float, val vy: Float)

    private val step = 3
    private val gapMax = 8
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

        // cache thresholds once per frame (no per-pixel volatile reads)
        val rr = Config.redR
        val gmax = Config.redGMax
        val bmax = Config.redBMax
        fun redAt(c: Int): Boolean {
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            return r > rr && g < gmax && b < bmax && (r - g) > 40 && (r - b) > 40
        }

        val originX = Config.attackBtnX / step
        val originY = Config.attackBtnY / step
        val maxDist = h * Config.fov
        val minLen = Config.minBarPx
        val maxLen = Config.maxBarPx

        var bestD = Float.MAX_VALUE
        var bestX = 0f
        var bestY = 0f
        var found = false

        fun consider(x0: Int, x1: Int, y: Int) {
            val wdt = x1 - x0 + 1
            if (wdt !in minLen..maxLen) return
            // reject red scenery: row just above/below must not be mostly red
            if (rowMostlyRed(px, w, h, x0, x1, y - 2, ::redAt)) return
            if (rowMostlyRed(px, w, h, x0, x1, y + 2, ::redAt)) return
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

        for (y in 0 until h) {
            val rowBase = y * w
            var runStart = -1
            var segStart = -1
            var segEnd = -1
            for (x in 0..w) {
                val red = x < w && redAt(px[rowBase + x])
                if (red) {
                    if (runStart < 0) runStart = x
                } else {
                    if (runStart >= 0) {
                        val rs = runStart
                        val re = x - 1
                        runStart = -1
                        if (segEnd >= 0 && rs - segEnd <= gapMax) {
                            segEnd = re
                        } else {
                            if (segEnd >= 0) consider(segStart, segEnd, y)
                            segStart = rs
                            segEnd = re
                        }
                    }
                }
            }
            if (segEnd >= 0) consider(segStart, segEnd, y)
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

    private fun rowMostlyRed(
        px: IntArray, w: Int, h: Int, x0: Int, x1: Int, yy: Int,
        redAt: (Int) -> Boolean
    ): Boolean {
        if (yy < 0 || yy >= h) return false
        val xs = intArrayOf(x0 + (x1 - x0) / 4, (x0 + x1) / 2, x0 + (x1 - x0) * 3 / 4)
        var c = 0
        for (xx in xs) if (redAt(px[yy * w + xx])) c++
        return c >= 2
    }
}
