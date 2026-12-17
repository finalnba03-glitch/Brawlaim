package com.smith.brawlaim

import kotlin.math.hypot

// Pyla-style movement brain: autofarm (keep enemy at attack range) + optional dodge.
// Camera follows the player, so screen-space vectors map directly to the move joystick.
object Brain {

    // Returns a normalized screen-space movement vector [x, y] or null when idle.
    fun movement(): FloatArray? {
        val s = Config.scan
        if (!s.playerFound || !s.enemyFound) return null

        var dx = s.ex - s.px
        var dy = s.ey - s.py
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (dist < 1f) return null

        val ux = dx / dist
        val uy = dy / dist
        // perpendicular (left of player->enemy)
        val perx = -uy
        val pery = ux

        var mx = 0f
        var my = 0f

        if (Config.modeDodge()) {
            // Enemy velocity projected on the player->enemy axis: positive = closing in.
            val closing = -(s.evx * ux + s.evy * uy)
            val fast = hypot(s.evx.toDouble(), s.evy.toDouble()).toFloat()
            val threatened = dist < Config.keepMinDist || dist < Config.dodgeDist || closing > 120f
            if (threatened) {
                // Slide sideways away from the enemy's lateral motion, plus open the distance.
                val lat = s.evx * perx + s.evy * pery
                val sign = if (lat >= 0f) 1f else -1f
                mx = -ux * 1.15f + perx * sign * 0.95f
                my = -uy * 1.15f + pery * sign * 0.95f
                if (dist < Config.keepMinDist * 0.75f || (fast > 200f && closing > 250f)) {
                    // point-blank: straight back
                    mx = -ux
                    my = -uy
                }
            }
        }

        if (mx == 0f && my == 0f) {
            // Autofarm: keep distance inside [keepMinDist, keepMaxDist], strafe otherwise.
            mx = when {
                dist < Config.keepMinDist -> -ux
                dist > Config.keepMaxDist -> ux
                else -> perx * 0.35f
            }
            my = when {
                dist < Config.keepMinDist -> -uy
                dist > Config.keepMaxDist -> uy
                else -> pery * 0.35f
            }
        }

        val ml = hypot(mx.toDouble(), my.toDouble()).toFloat()
        if (ml < 0.001f) return null
        return floatArrayOf(mx / ml, my / ml)
    }
}
