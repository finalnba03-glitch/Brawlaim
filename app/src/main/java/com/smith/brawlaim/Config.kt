package com.smith.brawlaim

// Live config written by the overlay, read by the capture -> aim pipeline.
object Config {
    @Volatile var enabled = false

    // Attack joystick centre in SCREEN pixels. 0 = not calibrated yet.  // CALIBRATE
    @Volatile var attackBtnX = 0f
    @Volatile var attackBtnY = 0f
    @Volatile var dragRadius = 320f          // how far the finger drags to set full aim

    // Prediction lead in seconds (multiplied by measured target velocity).  // CALIBRATE per brawler
    @Volatile var leadFactor = 0.18f

    // Field of view: ignore enemies farther than this fraction of screen height from aim origin.
    @Volatile var fov = 1.0f

    // Auto-fire cadence.
    @Volatile var fireIntervalMs = 220L

    // Red HP-bar thresholds (0-255).  // CALIBRATE against in-game graphics
    @Volatile var redR = 150
    @Volatile var redGMax = 110
    @Volatile var redBMax = 110

    // Health-bar size window measured on the 1/4 downscale (pixels).
    @Volatile var minBarPx = 24
    @Volatile var maxBarPx = 400
}
