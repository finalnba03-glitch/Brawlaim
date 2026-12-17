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

    // Single tap (super/gadget/hypercharge buttons).
    fun tap(x: Float, y: Float) {
        if (x <= 0f || y <= 0f) return
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x + 1f, y + 1f)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 35L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    // One combined gesture: movement joystick hold + optional aimed attack stroke.
    // Two strokes in one gesture run on separate pointers so firing never swallows the move.
    fun drive(moveDirX: Float, moveDirY: Float, fire: Boolean, aimX: Float, aimY: Float) {
        val strokes = ArrayList<GestureDescription.StrokeDescription>()
        if (Config.moveJoyX > 0f && Config.moveJoyY > 0f && (moveDirX != 0f || moveDirY != 0f)) {
            val len = Math.hypot(moveDirX.toDouble(), moveDirY.toDouble()).toFloat()
            if (len > 0.001f) {
                val ux = moveDirX / len
                val uy = moveDirY / len
                val r = Config.moveRadius
                val sx = Config.moveJoyX
                val sy = Config.moveJoyY
                val ex = sx + ux * r
                val ey = sy + uy * r
                val path = Path().apply {
                    moveTo(sx, sy)
                    lineTo(ex, ey)
                }
                // hold the stick at the edge (not a 110ms swipe) so movement is continuous
                strokes.add(GestureDescription.StrokeDescription(path, 0L, 450L))
            }
        }
        if (fire && Config.attackBtnX > 0f && Config.attackBtnY > 0f) {
            val len = Math.hypot(aimX.toDouble(), aimY.toDouble()).toFloat()
            if (len > 1f) {
                val ux = aimX / len
                val uy = aimY / len
                val sx = Config.attackBtnX
                val sy = Config.attackBtnY
                val ex = sx + ux * Config.dragRadius
                val ey = sy + uy * Config.dragRadius
                val path = Path().apply {
                    moveTo(sx, sy)
                    lineTo((sx + ex) / 2f, (sy + ey) / 2f)
                    lineTo(ex, ey)
                }
                strokes.add(GestureDescription.StrokeDescription(path, 0L, 55L))
            }
        }
        if (strokes.isEmpty()) return
        val b = GestureDescription.Builder()
        for (st in strokes) b.addStroke(st)
        dispatchGesture(b.build(), null, null)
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
