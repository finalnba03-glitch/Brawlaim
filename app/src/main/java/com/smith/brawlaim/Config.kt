package com.smith.brawlaim

// Live config written by the overlay, read by the capture -> aim pipeline.
object Config {
    @Volatile var enabled = false

    // Attack joystick centre in SCREEN pixels. 0 = not calibrated yet.  // CALIBRATE
    @Volatile var attackBtnX = 0f
    @Volatile var attackBtnY = 0f
    @Volatile var dragRadius = 320f          // how far the finger drags to set full aim

    // --- prediction model ---
    // Projectile speed in screen px/sec (flight time = distance / speed).  // CALIBRATE per brawler
    @Volatile var bulletSpeed = 2600f
    // Extra lead time (sec) to cover capture+injection lag.
    @Volatile var latencyMs = 70f
    // How far below the HP bar the body centre sits, in FULL-res px.
    @Volatile var bodyOffsetPx = 45f

    // Field of view: ignore enemies farther than this fraction of screen height from aim origin.
    @Volatile var fov = 1.0f

    // Auto-fire cadence.
    @Volatile var fireIntervalMs = 220L

    // Red HP-bar thresholds (0-255).  // CALIBRATE against in-game graphics
    @Volatile var redR = 150
    @Volatile var redGMax = 110
    @Volatile var redBMax = 110

    // Health-bar size window measured on the 1/3 downscale (pixels).
    @Volatile var minBarPx = 4
    @Volatile var maxBarPx = 400

    // Last detected target (SCREEN pixels), set by CaptureService, read by the fire pad.
    @Volatile var lastTx = 0f
    @Volatile var lastTy = 0f
    @Volatile var lastFound = false

    // Show a red dot at the currently detected target (tuning aid).
    @Volatile var debugDot = false

    // Live preview of what the capture sees (tuning aid).
    @Volatile var previewOn = false
    @Volatile var previewBmp: android.graphics.Bitmap? = null

    // Neural detector confidence threshold.
    @Volatile var detConf = 0.35f
    // Feed blue/red swapped (test RGB vs BGR).
    @Volatile var swapRB = false
    // Detector diagnostics shown in the panel.
    @Volatile var detInfo = "..."
}
