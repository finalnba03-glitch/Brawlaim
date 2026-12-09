package com.smith.brawlaim

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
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
    }

    // ---- small floating launcher bubble ----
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

        var downX = 0f; var downY = 0f
        var startX = 0; var startY = 0
        var moved = false; var downT = 0L

        bubbleView.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = bubbleLp.x; startY = bubbleLp.y
                    moved = false; downT = SystemClock.uptimeMillis()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > 12 * dp || abs(dy) > 12 * dp) moved = true
                    bubbleLp.x = startX + dx.toInt()
                    bubbleLp.y = startY + dy.toInt()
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
            runCatching { wm.removeViewImmediate(panelView) }
            panelView = null
            return
        }
        panelView = buildPanel()
        wm.addView(panelView, panelLp)
    }

    private fun buildPanel(): View {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xE6000000.toInt())
            setPadding(24, 20, 24, 20)
        }

        // header: drag + close-to-bubble
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val drag = TextView(this).apply {
            text = "\u2630 \u0434\u0432\u0438\u0433\u0430\u0442\u044c"
            setTextColor(Color.WHITE)
            setPadding(0, 0, 40, 20)
        }
        val hide = TextView(this).apply {
            text = "\u2715"
            setTextColor(Color.WHITE)
            setPadding(20, 0, 0, 20)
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
                    runCatching { wm.updateViewLayout(outer, panelLp) }
                }
            }
            true
        }

        // scrollable controls
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun addLabel(t: String) = content.addView(TextView(this).apply {
            text = t; setTextColor(Color.WHITE); setPadding(0, (6 * dp).toInt(), 0, 0)
        })

        addLabel("")
        val toggle = ToggleButton(this).apply {
            textOn = "ON"; textOff = "OFF"; isChecked = Config.enabled
            setOnCheckedChangeListener { _, v -> Config.enabled = v }
        }
        content.addView(toggle)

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

        slider("lead", Config.leadFactor, 0f, 0.5f) { Config.leadFactor = it }
        slider("fire ms", Config.fireIntervalMs.toFloat(), 80f, 600f) { Config.fireIntervalMs = it.toLong() }
        slider("drag radius", Config.dragRadius, 100f, 700f) { Config.dragRadius = it }
        slider("red R", Config.redR.toFloat(), 90f, 240f) { Config.redR = it.toInt() }
        slider("red G max", Config.redGMax.toFloat(), 40f, 200f) { Config.redGMax = it.toInt() }
        slider("min bar px", Config.minBarPx.toFloat(), 8f, 120f) { Config.minBarPx = it.toInt() }

        content.addView(Button(this).apply {
            text = "ЗАДАТЬ КНОПКУ АТАКИ (тап)"
            setOnClickListener { startCalibrate() }
        })

        val scroll = ScrollView(this).apply { addView(content) }
        outer.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // resize corner handle
        val resize = TextView(this).apply {
            text = "\u2921 \u0440\u0430\u0437\u043c\u0435\u0440"
            setTextColor(Color.WHITE)
            gravity = Gravity.END
            setPadding(0, (10 * dp).toInt(), 0, 0)
        }
        outer.addView(resize)

        var rDownX = 0f; var rDownY = 0f; var rW = 0; var rH = 0
        resize.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    rDownX = e.rawX; rDownY = e.rawY
                    rW = panelLp.width; rH = panelLp.height
                }
                MotionEvent.ACTION_MOVE -> {
                    panelLp.width = (rW + (e.rawX - rDownX)).toInt().coerceAtLeast((120 * dp).toInt())
                    panelLp.height = (rH + (e.rawY - rDownY)).toInt().coerceAtLeast((120 * dp).toInt())
                    runCatching { wm.updateViewLayout(outer, panelLp) }
                }
            }
            true
        }

        return outer
    }

    // Full-screen one-tap calibration: hide panel, catch a single tap, store it as attack-button centre.
    private fun startCalibrate() {
        if (panelView != null) {
            runCatching { wm.removeViewImmediate(panelView!!) }
            panelView = null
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
            }
            true
        }

        wm.addView(hint, hintLp)
        wm.addView(catcher, cLp)
    }

    override fun onDestroy() {
        runCatching { wm.removeViewImmediate(bubbleView) }
        panelView?.let { runCatching { wm.removeViewImmediate(it) } }
        panelView = null
        super.onDestroy()
    }
}
