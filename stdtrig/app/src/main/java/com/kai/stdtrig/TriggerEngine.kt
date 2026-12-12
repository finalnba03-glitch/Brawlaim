package com.kai.stdtrig

import android.content.SharedPreferences
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class TriggerEngine(private val prefs: SharedPreferences) {
    var enabled = prefs.getBoolean("enabled", false)
    var mode = prefs.getInt("mode", 1)
    var headOff = prefs.getFloat("headoff", -1f)
    var fireX = prefs.getFloat("firex", -1f)
    var fireY = prefs.getFloat("firey", -1f)

    private var condSince = 0L
    private var condFrames = 0
    private var nextFire = 0L
    private var nextAim = 0L
    private val rnd = kotlin.random.Random.Default

    data class Strike(val fire: Boolean, val aimDx: Float, val aimDy: Float)

    fun save() {
        prefs.edit().putBoolean("enabled", enabled).putInt("mode", mode)
            .putFloat("headoff", headOff).putFloat("firex", fireX).putFloat("firey", fireY).apply()
    }

    fun currentOff(sh: Int): Float = if (headOff < 0f) sh * 0.05f else headOff

    fun adjustOff(sh: Int, delta: Float) {
        headOff = (currentOff(sh) + delta).coerceAtLeast(4f)
        save()
    }

    fun tick(blobs: List<Detector.Blob>, w: Int, h: Int): Strike {
        if (!enabled) return Strike(false, 0f, 0f)
        if (fireX < 0f || fireY < 0f) {
            fireX = w * 0.87f
            fireY = h * 0.87f
            save()
        }
        val off = currentOff(h)
        val sx = w / Detector.CW.toFloat()
        val sy = h / Detector.CH.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        var bestDx = 0f
        var bestDy = 0f
        var bestScore = Float.MAX_VALUE
        for (b in blobs) {
            val dx = b.cx * sx - cx
            val dy = b.cy * sy + off - cy
            val s = hypot(dx, dy)
            if (s < bestScore) { bestScore = s; bestDx = dx; bestDy = dy }
        }
        val now = SystemClock.uptimeMillis()
        if (bestScore == Float.MAX_VALUE) { condFrames = 0; condSince = 0; return Strike(false, 0f, 0f) }

        val rHead = w * 0.013f
        val inZone = when (mode) {
            0 -> abs(bestDx) <= w * 0.028f && bestDy >= -h * 0.10f && bestDy <= rHead
            else -> bestScore <= rHead
        }
        var aimDx = 0f
        var aimDy = 0f
        if (mode == 2 && bestScore <= w * 0.10f && now >= nextAim) {
            val k = min(1f, (w * 0.35f) / max(bestScore, 1f))
            aimDx = bestDx * k
            aimDy = bestDy * k
            nextAim = now + 350
        }
        if (!inZone) { condFrames = 0; condSince = 0; return Strike(false, aimDx, aimDy) }
        condFrames++
        if (condSince == 0L) condSince = now
        var fire = false
        if (condFrames >= 2 && now - condSince >= 120 + rnd.nextInt(120) && now >= nextFire) {
            nextFire = now + 240
            if (rnd.nextInt(100) >= 5) fire = true
        }
        return Strike(fire, aimDx, aimDy)
    }
}
