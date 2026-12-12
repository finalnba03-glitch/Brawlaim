package com.kai.stdtrig

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

class TriggerA11y : AccessibilityService() {
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onServiceConnected() { instance = this }
    override fun onUnbind(i: Intent?): Boolean { instance = null; return super.onUnbind(i) }
    override fun onDestroy() { instance = null; super.onDestroy() }

    fun tap(x: Float, y: Float, ms: Long = 60) {
        val p = Path().apply { moveTo(x, y) }
        dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(p, 0, ms)).build(), null, null
        )
    }

    fun swipe(x0: Float, y0: Float, x1: Float, y1: Float, ms: Long = 60) {
        val p = Path().apply { moveTo(x0, y0); lineTo(x1, y1) }
        dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(p, 0, ms.coerceAtLeast(20))).build(), null, null
        )
    }

    companion object {
        @Volatile var instance: TriggerA11y? = null
    }
}
