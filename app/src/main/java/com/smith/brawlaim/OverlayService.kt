package com.smith.brawlaim

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.ToggleButton
import kotlin.math.abs

class OverlayService : Service() {

    private lateinit var wm: WindowManager
    private lateinit var bubbleView: View
    private lateinit var bubbleLp: WindowManager.LayoutParams
    private var panelView: View? = null
    private lateinit var panelLp: WindowManager.LayoutParams
    private var padView: View? = null
    private lateinit var padLp: WindowManager.LayoutParams
    private var dotView: View? = null
    private lateinit var dotLp: WindowManager.LayoutParams
    private var previewView: ImageView? = null
    private var statusView: TextView? = null
    private var jumpDotView: View? = null
    private lateinit var jumpDotLp: WindowManager.LayoutParams
    private val ui = Handler(Looper.getMainLooper())
    private val statusTick = object : Runnable {
        override fun run() {
            statusView?.text = Config.detInfo + "  f=" + Config.lastFound + "  mode=" + Config.mode + "  " + Config.aimInfo
            ui.postDelayed(this, 300)
        }
    }
    private val dotTick = object : Runnable {
        override fun run() {
            val dv = dotView ?: return
            val sz = dotLp.width
            if (Config.lastFound) {
                dotLp.x = (Config.lastTx - sz / 2f).toInt()
                dotLp.y = (Config.lastTy - sz / 2f).toInt()
            } else {
                dotLp.x = -500
                dotLp.y = -500
            }
            runCatching { wm.updateViewLayout(dv, dotLp) }
            ui.postDelayed(this, 50)
        }
    }
    private val previewTick = object : Runnable {
        override fun run() {
            previewView?.let { iv -> Config.previewBmp?.let { iv.setImageBitmap(it) } }
            ui.postDelayed(this, 100)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private val dp get() = resources.displayMetrics.density

    override fun onCreate() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        panelLp = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.8f).toInt(),
            (resources.displayMetrics.heightPixels * 0.55f).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 20
            y = 180
        }

        buildBubble()
        updateFirePad()
        if (Config.jumpDotOn) setJumpDot(true)
        ui.post(statusTick)
    }

    // ================= launcher bubble =================
    private fun buildBubble() {
        val size = (56 * dp).toInt()
        bubbleView = TextView(this).apply {
            text = "AI"
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF2D6CDF.toInt())
                setStroke((2 * dp).toInt(), Color.WHITE)
            }
        }
        bubbleLp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = (400 * dp).toInt()
        }

        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        var moved = false; var downT = 0L
        bubbleView.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = bubbleLp.x; startY = bubbleLp.y
                    moved = false; downT = SystemClock.uptimeMillis()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (abs(dx) > 12 * dp || abs(dy) > 12 * dp) moved = true
                    bubbleLp.x = startX + dx.toInt(); bubbleLp.y = startY + dy.toInt()
                    runCatching { wm.updateViewLayout(bubbleView, bubbleLp) }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved && SystemClock.uptimeMillis() - downT < 300) togglePanel()
                }
            }
            true
        }
        wm.addView(bubbleView, bubbleLp)
    }

    private fun togglePanel() {
        if (panelView != null) {
            runCatching { wm.removeViewImmediate(panelView!!) }
            panelView = null
            return
        }
        panelView = buildPanel()
        wm.addView(panelView, panelLp)
    }

    // ================= fire pad (attack button) =================
    private fun updateFirePad() {
        if (Config.enabled) {
            if (padView == null) buildPad()
        } else {
            padView?.let { runCatching { wm.removeViewImmediate(it) } }
            padView = null
        }
    }

    private fun buildPad() {
        val sz = (104 * dp).toInt()
        val v = TextView(this).apply {
            text = "ATK"
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x662D6CDF)
                setStroke((2 * dp).toInt(), 0xAAFFFFFF.toInt())
            }
        }
        padLp = WindowManager.LayoutParams(
            sz, sz,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (resources.displayMetrics.widthPixels * 0.78f).toInt()
            y = (resources.displayMetrics.heightPixels * 0.60f).toInt()
        }

        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = padLp.x; startY = padLp.y; moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (abs(dx) > 14 * dp || abs(dy) > 14 * dp) moved = true
                    padLp.x = startX + dx.toInt(); padLp.y = startY + dy.toInt()
                    runCatching { wm.updateViewLayout(v, padLp) }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) fireFromPad()
                }
            }
            true
        }
        padView = v
        wm.addView(v, padLp)
    }

    private fun fireFromPad() {
        if (!Config.enabled || !Config.lastFound) return
        val ox = Config.attackBtnX
        val oy = Config.attackBtnY
        if (ox <= 0f || oy <= 0f) return
        AimAccessibilityService.instance?.fireAimed(ox, oy, Config.lastTx - ox, Config.lastTy - oy)
    }

    // ================= settings panel =================
    private fun buildPanel(): View {
        val frame = FrameLayout(this)
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xE6000000.toInt())
            setPadding(24, 18, 24, 18)
        }

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val drag = TextView(this).apply {
            text = "\u2630 \u0434\u0432\u0438\u0433\u0430\u0442\u044c"
            setTextColor(Color.WHITE)
            setPadding(0, 0, 40, 16)
        }
        val hide = TextView(this).apply {
            text = "\u2715"
            setTextColor(Color.WHITE)
            setPadding(20, 0, 0, 16)
            setOnClickListener { togglePanel() }
        }
        header.addView(drag)
        header.addView(hide)
        outer.addView(header)

        var hDownX = 0f; var hDownY = 0f; var hStartX = 0; var hStartY = 0
        drag.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    hDownX = e.rawX; hDownY = e.rawY
                    hStartX = panelLp.x; hStartY = panelLp.y
                }
                MotionEvent.ACTION_MOVE -> {
                    panelLp.x = hStartX + (e.rawX - hDownX).toInt()
                    panelLp.y = hStartY + (e.rawY - hDownY).toInt()
                    runCatching { wm.updateViewLayout(frame, panelLp) }
                }
            }
            true
        }

        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun addLabel(t: String) = content.addView(TextView(this).apply {
            text = t; setTextColor(Color.WHITE); setPadding(0, (6 * dp).toInt(), 0, 0)
        })

        statusView = TextView(this).apply {
            setTextColor(Color.YELLOW)
            setPadding(0, 0, 0, (8 * dp).toInt())
            text = Config.detInfo
        }
        content.addView(statusView)

        val toggle = ToggleButton(this).apply {
            textOn = "ON"; textOff = "OFF"; isChecked = Config.enabled
            setOnCheckedChangeListener { _, v ->
                Config.enabled = v
                updateFirePad()
            }
        }
        content.addView(toggle)

        // --- Pyla modes: autofarm movement is always on, aim/dodge are bits ---
        addLabel("Режим (автофарм всегда):")
        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun addModeBtn(label: String, m: Int) {
            modeRow.addView(Button(this).apply {
                text = label
                setOnClickListener { Config.mode = m }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        addModeBtn("ВЫКЛ", Config.MODE_OFF)
        addModeBtn("АИМ", Config.MODE_AIM)
        addModeBtn("ДОДЖ", Config.MODE_DODGE)
        addModeBtn("АИМ+ДОДЖ", Config.MODE_BOTH)
        content.addView(modeRow)

        content.addView(Button(this).apply {
            text = "ЗАДАТЬ КНОПКУ АТАКИ (тап)"
            setOnClickListener { startCalibrate() }
        })
        content.addView(Button(this).apply {
            text = "ЗАДАТЬ ДЖОЙСТИК ДВИЖЕНИЯ (тап)"
            setOnClickListener { startCalibrateMove() }
        })
        content.addView(Button(this).apply {
            text = "ЗАДАТЬ КНОПКУ СУПЕРА (тап)"
            setOnClickListener { startCalibratePoint("super") }
        })
        content.addView(Button(this).apply {
            text = "ЗАДАТЬ КНОПКУ ГАДЖЕТА (тап)"
            setOnClickListener { startCalibratePoint("gadget") }
        })
        content.addView(ToggleButton(this).apply {
            textOn = "JUMP DOT ON"; textOff = "JUMP DOT OFF"; isChecked = Config.jumpDotOn
            setOnCheckedChangeListener { _, v -> setJumpDot(v) }
        })
        content.addView(ToggleButton(this).apply {
            textOn = "JUMP: GADGET+SUPER"; textOff = "JUMP: GADGET ONLY"; isChecked = Config.jumpWithSuper
            setOnCheckedChangeListener { _, v -> Config.jumpWithSuper = v }
        })
        content.addView(ToggleButton(this).apply {
            textOn = "DOT ON"; textOff = "DOT OFF"; isChecked = Config.debugDot
            setOnCheckedChangeListener { _, v -> setDebugDot(v) }
        })
        content.addView(ToggleButton(this).apply {
            textOn = "PREVIEW ON"; textOff = "PREVIEW OFF"; isChecked = Config.previewOn
            setOnCheckedChangeListener { _, v -> setPreview(v) }
        })
        content.addView(ToggleButton(this).apply {
            textOn = "BGR ON"; textOff = "RGB"; isChecked = Config.swapRB
            setOnCheckedChangeListener { _, v -> Config.swapRB = v }
        })
        addLabel("ATK = курок: тащи куда удобно, НЕ поверх кнопки атаки. Тап по ATK — выстрел в цель.")

        fun slider(label: String, init: Float, min: Float, max: Float, set: (Float) -> Unit) {
            addLabel(label)
            content.addView(SeekBar(this).apply {
                this.max = 1000
                progress = (((init - min) / (max - min)).coerceIn(0f, 1f) * 1000).toInt()
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) =
                        set(min + (max - min) * p / 1000f)
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            })
        }

        slider("AI conf", Config.detConf, 0.2f, 0.9f) { Config.detConf = it }
        slider("bullet px/s", Config.bulletSpeed, 800f, 6000f) { Config.bulletSpeed = it }
        slider("latency ms", Config.latencyMs, 0f, 200f) { Config.latencyMs = it }
        slider("body offset", Config.bodyOffsetPx, 0f, 160f) { Config.bodyOffsetPx = it }
        slider("drag radius", Config.dragRadius, 100f, 700f) { Config.dragRadius = it }
        slider("red R", Config.redR.toFloat(), 90f, 240f) { Config.redR = it.toInt() }
        slider("red G max", Config.redGMax.toFloat(), 40f, 200f) { Config.redGMax = it.toInt() }
        slider("min bar px", Config.minBarPx.toFloat(), 8f, 120f) { Config.minBarPx = it.toInt() }
        slider("move radius", Config.moveRadius, 60f, 400f) { Config.moveRadius = it }
        slider("keep min dist", Config.keepMinDist, 100f, 600f) { Config.keepMinDist = it }
        slider("keep max dist", Config.keepMaxDist, 200f, 1000f) { Config.keepMaxDist = it }
        slider("dodge dist", Config.dodgeDist, 150f, 900f) { Config.dodgeDist = it }
        slider("fire every ms", Config.fireIntervalMs.toFloat(), 80f, 600f) { Config.fireIntervalMs = it.toLong() }
        slider("jump count", Config.jumpCount.toFloat(), 1f, 10f) { Config.jumpCount = it.toInt().coerceAtLeast(1) }
        slider("jump delay ms", Config.jumpDelayMs.toFloat(), 60f, 400f) { Config.jumpDelayMs = it.toLong() }

        // brawler selector (ranges / archetype from brawlers_info.json)
        addLabel("Бравлер: " + Config.brawler)
        content.addView(Button(this).apply {
            text = "СМЕНИТЬ БРАВЛЕРА"
            setOnClickListener {
                val names = Brawlers.names
                if (names.isNotEmpty()) {
                    val idx = names.indexOf(Config.brawler).let { if (it < 0) 0 else (it + 1) % names.size }
                    Config.brawler = names[idx]
                    Config.detInfo = "brawler=" + Config.brawler
                }
            }
        })

        val scroll = ScrollView(this).apply { addView(content) }
        outer.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        frame.addView(outer, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        // four corner resize handles
        addCorner(frame, Gravity.TOP or Gravity.START, 0)
        addCorner(frame, Gravity.TOP or Gravity.END, 1)
        addCorner(frame, Gravity.BOTTOM or Gravity.START, 2)
        addCorner(frame, Gravity.BOTTOM or Gravity.END, 3)

        return frame
    }

    private fun addCorner(frame: FrameLayout, corner: Int, mode: Int) {
        val sz = (22 * dp).toInt()
        val h = View(this).apply {
            setBackgroundColor(0x88FFFFFF.toInt())
        }
        frame.addView(h, FrameLayout.LayoutParams(sz, sz, corner))

        var dX = 0f; var dY = 0f; var sX = 0; var sY = 0; var sW = 0; var sH = 0
        h.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    dX = e.rawX; dY = e.rawY
                    sX = panelLp.x; sY = panelLp.y; sW = panelLp.width; sH = panelLp.height
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - dX).toInt()
                    val dy = (e.rawY - dY).toInt()
                    val minW = (120 * dp).toInt()
                    val minH = (120 * dp).toInt()
                    when (mode) {
                        0 -> {
                            val nw = sW - dx
                            if (nw > minW) { panelLp.width = nw; panelLp.x = sX + dx }
                            val nh = sH - dy
                            if (nh > minH) { panelLp.height = nh; panelLp.y = sY + dy }
                        }
                        1 -> {
                            val nw = sW + dx
                            if (nw > minW) panelLp.width = nw
                            val nh = sH - dy
                            if (nh > minH) { panelLp.height = nh; panelLp.y = sY + dy }
                        }
                        2 -> {
                            val nw = sW - dx
                            if (nw > minW) { panelLp.width = nw; panelLp.x = sX + dx }
                            val nh = sH + dy
                            if (nh > minH) panelLp.height = nh
                        }
                        3 -> {
                            val nw = sW + dx
                            if (nw > minW) panelLp.width = nw
                            val nh = sH + dy
                            if (nh > minH) panelLp.height = nh
                        }
                    }
                    runCatching { wm.updateViewLayout(frame, panelLp) }
                }
            }
            true
        }
    }

    // Red dot marking the detected target (tuning aid, non-touchable).
    private fun setDebugDot(on: Boolean) {
        Config.debugDot = on
        if (on) {
            if (dotView != null) return
            val sz = (26 * dp).toInt()
            val v = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFFFF2222.toInt())
                    setStroke((2 * dp).toInt(), Color.WHITE)
                }
            }
            dotLp = WindowManager.LayoutParams(
                sz, sz,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = -500; y = -500
            }
            dotView = v
            wm.addView(v, dotLp)
            ui.post(dotTick)
        } else {
            ui.removeCallbacks(dotTick)
            dotView?.let { runCatching { wm.removeViewImmediate(it) } }
            dotView = null
        }
    }

    // Live downscaled preview of the capture (tuning aid, non-touchable).
    private fun setPreview(on: Boolean) {
        Config.previewOn = on
        if (on) {
            if (previewView != null) return
            val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            val dm = resources.displayMetrics
            val lp = WindowManager.LayoutParams(
                (dm.widthPixels * 0.45f).toInt(),
                (dm.heightPixels * 0.45f).toInt(),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (dm.widthPixels * 0.02f).toInt()
                y = (dm.heightPixels * 0.04f).toInt()
            }
            previewView = iv
            wm.addView(iv, lp)
            ui.post(previewTick)
        } else {
            ui.removeCallbacks(previewTick)
            previewView?.let { runCatching { wm.removeViewImmediate(it) } }
            previewView = null
            Config.previewBmp = null
        }
    }

    // Small draggable dot: tap = Dynamike chain-jump (gadget taps, optional super between).
    private fun setJumpDot(on: Boolean) {
        Config.jumpDotOn = on
        if (on) {
            if (jumpDotView != null) return
            val sz = (44 * dp).toInt()
            val v = TextView(this).apply {
                text = "J"
                setTextColor(Color.WHITE)
                textSize = 18f
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xCC1E88E5.toInt())
                    setStroke((2 * dp).toInt(), Color.WHITE)
                }
            }
            jumpDotLp = WindowManager.LayoutParams(
                sz, sz,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (resources.displayMetrics.widthPixels * 0.60f).toInt()
                y = (resources.displayMetrics.heightPixels * 0.45f).toInt()
            }
            var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
            var moved = false; var downT = 0L
            v.setOnTouchListener { _, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = e.rawX; downY = e.rawY
                        startX = jumpDotLp.x; startY = jumpDotLp.y
                        moved = false; downT = SystemClock.uptimeMillis()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - downX; val dy = e.rawY - downY
                        if (abs(dx) > 12 * dp || abs(dy) > 12 * dp) moved = true
                        jumpDotLp.x = startX + dx.toInt(); jumpDotLp.y = startY + dy.toInt()
                        runCatching { wm.updateViewLayout(v, jumpDotLp) }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved && SystemClock.uptimeMillis() - downT < 350) triggerJumpSequence()
                    }
                }
                true
            }
            jumpDotView = v
            runCatching { wm.addView(v, jumpDotLp) }
        } else {
            jumpDotView?.let { runCatching { wm.removeViewImmediate(it) } }
            jumpDotView = null
        }
    }

    private fun triggerJumpSequence() {
        val svc = AimAccessibilityService.instance ?: return
        val gx = Config.gadgetBtnX; val gy = Config.gadgetBtnY
        if (gx <= 0f || gy <= 0f) return
        val n = Config.jumpCount.coerceIn(1, 10)
        val step = Config.jumpDelayMs.coerceIn(60L, 400L)
        for (i in 0 until n) {
            ui.postDelayed({ svc.tap(gx, gy) }, i * step)
            if (Config.jumpWithSuper && Config.superBtnX > 0f && Config.superBtnY > 0f) {
                ui.postDelayed({ svc.tap(Config.superBtnX, Config.superBtnY) }, i * step + step / 2)
            }
        }
    }

    // One-tap calibration of the REAL attack button (must stay uncovered for injection).
    private fun startCalibrate() {
        if (panelView != null) {
            runCatching { wm.removeViewImmediate(panelView!!) }
            panelView = null
        }
        if (padView != null) {
            runCatching { wm.removeViewImmediate(padView!!) }
            padView = null
        }

        val hint = TextView(this).apply {
            text = "\u0422\u0430\u043f\u043d\u0438 \u043f\u043e \u043a\u043d\u043e\u043f\u043a\u0435 \u0430\u0442\u0430\u043a\u0438 (\u043f\u0440\u0430\u0432\u044b\u0439 \u043d\u0438\u0437)"
            setTextColor(Color.WHITE)
            setBackgroundColor(0xAA000000.toInt())
            setPadding(40, 24, 40, 24)
            textSize = 16f
        }
        val hintLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (120 * dp).toInt()
        }

        val catcher = View(this)
        catcher.setBackgroundColor(0x22000000)
        val cLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }

        catcher.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_UP) {
                Config.attackBtnX = e.rawX
                Config.attackBtnY = e.rawY
                runCatching { wm.removeViewImmediate(catcher) }
                runCatching { wm.removeViewImmediate(hint) }
                panelView = buildPanel()
                runCatching { wm.addView(panelView, panelLp) }
                updateFirePad()
            }
            true
        }

        wm.addView(hint, hintLp)
        wm.addView(catcher, cLp)
    }

    // One-tap calibration of the move joystick centre.
    private fun startCalibrateMove() {
        if (panelView != null) {
            runCatching { wm.removeViewImmediate(panelView!!) }
            panelView = null
        }
        if (padView != null) {
            runCatching { wm.removeViewImmediate(padView!!) }
            padView = null
        }

        val hint = TextView(this).apply {
            text = "\u0422\u0430\u043f\u043d\u0438 \u043f\u043e \u0434\u0436\u043e\u0439\u0441\u0442\u0438\u043a\u0443 \u0434\u0432\u0438\u0436\u0435\u043d\u0438\u044f (\u043b\u0435\u0432\u044b\u0439 \u043d\u0438\u0437)"
            setTextColor(Color.WHITE)
            setBackgroundColor(0xAA000000.toInt())
            setPadding(40, 24, 40, 24)
            textSize = 16f
        }
        val hintLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (120 * dp).toInt()
        }

        val catcher = View(this)
        catcher.setBackgroundColor(0x22000000)
        val cLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }

        catcher.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_UP) {
                Config.moveJoyX = e.rawX
                Config.moveJoyY = e.rawY
                runCatching { wm.removeViewImmediate(catcher) }
                runCatching { wm.removeViewImmediate(hint) }
                panelView = buildPanel()
                runCatching { wm.addView(panelView, panelLp) }
                updateFirePad()
            }
            true
        }

        wm.addView(hint, hintLp)
        wm.addView(catcher, cLp)
    }

    // Generic one-tap calibration for super/gadget buttons.
    private fun startCalibratePoint(which: String) {
        if (panelView != null) { runCatching { wm.removeViewImmediate(panelView!!) }; panelView = null }
        if (padView != null) { runCatching { wm.removeViewImmediate(padView!!) }; padView = null }
        val hint = TextView(this).apply {
            text = "\u0422\u0430\u043f\u043d\u0438 \u043f\u043e \u043a\u043d\u043e\u043f\u043a\u0435 " + which
            setTextColor(Color.WHITE); setBackgroundColor(0xAA000000.toInt())
            setPadding(40, 24, 40, 24); textSize = 16f
        }
        val hintLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = (120 * dp).toInt() }
        val catcher = View(this)
        catcher.setBackgroundColor(0x22000000)
        val cLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        catcher.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_UP) {
                if (which == "super") { Config.superBtnX = e.rawX; Config.superBtnY = e.rawY }
                else { Config.gadgetBtnX = e.rawX; Config.gadgetBtnY = e.rawY }
                runCatching { wm.removeViewImmediate(catcher) }
                runCatching { wm.removeViewImmediate(hint) }
                panelView = buildPanel()
                runCatching { wm.addView(panelView, panelLp) }
                updateFirePad()
            }
            true
        }
        wm.addView(hint, hintLp)
        wm.addView(catcher, cLp)
    }

    override fun onDestroy() {
        ui.removeCallbacks(dotTick)
        ui.removeCallbacks(previewTick)
        ui.removeCallbacks(statusTick)
        statusView = null
        previewView?.let { runCatching { wm.removeViewImmediate(it) } }
        previewView = null
        dotView?.let { runCatching { wm.removeViewImmediate(it) } }
        dotView = null
        runCatching { wm.removeViewImmediate(bubbleView) }
        padView?.let { runCatching { wm.removeViewImmediate(it) } }
        panelView?.let { runCatching { wm.removeViewImmediate(it) } }
        jumpDotView?.let { runCatching { wm.removeViewImmediate(it) } }
        padView = null
        panelView = null
        jumpDotView = null
        super.onDestroy()
    }
}
