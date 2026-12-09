package com.smith.brawlaim

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

// Injects a finger drag on the attack joystick toward the computed target.
class AimAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: AimAccessibilityService? = null
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    // Drags from (originX, originY) toward the target direction and releases -> aimed shot.
    fun fireAimed(originX: Float, originY: Float, dirX: Float, dirY: Float) {
        if (originX <= 0f || originY <= 0f) return
        val len = Math.hypot(dirX.toDouble(), dirY.toDouble()).toFloat()
        if (len < 1f) return
        val ux = dirX / len
        val uy = dirY / len
        val sx = originX
        val sy = originY
        val ex = sx + ux * Config.dragRadius
        val ey = sy + uy * Config.dragRadius

        val path = Path().apply {
            moveTo(sx, sy)
            lineTo((sx + ex) / 2f, (sy + ey) / 2f)
            lineTo(ex, ey)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 55L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }
}
