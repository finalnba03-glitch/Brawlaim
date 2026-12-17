package com.smith.brawlaim

// Live config written by the overlay, read by the capture -> play pipeline.
object Config {
    @Volatile var enabled = false

    // Attack joystick centre in SCREEN pixels. 0 = not calibrated yet.  // CALIBRATE
    @Volatile var attackBtnX = 0f
    @Volatile var attackBtnY = 0f
    @Volatile var dragRadius = 320f          // how far the finger drags to set full aim

    // Super / gadget button centres (0 = disabled).
    @Volatile var superBtnX = 0f
    @Volatile var superBtnY = 0f
    @Volatile var gadgetBtnX = 0f
    @Volatile var gadgetBtnY = 0f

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

    // Last detected target (SCREEN pixels), set by capture, read by the fire pad.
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
    @Volatile var swapRB = true
    // Detector diagnostics shown in the panel.
    @Volatile var detInfo = "..."

    // ---- Pyla-style modes (movement engine is the base, aim/dodge are bits) ----
    const val MODE_OFF = 0
    const val MODE_AIM = 1
    const val MODE_DODGE = 2
    const val MODE_BOTH = 3
    @Volatile var mode = MODE_BOTH
    fun modeAim() = (mode and MODE_AIM) != 0
    fun modeDodge() = (mode and MODE_DODGE) != 0

    // Movement joystick centre in SCREEN pixels. 0 = not calibrated yet.  // CALIBRATE
    @Volatile var moveJoyX = 0f
    @Volatile var moveJoyY = 0f
    @Volatile var moveRadius = 170f

    // Autofarm / dodge tuning (screen px, full-res).
    @Volatile var keepMinDist = 260f
    @Volatile var keepMaxDist = 620f
    @Volatile var dodgeDist = 520f
    @Volatile var moveIntervalMs = 110L
    @Volatile var autoFire = true

    // Current brawler name (key into brawlers_info.json).  // CALIBRATE
    @Volatile var brawler = "shelly"

    // Latest world scan (entities + terrain), full-res px.
    @Volatile var world: World = World.EMPTY
    // Latest ability readiness (from pixel counters).
    @Volatile var superReady = false
    @Volatile var gadgetReady = false
    @Volatile var hyperReady = false
    // Latest tracked enemy velocity (px/sec, full-res), set by the detector.
    @Volatile var enemyVx = 0f
    @Volatile var enemyVy = 0f
    @Volatile var aimInfo = ""

    // Dynamike auto-jump dot (small floating button in-game).
    @Volatile var jumpDotOn = false
    @Volatile var jumpCount = 3
    @Volatile var jumpDelayMs = 160L
    @Volatile var jumpWithSuper = false
}

data class EBox(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val conf: Float = 1f,
    val cls: Int = 0
) {
    val cx: Float get() = (x1 + x2) / 2f
    val cy: Float get() = (y1 + y2) / 2f
    val w: Float get() = (x2 - x1).coerceAtLeast(1f)
    val h: Float get() = (y2 - y1).coerceAtLeast(1f)
}

data class World(
    val w: Int = 0,
    val h: Int = 0,
    val player: EBox? = null,
    val teammates: List<EBox> = emptyList(),
    val enemies: List<EBox> = emptyList(),
    val enemySpawnables: List<EBox> = emptyList(),
    val walls: List<EBox> = emptyList(),
    val bushes: List<EBox> = emptyList(),
    val water: List<EBox> = emptyList(),
    val gas: List<EBox> = emptyList()
) {
    companion object {
        val EMPTY = World()
    }
}
