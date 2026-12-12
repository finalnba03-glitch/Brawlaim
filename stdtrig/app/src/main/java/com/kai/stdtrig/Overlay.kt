package com.kai.stdtrig

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

class DrawOverlay(c: Context) : View(c) {
    var targets: List<TriggerEngine.Target> = emptyList()
    var mode = 1
    var armed = false
    var a11y = false
    var fps = 0
    var aimX = -1f
    var aimY = -1f
    var roiL = -1f
    var roiT = -1f
    var roiR = -1f
    var roiB = -1f

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val dim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = 0x88FFFFFF.toInt()
    }
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 30f
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 2f || h < 2f) return
        val cx = if (aimX >= 0f) aimX else w / 2f
        val cy = if (aimY >= 0f) aimY else h / 2f
        p.color = if (armed) 0xFF33FF66.toInt() else 0xFF888888.toInt()
        canvas.drawCircle(cx, cy, w * 0.013f, p)
        canvas.drawLine(cx - 26f, cy, cx - 8f, cy, p)
        canvas.drawLine(cx + 8f, cy, cx + 26f, cy, p)
        if (mode == 2) canvas.drawCircle(cx, cy, w * 0.10f, dim)
        if (mode == 0) {
            p.color = 0x6633FF66
            canvas.drawRect(cx - w * 0.028f, cy - h * 0.01f, cx + w * 0.028f, cy + h * 0.10f, p)
        }
        if (roiL >= 0f) {
            val dp = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = 0x55BBBBBB.toInt(); pathEffect = android.graphics.DashPathEffect(floatArrayOf(14f, 10f), 0f) }
            canvas.drawRect(roiL, roiT, roiR, roiB, dp)
        }
        p.color = 0xFFFF3333.toInt()
        for (b in targets) {
            canvas.drawRect(b.l, b.t, b.r, b.b, p)
            canvas.drawCircle((b.l + b.r) / 2f, b.t + (b.b - b.t) * 0.18f, 7f, p)
        }
        t.color = 0xFFFFFFFF.toInt()
        val nm = when (mode) { 0 -> "BODY"; 1 -> "HEAD"; else -> "AIM+TR" }
        canvas.drawText(
            "${if (armed) "ON" else "off"}  $nm  fps:$fps  targets:${targets.size}  a11y:${if (a11y) "ok" else "OFF"}",
            28f, 44f, t
        )
    }
}

class Panel(c: Context) : LinearLayout(c) {
    var onToggle: (() -> Unit)? = null
    var onMode: (() -> Unit)? = null
    var onGain: (() -> Unit)? = null
    var state: () -> Pair<Boolean, Int> = { false to 1 }
    var gainText: () -> String = { "x1" }

    private lateinit var tOn: TextView
    private lateinit var tMode: TextView
    private lateinit var tGain: TextView
    private var wm: WindowManager? = null
    private var lp: WindowManager.LayoutParams? = null
    private var dx0 = 0f
    private var dy0 = 0f

    init {
        orientation = VERTICAL
        setBackgroundColor(0xAA000000.toInt())
        setPadding(12, 8, 12, 12)
        val head = TextView(context).apply {
            text = "▚ stdtrig"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(8, 10, 8, 10)
            setOnTouchListener { _, e ->
                val p = lp ?: return@setOnTouchListener false
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { dx0 = e.rawX - p.x; dy0 = e.rawY - p.y; true }
                    MotionEvent.ACTION_MOVE -> {
                        p.x = (e.rawX - dx0).toInt(); p.y = (e.rawY - dy0).toInt()
                        wm?.updateViewLayout(this@Panel, p); true
                    }
                    else -> false
                }
            }
        }
        tOn = item("START") { onToggle?.invoke(); refresh() }
        tMode = item("M: HEAD") { onMode?.invoke(); refresh() }
        tGain = item("G: x1") { onGain?.invoke(); refresh() }
        addView(head)
        addView(tOn)
        addView(tMode)
        addView(tGain)
        refresh()
    }

    fun attach(wm: WindowManager, p: WindowManager.LayoutParams) { this.wm = wm; this.lp = p }

    fun refresh() {
        val (en, mo) = state()
        val names = arrayOf("BODY", "HEAD", "AIM+TR")
        tOn.text = if (en) "STOP" else "START"
        tMode.text = "M: " + names[mo % 3]
        tGain.text = "G: " + gainText()
    }

    private fun item(s: String, click: () -> Unit): TextView = TextView(context).apply {
        text = s
        textSize = 15f
        setTextColor(0xFFFFFFFF.toInt())
        setPadding(20, 16, 20, 16)
        isClickable = true
        setOnClickListener { click() }
    }
}
