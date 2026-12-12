package com.kai.stdtrig

import android.content.SharedPreferences
import android.os.SystemClock
import kotlin.math.hypot


class TriggerEngine(private val prefs: SharedPreferences) {
    var enabled = prefs.getBoolean("enabled", false)
    var mode = prefs.getInt("mode", 1)
    var gainIdx = prefs.getInt("gain", 2)
    var fireX = prefs.getFloat("firex", -1f)
    var fireY = prefs.getFloat("firey", -1f)
    var aimX = prefs.getFloat("aimx", -1f)
    var aimY = prefs.getFloat("aimy", -1f)

    data class Target(val l: Float, val t: Float, val r: Float, val b: Float)
    data class Strike(val fire: Boolean, val aimDx: Float, val aimDy: Float)

    val gains = floatArrayOf(0.5f, 0.75f, 1f, 1.5f, 2f, 3f, 4f, 6f)

    private var condSince = 0L
    private var condFrames = 0
    private var nextFire = 0L
    private var nextAim = 0L
    private val rnd = kotlin.random.Random.Default

    fun gainLabel(): String = "x" + gains[gainIdx % gains.size]

    fun save() {
        prefs.edit().putBoolean("enabled", enabled).putInt("mode", mode).putInt("gain", gainIdx)
            .putFloat("firex", fireX).putFloat("firey", fireY)
            .putFloat("aimx", aimX).putFloat("aimy", aimY).apply()
    }

    fun tick(ts: List<Target>, w: Int, h: Int): Strike {
        if (!enabled) return Strike(false, 0f, 0f)
        var dirty = false
        if (fireX < 0f || fireY < 0f) { fireX = w * 0.87f; fireY = h * 0.90f; dirty = true }
        if (aimX < 0f || aimY < 0f) { aimX = w / 2f; aimY = h / 2f; dirty = true }
        if (dirty) save()
        val ax = aimX
        val ay = aimY

        var bestD = Float.MAX_VALUE
        var bx = 0f
        var by = 0f
        for (t in ts) {
            val hx = (t.l + t.r) / 2f
            val hy = t.t + (t.b - t.t) * 0.18f
            val d = hypot(hx - ax, hy - ay)
            if (d < bestD) { bestD = d; bx = hx; by = hy }
        }
        val now = SystemClock.uptimeMillis()
        if (bestD == Float.MAX_VALUE) { condFrames = 0; condSince = 0; return Strike(false, 0f, 0f) }

        val rHead = w * 0.013f
        val inZone: Boolean = if (mode == 0) {
            var hit = false
            for (t in ts) {
                if (ax >= t.l - w * 0.01f && ax <= t.r + w * 0.01f && ay >= t.t - h * 0.01f && ay <= t.b) { hit = true; break }
            }
            hit
        } else bestD <= rHead

        var adx = 0f
        var ady = 0f
        if (mode == 2 && bestD <= w * 0.16f && now >= nextAim) {
            val g = gains[gainIdx % gains.size]
            var ddx = (bx - ax) * g
            var ddy = (by - ay) * g
            val dl = hypot(ddx, ddy)
            if (dl > w * 0.85f) {
                val f = w * 0.85f / dl
                ddx *= f
                ddy *= f
            }
            adx = ddx
            ady = ddy
            nextAim = now + 120
        }
        if (!inZone) { condFrames = 0; condSince = 0; return Strike(false, adx, ady) }
        condFrames++
        if (condSince == 0L) condSince = now
        var fire = false
        if (condFrames >= 2 && now - condSince >= 80 + rnd.nextInt(80) && now >= nextFire) {
            nextFire = now + 200
            if (rnd.nextInt(100) >= 5) fire = true
        }
        return Strike(fire, adx, ady)
    }
}
